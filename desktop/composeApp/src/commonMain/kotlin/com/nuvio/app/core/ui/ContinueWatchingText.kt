package com.nuvio.app.core.ui

import androidx.compose.runtime.Composable
import com.nuvio.app.features.cloud.CloudLibraryContentType
import com.nuvio.app.core.i18n.localizedEpisodeTitle
import com.nuvio.app.features.watchprogress.ContinueWatchingItem
import com.nuvio.app.features.watchprogress.looksLikeRawContentIdTitle
import nuvio.composeapp.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
fun localizedContinueWatchingTitle(item: ContinueWatchingItem): String {
    if (!looksLikeRawContentIdTitle(item.title, item.parentMetaId, item.videoId)) {
        return item.title.trim()
    }
    val safeEpisodeTitle = localizedEpisodeTitle(item.episodeTitle, item.episodeNumber)
        ?.takeIf { !looksLikeRawContentIdTitle(it, item.parentMetaId, item.videoId) }
    if (!safeEpisodeTitle.isNullOrBlank()) {
        return safeEpisodeTitle
    }
    return when {
        item.parentMetaType.equals(CloudLibraryContentType, ignoreCase = true) ->
            stringResource(Res.string.library_source_cloud)
        item.seasonNumber != null ||
            item.parentMetaType.equals("series", ignoreCase = true) ||
            item.parentMetaType.equals("tv", ignoreCase = true) ->
            stringResource(Res.string.media_series)
        else ->
            stringResource(Res.string.media_movie)
    }
}

@Composable
fun localizedContinueWatchingSubtitle(item: ContinueWatchingItem, compact: Boolean = false): String {
    val seasonNumber = item.seasonNumber
    val episodeNumber = item.episodeNumber
    val episodeTitle = localizedEpisodeTitle(item.episodeTitle, item.episodeNumber)

    val base = when {
        seasonNumber != null && episodeNumber != null ->
            stringResource(Res.string.compose_player_episode_code_full, seasonNumber, episodeNumber)
        item.parentMetaType.equals(CloudLibraryContentType, ignoreCase = true) ->
            stringResource(Res.string.library_source_cloud)
        else ->
            stringResource(Res.string.media_movie)
    }

    return episodeTitle?.let { "$base • $it" } ?: base
}
