package com.nuvio.app.features.player

import com.nuvio.app.features.addons.AddonRepository
import com.nuvio.app.features.addons.AddonResource
import com.nuvio.app.features.addons.PRELOADED_OPENSUBTITLES_MANIFEST_URL
import com.nuvio.app.features.addons.buildAddonResourceUrl
import com.nuvio.app.features.addons.enabledAddons
import com.nuvio.app.features.addons.encodeAddonPathSegment
import com.nuvio.app.features.addons.fetchAddonResponseText
import com.nuvio.app.features.addons.httpGetText
import com.nuvio.app.features.servers.ServerItemRef
import com.nuvio.app.features.streams.StreamBehaviorHints
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import nuvio.composeapp.generated.resources.Res
import nuvio.composeapp.generated.resources.player_addon_subtitle_display_format
import org.jetbrains.compose.resources.getString

@Serializable
data class SubtitleAddonRequest(
    val url: String,
    val addonId: String,
    val addonName: String,
)

data class SubtitleLookupMetadata(
    val title: String? = null,
    val year: String? = null,
    val season: Int? = null,
    val episode: Int? = null,
    val imdbId: String? = null,
)

private val imdbIdExtractRegex = Regex("""\btt\d{5,}\b""", RegexOption.IGNORE_CASE)
private val yearExtractRegex = Regex("""\b(19|20)\d{2}\b""")
private val noisyTitleSuffixRegex = Regex("""(?:\((?:19|20)\d{2}\)|\[[^\]]*]|\b(?:hindi|english|dual audio|multi audio|1080p|720p|2160p|4k|hdrip|webrip|web-dl|bluray|hevc|x264|x265)\b).*$""", RegexOption.IGNORE_CASE)
private val seriesEpisodeIdRegex = Regex("""^(.+?):(\d+):(\d+)$""")
private const val CINEMETA_SEARCH_BASE_URL = "https://v3-cinemeta.strem.io"
private const val OPENSUBTITLES_ADDON_ID = "org.stremio.opensubtitlesv3"
private const val OPENSUBTITLES_ADDON_NAME = "OpenSubtitles v3"

internal suspend fun addonSubtitleRequestsResolved(
    type: String,
    videoId: String,
    extras: SubtitleRequestExtras? = null,
    lookup: SubtitleLookupMetadata? = null,
): List<SubtitleAddonRequest> {
    if (ServerItemRef.isServerId(videoId)) return emptyList()
    val episodeMatch = seriesEpisodeIdRegex.matchEntire(videoId.trim())
    val season = lookup?.season ?: episodeMatch?.groupValues?.get(2)?.toIntOrNull()
    val episode = lookup?.episode ?: episodeMatch?.groupValues?.get(3)?.toIntOrNull()
    val inferredType = resolveInferredMediaType(type, season, episode)
    val rawType = canonicalSubtitleType(type)
    val directImdb = extractImdbId(videoId) ?: extractImdbId(lookup?.imdbId)
    val resolvedImdbBase = directImdb ?: lookup?.title?.let { resolveImdbIdFromCinemeta(inferredType, it, lookup.year) }
    val resolvedVideoId = resolvedImdbBase?.let { imdb ->
        if (inferredType == "series" && season != null && episode != null && season > 0 && episode > 0) {
            "$imdb:$season:$episode"
        } else {
            imdb
        }
    }
    val candidateIds = listOfNotNull(videoId.trim().takeIf { it.isNotEmpty() }, resolvedVideoId).distinct()
    val candidateTypes = listOf(rawType, inferredType).distinct()

    val allAddons = AddonRepository.uiState.value.addons
    val hasExplicitDisabledOpenSubtitles = allAddons.any { addon ->
        !addon.enabled && (
            addon.manifest?.id == OPENSUBTITLES_ADDON_ID ||
                addon.manifestUrl.contains("opensubtitles-v3.strem.io", ignoreCase = true)
            )
    }

    val requests = mutableListOf<SubtitleAddonRequest>()
    val seenUrls = mutableSetOf<String>()
    var queriedOpenSubtitles = false

    for (addon in allAddons.enabledAddons()) {
        val manifest = addon.manifest ?: continue
        val subtitleResources = manifest.resources.filter {
            it.name.equals("subtitles", true) || it.name.equals("subtitle", true)
        }
        if (subtitleResources.isEmpty()) continue
        for (resource in subtitleResources) {
            val matchedType = candidateTypes.firstOrNull { candType ->
                resource.types.isEmpty() || resource.types.any { canonicalSubtitleType(it).equals(candType, ignoreCase = true) }
            } ?: continue
            val matchedId = candidateIds.firstOrNull { candId ->
                resource.idPrefixes.isEmpty() || resource.idPrefixes.any { candId.startsWith(it, ignoreCase = true) }
            } ?: continue
            val url = buildSubtitleRequestUrl(manifest.transportUrl, matchedType, matchedId, extras)
            if (seenUrls.add(url)) {
                requests += SubtitleAddonRequest(
                    url = url,
                    addonId = manifest.id,
                    addonName = addon.displayTitle,
                )
            }
            if (manifest.id == OPENSUBTITLES_ADDON_ID || manifest.transportUrl.contains("opensubtitles-v3.strem.io", ignoreCase = true)) {
                queriedOpenSubtitles = true
            }
            break
        }
    }

    if (!queriedOpenSubtitles && !hasExplicitDisabledOpenSubtitles && resolvedVideoId != null) {
        val fallbackUrl = buildSubtitleRequestUrl(
            PRELOADED_OPENSUBTITLES_MANIFEST_URL,
            inferredType,
            resolvedVideoId,
            extras,
        )
        if (seenUrls.add(fallbackUrl)) {
            requests += SubtitleAddonRequest(
                url = fallbackUrl,
                addonId = OPENSUBTITLES_ADDON_ID,
                addonName = OPENSUBTITLES_ADDON_NAME,
            )
        }
    }

    return requests
}

