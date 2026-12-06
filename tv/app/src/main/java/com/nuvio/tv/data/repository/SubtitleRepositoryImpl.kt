package com.nuvio.tv.data.repository

import android.content.Context
import android.util.Log
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.core.network.safeApiCall
import com.nuvio.tv.data.local.AddonPreferences
import com.nuvio.tv.data.mediaserver.ServerItemRef
import com.nuvio.tv.data.remote.api.AddonApi
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonResource
import com.nuvio.tv.domain.model.ContentType
import com.nuvio.tv.domain.model.Subtitle
import com.nuvio.tv.domain.model.enabledAddons
import com.nuvio.tv.domain.repository.SubtitleRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject

class SubtitleRepositoryImpl @Inject constructor(
    @ApplicationContext private val context: Context,
    private val api: AddonApi,
    private val addonRepository: AddonRepositoryImpl
) : SubtitleRepository {

    companion object {
        private const val TAG = "SubtitleRepository"
        private const val PER_ADDON_TIMEOUT_MS = 20_000L
        private const val CINEMETA_SEARCH_BASE_URL = "https://v3-cinemeta.strem.io"
        private const val OPENSUBTITLES_BASE_URL = "https://opensubtitles-v3.strem.io"
        private const val OPENSUBTITLES_ID = "org.stremio.opensubtitlesv3"
        private const val OPENSUBTITLES_NAME = "OpenSubtitles v3"
        private val IMDB_EXTRACT_REGEX = Regex("\\btt\\d{5,}\\b", RegexOption.IGNORE_CASE)
        private val YEAR_EXTRACT_REGEX = Regex("\\b(19|20)\\d{2}\\b")
        private val SERIES_EPISODE_REGEX = Regex("^(.+?):(\\d+):(\\d+)$")
        private val NOISY_TITLE_SUFFIX_REGEX = Regex(
            "(?:\\((?:19|20)\\d{2}\\)|\\[[^\\]]*]|\\b(?:hindi|english|dual audio|multi audio|1080p|720p|2160p|4k|hdrip|webrip|web-dl|bluray|hevc|x264|x265)\\b).*$",
            RegexOption.IGNORE_CASE
        )
    }

    override suspend fun getSubtitles(
        type: String,
        id: String,
        videoId: String?,
        videoHash: String?,
        videoSize: Long?,
        filename: String?,
        title: String?,
        year: String?,
        season: Int?,
        episode: Int?,
        imdbId: String?,
        onProgress: ((completed: Int, total: Int, addonName: String?) -> Unit)?,
        onSubtitlesEmitted: ((List<Subtitle>) -> Unit)?
    ): List<Subtitle> = withContext(Dispatchers.IO) {
        if (ServerItemRef.isServerId(id) || ServerItemRef.isServerId(videoId)) return@withContext emptyList()
        val requestType = canonicalSubtitleType(type)
        val epMatch = videoId?.trim()?.let { SERIES_EPISODE_REGEX.matchEntire(it) }
        val effectiveSeason = season ?: epMatch?.groupValues?.get(2)?.toIntOrNull()
        val effectiveEpisode = episode ?: epMatch?.groupValues?.get(3)?.toIntOrNull()
        val inferredType = resolveInferredMediaType(requestType, effectiveSeason, effectiveEpisode)
        val startedAtMs = System.currentTimeMillis()
        Log.d(TAG, "Fetching subtitles for type=$requestType (inferred=$inferredType), id=$id, videoId=$videoId")

        val allInstalled = try {
            addonRepository.getInstalledAddons().first()
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get installed addons", e)
            return@withContext emptyList()
        }
        val addons = allInstalled.enabledAddons()
        val explicitDisabledOpenSubtitles = allInstalled.any { addon ->
            !addon.enabled && (
                addon.id == OPENSUBTITLES_ID ||
                    addon.baseUrl.contains("opensubtitles-v3.strem.io", ignoreCase = true)
                )
        }

        val directImdb = extractImdbId(id) ?: extractImdbId(videoId) ?: extractImdbId(imdbId)
        val resolvedImdbBase = directImdb ?: title?.let {
            withTimeoutOrNull(6_000L) { resolveImdbIdFromCinemeta(inferredType, it, year) }
        }
        val resolvedImdbId = resolvedImdbBase?.let { imdb ->
            if (inferredType == "series" && effectiveSeason != null && effectiveEpisode != null && effectiveSeason > 0 && effectiveEpisode > 0) {
                "$imdb:$effectiveSeason:$effectiveEpisode"
            } else {
                imdb
            }
        }
        val candidateIds = listOfNotNull(
            videoId?.trim()?.takeIf { it.isNotEmpty() },
            id.trim().takeIf { it.isNotEmpty() },
            resolvedImdbId
        ).distinct()
        val candidateTypes = listOf(requestType, inferredType).distinct()

        // Filter addons that support subtitles resource for any candidate type & id
        val subtitleAddons = addons.filter { addon ->
            addon.resources.any { resource ->
                isSubtitleResource(resource.name) &&
                    candidateTypes.any { candType ->
                        candidateIds.any { candId ->
                            supportsType(addon, resource, candType, candId)
                        }
                    }
            }
        }.toMutableList()

        val hasOpenSubtitlesAddon = subtitleAddons.any {
            it.id == OPENSUBTITLES_ID || it.baseUrl.contains("opensubtitles-v3.strem.io", ignoreCase = true)
        }
        if (!hasOpenSubtitlesAddon && !explicitDisabledOpenSubtitles && resolvedImdbId != null) {
            subtitleAddons += Addon(
                id = OPENSUBTITLES_ID,
                name = OPENSUBTITLES_NAME,
                displayName = OPENSUBTITLES_NAME,
                version = "1.0.0",
                description = null,
                logo = null,
                baseUrl = OPENSUBTITLES_BASE_URL,
                catalogs = emptyList(),
                types = listOf(ContentType.MOVIE, ContentType.SERIES),
                rawTypes = listOf("movie", "series"),
                resources = listOf(
                    AddonResource(
                        name = "subtitles",
                        types = listOf("movie", "series"),
                        idPrefixes = listOf("tt")
                    )
                ),
                idPrefixes = listOf("tt"),
                enabled = true
            )
        }

        Log.d(TAG, "Found ${subtitleAddons.size} subtitle addons: ${subtitleAddons.map { it.name }} (resolvedImdb=$resolvedImdbId)")

        if (subtitleAddons.isEmpty()) {
            return@withContext emptyList()
        }

        val total = subtitleAddons.size
        val completedCount = AtomicInteger(0)
        onProgress?.invoke(0, total, null)

        val accumulatedSubtitles = java.util.Collections.synchronizedList(mutableListOf<Subtitle>())

        // Fetch subtitles from all addons in parallel and stream results immediately
        val result = supervisorScope {
            subtitleAddons.map { addon ->
                async {
                    val addonStartMs = System.currentTimeMillis()
                    val matchingResource = addon.resources.firstOrNull { resource ->
                        isSubtitleResource(resource.name) &&
                            candidateTypes.any { candType ->
                                candidateIds.any { candId ->
                                    supportsType(addon, resource, candType, candId)
                                }
                            }
                    }
                    val targetType = candidateTypes.firstOrNull { candType ->
                        matchingResource != null && candidateIds.any { candId ->
                            supportsType(addon, matchingResource, candType, candId)
                        }
                    } ?: inferredType
                    val targetId = candidateIds.firstOrNull { candId ->
                        matchingResource != null && supportsType(addon, matchingResource, targetType, candId)
                    } ?: (resolvedImdbId ?: videoId ?: id)

                    val subtitles = try {
                        withTimeoutOrNull(PER_ADDON_TIMEOUT_MS) {
                            fetchSubtitlesFromAddon(
                                addon = addon,
                                type = targetType,
                                id = targetId,
                                videoId = targetId,
                                videoHash = videoHash,
                                videoSize = videoSize,
                                filename = filename
                            )
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Log.e(TAG, "Exception fetching subtitles from ${addon.name}", e)
                        emptyList()
                    }
                    onProgress?.invoke(completedCount.incrementAndGet(), total, addon.displayName)
                    if (!subtitles.isNullOrEmpty()) {
                        val snapshot = synchronized(accumulatedSubtitles) {
                            accumulatedSubtitles.addAll(subtitles)
                            accumulatedSubtitles.toList()
                        }
                        if (onSubtitlesEmitted != null) {
                            withContext(Dispatchers.Main.immediate) {
                                onSubtitlesEmitted.invoke(snapshot)
                            }
                        }
                        Log.d(
                            TAG,
                            "Subtitle fetch done for addon=${addon.name} count=${subtitles.size} in ${System.currentTimeMillis() - addonStartMs}ms"
                        )
                        subtitles
                    } else {
                        if (subtitles == null) {
                            Log.w(
                                TAG,
                                "Subtitle fetch timed out for addon=${addon.name} after ${PER_ADDON_TIMEOUT_MS}ms"
                            )
                        }
                        emptyList()
                    }
                }
            }.awaitAll().flatten()
        }
        Log.d(
            TAG,
            "Subtitle fetch completed total=${result.size} fromAddons=${subtitleAddons.size} in ${System.currentTimeMillis() - startedAtMs}ms"
        )
        result
    }

    private fun canonicalSubtitleType(type: String): String {
        return if (type.equals("tv", ignoreCase = true)) "series" else type.lowercase()
    }

    private fun resolveInferredMediaType(type: String, season: Int?, episode: Int?): String {
        val canonical = canonicalSubtitleType(type)
        if (canonical == "series" || canonical == "movie") return canonical
        return if (season != null && episode != null && season > 0 && episode > 0) "series" else "movie"
    }

    private fun extractImdbId(raw: String?): String? =
        raw?.let { IMDB_EXTRACT_REGEX.find(it)?.value?.lowercase() }

    private suspend fun resolveImdbIdFromCinemeta(
        mediaType: String,
        rawTitle: String,
        rawYear: String?
    ): String? {
        val cleanedTitle = rawTitle
            .let { NOISY_TITLE_SUFFIX_REGEX.replace(it, "") }
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifBlank { rawTitle.trim() }
        if (cleanedTitle.isBlank()) return null

        val expectedYear = rawYear?.let { YEAR_EXTRACT_REGEX.find(it)?.value }
            ?: YEAR_EXTRACT_REGEX.find(rawTitle)?.value
        val normTarget = cleanedTitle.lowercase().replace(Regex("[^a-z0-9\\s]"), "").replace(Regex("\\s+"), " ").trim()
        val catalogType = if (mediaType == "series") "series" else "movie"
        val searchUrl = "$CINEMETA_SEARCH_BASE_URL/catalog/$catalogType/top/search=${encodePathSegment(cleanedTitle)}.json"
        val res = safeApiCall(context) { api.getCatalog(searchUrl) }
        val metas = (res as? NetworkResult.Success)?.data?.metas?.filterNotNull().orEmpty()
        val candidates = metas.mapNotNull { meta ->
            val ttId = meta.id?.takeIf { it.startsWith("tt", ignoreCase = true) } ?: return@mapNotNull null
            val metaName = meta.name.orEmpty()
            val metaYear = (meta.releaseInfo ?: meta.released)?.let { YEAR_EXTRACT_REGEX.find(it)?.value }
            Triple(ttId, metaName, metaYear)
        }
        if (candidates.isEmpty()) return null

        if (expectedYear != null) {
            candidates.firstOrNull { (_, name, y) ->
                val normName = name.lowercase().replace(Regex("[^a-z0-9\\s]"), "").replace(Regex("\\s+"), " ").trim()
                normName == normTarget && y == expectedYear
            }?.let { return it.first }
        }
        return candidates.firstOrNull { (_, name, _) ->
            val normName = name.lowercase().replace(Regex("[^a-z0-9\\s]"), "").replace(Regex("\\s+"), " ").trim()
            normName == normTarget
        }?.first
    }
    
    private fun supportsType(addon: Addon, resource: com.nuvio.tv.domain.model.AddonResource, type: String, id: String): Boolean {
        // Check if type is supported (normalizing "tv" and "series" to be equivalent)
        if (resource.types.isNotEmpty()) {
            val reqType = canonicalSubtitleType(type)
            val matchesType = resource.types.any { resType ->
                canonicalSubtitleType(resType) == reqType
            }
            if (!matchesType) return false
        }
        
        // Check if id prefix is supported (check resource first, then fallback to addon top-level idPrefixes)
        val prefixes = resource.idPrefixes?.takeIf { it.isNotEmpty() }
            ?: addon.idPrefixes.takeIf { it.isNotEmpty() }
        if (prefixes != null && prefixes.isNotEmpty()) {
            return prefixes.any { prefix -> id.startsWith(prefix) }
        }
        
        return true
    }

    private fun isSubtitleResource(name: String): Boolean {
        return name.equals("subtitles", ignoreCase = true) ||
            name.equals("subtitle", ignoreCase = true)
    }
    
    private suspend fun fetchSubtitlesFromAddon(
        addon: Addon,
        type: String,
        id: String,
        videoId: String?,
        videoHash: String?,
        videoSize: Long?,
        filename: String?
    ): List<Subtitle> {
        val normalizedType = canonicalSubtitleType(type)
        val actualId: String = if (normalizedType == "series" && !videoId.isNullOrEmpty()) {
            videoId
        } else {
            videoId?.takeIf { it.isNotBlank() } ?: id
        }
        
        val encodedType = encodePathSegment(normalizedType)
        val encodedActualId = encodePathSegment(actualId)

        // Build the subtitle URL with optional extra parameters
        val rawBaseUrl = addon.baseUrl.trimEnd('/')
        val queryStart = rawBaseUrl.indexOf('?')
        val basePath = if (queryStart >= 0) rawBaseUrl.substring(0, queryStart).trimEnd('/') else rawBaseUrl
        val baseQuery = if (queryStart >= 0) rawBaseUrl.substring(queryStart) else ""
        val extraParams = buildExtraParams(videoHash, videoSize, filename)
        val subtitleUrl = if (extraParams.isNotEmpty()) {
            "$basePath/subtitles/$encodedType/$encodedActualId/$extraParams.json$baseQuery"
        } else {
            "$basePath/subtitles/$encodedType/$encodedActualId.json$baseQuery"
        }
        
        Log.d(TAG, "Fetching subtitles from ${addon.name}: $subtitleUrl")
        
        return try {
            when (val result = safeApiCall(context) { api.getSubtitles(subtitleUrl) }) {
                is NetworkResult.Success -> {
                    val subtitles = result.data.subtitles?.mapNotNull { dto ->
                        val url = dto.url?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        val lang = dto.lang?.takeIf { it.isNotBlank() } ?: dto.language?.takeIf { it.isNotBlank() } ?: "und"
                        val subId = dto.id?.takeIf { it.isNotBlank() } ?: "$lang-${url.hashCode()}"
                        Subtitle(
                            id = subId,
                            url = url,
                            lang = lang,
                            addonName = addon.displayName,
                            addonLogo = addon.logo,
                            headers = dto.headers,
                            label = dto.label?.trim()?.takeIf { it.isNotBlank() }
                        )
                    } ?: emptyList()
                    
                    Log.d(TAG, "Got ${subtitles.size} subtitles from ${addon.name}")
                    subtitles
                }
                is NetworkResult.Error -> {
                    Log.e(TAG, "Failed to fetch subtitles from ${addon.name}: code=${result.code} message=${result.message}")
                    emptyList()
                }
                NetworkResult.Loading -> emptyList()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Exception fetching subtitles from ${addon.name}", e)
            emptyList()
        }
    }
    
    private fun buildExtraParams(
        videoHash: String?,
        videoSize: Long?,
        filename: String?
    ): String {
        val params = mutableListOf<String>()
        
        videoHash?.let { params.add("videoHash=$it") }
        videoSize?.let { params.add("videoSize=$it") }
        filename?.let {
            params.add("filename=${encodePathSegment(it)}")
        }
        
        return if (params.isNotEmpty()) {
            params.joinToString("&")
        } else {
            ""
        }
    }

    private fun encodePathSegment(value: String): String {
        return java.net.URLEncoder.encode(value, "UTF-8").replace("+", "%20")
    }

    private fun String?.isNullOfBlank(): Boolean = this == null || this.isBlank()
}
