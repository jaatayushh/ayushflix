package com.nuvio.app.features.watchprogress

import com.nuvio.app.features.details.MetaDetails
import com.nuvio.app.features.tracking.WatchProgressSource
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

internal data class WatchProgressMetadataKey(
    val metaId: String,
    val metaType: String,
)

internal fun WatchProgressEntry.metadataKey(): WatchProgressMetadataKey = WatchProgressMetadataKey(
    metaId = parentMetaId,
    metaType = parentMetaType.ifBlank { contentType },
)

private val RawImdbIdRegex = Regex("^tt\\d{5,}$", RegexOption.IGNORE_CASE)
private val RawPrefixedIdRegex = Regex(
    "^(imdb|tmdb|trakt|mal|kitsu|anilist|anidb|tvdb|yt_id|youtube|server|cloud|local|nuvio|http|https|urn):\\S+$",
    RegexOption.IGNORE_CASE,
)
private val RawColonNumericIdRegex = Regex("^[^\\s:]{2,}:\\d+(?::\\d+)*$")
private val RawUuidRegex = Regex("^[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}$", RegexOption.IGNORE_CASE)
private val RawHexIdRegex = Regex("^[0-9a-f]{8,}$", RegexOption.IGNORE_CASE)
private val RawOpaqueTokenRegex = Regex("^(?=.*\\d)(?=.*[a-zA-Z])[a-zA-Z0-9_-]{9,}$")

internal fun looksLikeRawContentIdTitle(
    candidate: String?,
    contentId: String?,
    videoId: String? = null,
): Boolean {
    val trimmed = candidate?.trim().orEmpty()
    if (trimmed.isEmpty()) return true
    val cleanContentId = contentId?.trim().orEmpty()
    if (cleanContentId.isNotEmpty()) {
        if (trimmed.equals(cleanContentId, ignoreCase = true)) return true
        if (':' in cleanContentId) {
            val suffix = cleanContentId.substringAfterLast(':').trim()
            if (suffix.isNotEmpty() && trimmed.equals(suffix, ignoreCase = true)) return true
        }
    }
    val cleanVideoId = videoId?.trim().orEmpty()
    if (cleanVideoId.isNotEmpty() && trimmed.equals(cleanVideoId, ignoreCase = true)) return true
    return RawImdbIdRegex.matches(trimmed) ||
        RawPrefixedIdRegex.matches(trimmed) ||
        RawColonNumericIdRegex.matches(trimmed) ||
        RawUuidRegex.matches(trimmed) ||
        RawHexIdRegex.matches(trimmed) ||
        RawOpaqueTokenRegex.matches(trimmed)
}

internal fun enrichWatchProgressEntry(
    current: WatchProgressEntry,
    meta: MetaDetails,
): WatchProgressEntry {
    val episodeVideo = if (current.seasonNumber != null && current.episodeNumber != null) {
        meta.videos.firstOrNull { video ->
            video.season == current.seasonNumber && video.episode == current.episodeNumber
        }
    } else {
        null
    }
    val resolvedTitle = meta.name
        .takeIf { it.isNotBlank() && !looksLikeRawContentIdTitle(it, current.parentMetaId, current.videoId) }
        ?: meta.name.takeIf { it.isNotBlank() && current.title.isBlank() }
        ?: current.title
    return current.copy(
        videoId = if (current.source != WatchProgressSourceLocal && episodeVideo != null) {
            episodeVideo.id.takeIf(String::isNotBlank) ?: current.videoId
        } else {
            current.videoId
        },
        title = resolvedTitle,
        poster = meta.poster?.takeIf(String::isNotBlank) ?: current.poster,
        background = meta.background?.takeIf(String::isNotBlank) ?: current.background,
        logo = meta.logo?.takeIf(String::isNotBlank) ?: current.logo,
        episodeTitle = episodeVideo?.title?.takeIf(String::isNotBlank) ?: current.episodeTitle,
        episodeThumbnail = episodeVideo?.thumbnail?.takeIf(String::isNotBlank) ?: current.episodeThumbnail,
        pauseDescription = episodeVideo?.overview?.takeIf(String::isNotBlank)
            ?: meta.description?.takeIf(String::isNotBlank)
            ?: current.pauseDescription,
    )
}

internal fun WatchProgressEntry.needsRemoteMetadataEnrichment(): Boolean =
    looksLikeRawContentIdTitle(title, parentMetaId, videoId) ||
        poster.isNullOrBlank() ||
        background.isNullOrBlank()

internal class ProviderProgressMetadataOverlay {
    private val lock = SynchronizedObject()
    private var source: WatchProgressSource? = null
    private val metadataByKey = mutableMapOf<WatchProgressMetadataKey, MetaDetails>()

    fun clear() {
        synchronized(lock) {
            source = null
            metadataByKey.clear()
        }
    }

    fun put(
        source: WatchProgressSource,
        key: WatchProgressMetadataKey,
        metadata: MetaDetails,
    ): Boolean = synchronized(lock) {
        if (this.source != source) {
            this.source = source
            metadataByKey.clear()
        }
        val previous = metadataByKey.put(key, metadata)
        previous != metadata
    }

    fun project(
        source: WatchProgressSource,
        entries: Collection<WatchProgressEntry>,
    ): List<WatchProgressEntry> {
        val metadata = synchronized(lock) {
            if (this.source == source) metadataByKey.toMap() else emptyMap()
        }
        if (metadata.isEmpty()) return entries.toList()
        return entries.map { entry ->
            metadata[entry.metadataKey()]
                ?.let { meta -> enrichWatchProgressEntry(current = entry, meta = meta) }
                ?: entry
        }
    }
}