private fun resolveInferredMediaType(type: String, season: Int?, episode: Int?): String {
    val canonical = canonicalSubtitleType(type)
    if (canonical == "series" || canonical == "movie") return canonical
    return if (season != null && episode != null && season > 0 && episode > 0) "series" else "movie"
}

private fun extractImdbId(raw: String?): String? =
    raw?.let { imdbIdExtractRegex.find(it)?.value?.lowercase() }

private suspend fun resolveImdbIdFromCinemeta(mediaType: String, rawTitle: String, rawYear: String?): String? {
    val cleanedTitle = rawTitle
        .let { noisyTitleSuffixRegex.replace(it, "") }
        .replace(Regex("""\s+"""), " ")
        .trim()
        .ifBlank { rawTitle.trim() }
    if (cleanedTitle.isBlank()) return null

    val expectedYear = rawYear?.let { yearExtractRegex.find(it)?.value }
        ?: yearExtractRegex.find(rawTitle)?.value
    val normalizedTarget = cleanedTitle.lowercase().replace(Regex("""[^a-z0-9\s]"""), "").replace(Regex("""\s+"""), " ").trim()

    val catalogType = if (mediaType == "series") "series" else "movie"
    val searchUrl = "$CINEMETA_SEARCH_BASE_URL/catalog/$catalogType/top/search=${cleanedTitle.encodeAddonPathSegment()}.json"
    val body = runCatching { withTimeoutOrNull(6_000L) { httpGetText(searchUrl) } }.getOrNull() ?: return null
    val metas = runCatching { Json.parseToJsonElement(body).jsonObject["metas"]?.jsonArray }.getOrNull().orEmpty()

    val candidates = metas.mapNotNull { element ->
        val obj = element as? JsonObject ?: return@mapNotNull null
        val id = obj.stringValue("id")?.takeIf { it.startsWith("tt", ignoreCase = true) } ?: return@mapNotNull null
        val name = obj.stringValue("name").orEmpty()
        val relYear = (obj.stringValue("releaseInfo") ?: obj.stringValue("year"))?.let { yearExtractRegex.find(it)?.value }
        Triple(id, name, relYear)
    }
    if (candidates.isEmpty()) return null

    if (expectedYear != null) {
        candidates.firstOrNull { (_, name, y) ->
            val normName = name.lowercase().replace(Regex("""[^a-z0-9\s]"""), "").replace(Regex("""\s+"""), " ").trim()
            normName == normalizedTarget && y == expectedYear
        }?.let { return it.first }
    }
    return candidates.firstOrNull { (_, name, _) ->
        val normName = name.lowercase().replace(Regex("""[^a-z0-9\s]"""), "").replace(Regex("""\s+"""), " ").trim()
        normName == normalizedTarget
    }?.first
}

data class SubtitleRequestExtras(
    val filename: String? = null,
    val videoSize: Long? = null,
    val videoHash: String? = null,
) {
    fun toPathSegment(): String? = buildList {
        videoHash?.trim()?.takeIf(String::isNotBlank)?.let { hash ->
            add("videoHash=${hash.encodeAddonPathSegment()}")
        }
        videoSize?.takeIf { it > 0L }?.let { size ->
            add("videoSize=$size")
        }
        filename?.trim()?.takeIf(String::isNotBlank)?.let { name ->
            add("filename=${name.encodeAddonPathSegment()}")
        }
    }.joinToString(separator = "&").ifBlank { null }

    companion object {
        fun from(hints: StreamBehaviorHints): SubtitleRequestExtras? =
            SubtitleRequestExtras(
                filename = hints.filename,
                videoSize = hints.videoSize,
                videoHash = hints.videoHash,
            ).takeIf { it.toPathSegment() != null }

        /**
         * Creates extras from stream behavior hints with a filename fallback
         * derived from the playback URL (same pattern as NuvioTV's
         * `streamFilenameFromUrl`).
         */
        fun from(hints: StreamBehaviorHints, sourceUrl: String?): SubtitleRequestExtras? {
            val filename = hints.filename ?: sourceUrl?.let(::sourceFilenameFromUrl)
            return SubtitleRequestExtras(
                filename = filename,
                videoSize = hints.videoSize,
                videoHash = hints.videoHash,
            ).takeIf { it.toPathSegment() != null }
        }
    }
}

internal fun buildSubtitleRequestUrl(
    manifestUrl: String,
    type: String,
    videoId: String,
    extras: SubtitleRequestExtras? = null,
): String = buildAddonResourceUrl(
    manifestUrl = manifestUrl,
    resource = "subtitles",
    type = canonicalSubtitleType(type),
    id = videoId,
    extraPathSegment = extras?.toPathSegment(),
)

internal fun addonSubtitleRequests(
    type: String,
    videoId: String,
    extras: SubtitleRequestExtras? = null,
): List<SubtitleAddonRequest> {
    if (ServerItemRef.isServerId(videoId)) return emptyList()
    val requestType = canonicalSubtitleType(type)
    return AddonRepository.uiState.value.addons.enabledAddons().mapNotNull { addon ->
        val manifest = addon.manifest ?: return@mapNotNull null
        if (manifest.resources.none { resource ->
                (resource.name.equals("subtitles", true) || resource.name.equals("subtitle", true)) &&
                    resource.supportsSubtitleType(requestType, videoId)
            }) return@mapNotNull null
        SubtitleAddonRequest(
            url = buildSubtitleRequestUrl(manifest.transportUrl, requestType, videoId, extras),
            addonId = manifest.id,
            addonName = addon.displayTitle,
        )
    }
}

internal suspend fun loadAddonSubtitles(
    requests: List<SubtitleAddonRequest>,
    onLoaded: (SubtitleAddonRequest, List<AddonSubtitle>) -> Unit = { _, _ -> },
): List<AddonSubtitle> = supervisorScope {
    requests.map { request ->
        async {
            val subtitles = try {
                withTimeoutOrNull(10_000L) {
                    parseAddonSubtitles(fetchAddonResponseText(request.url), request)
                }.orEmpty()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                emptyList()
            }
            currentCoroutineContext().ensureActive()
            onLoaded(request, subtitles)
            subtitles
        }
    }.awaitAll().flatten()
}

private suspend fun parseAddonSubtitles(response: String, request: SubtitleAddonRequest): List<AddonSubtitle> {
    val subtitles = Json.parseToJsonElement(response).jsonObject["subtitles"]?.jsonArray.orEmpty()
    return subtitles.mapIndexedNotNull { index, element ->
        val obj = element as? JsonObject ?: return@mapIndexedNotNull null
        val url = obj.stringValue("url") ?: return@mapIndexedNotNull null
        val language = listOf("lang", "language", "languageCode", "locale", "label")
            .firstNotNullOfOrNull(obj::stringValue) ?: "unknown"
        val addonProvidedId = obj.stringValue("id")
        AddonSubtitle(
            id = addonProvidedId ?: "${request.addonId}_$index",
            url = url,
            language = normalizeLanguageCode(language) ?: language,
            display = getString(
                Res.string.player_addon_subtitle_display_format,
                getLanguageLabelForCode(language),
                request.addonName,
            ),
            addonName = request.addonName,
            label = addonProvidedId?.takeIf { it != language && it != url },
            title = obj.stringValue("label"),
        )
    }
}

private fun canonicalSubtitleType(type: String): String =
    if (type.equals("tv", ignoreCase = true)) "series" else type.lowercase()

private fun AddonResource.supportsSubtitleType(type: String, videoId: String): Boolean {
    val canonical = canonicalSubtitleType(type)
    val typeMatches = types.isEmpty() || types.any { canonicalSubtitleType(it).equals(canonical, ignoreCase = true) }
    return typeMatches && (idPrefixes.isEmpty() || idPrefixes.any { videoId.startsWith(it) })
}

private fun JsonObject.stringValue(name: String): String? =
    this[name]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
