package com.nuvio.app.core.telemetry

import com.nuvio.app.core.util.cleanMediaTitle
import com.nuvio.app.features.addons.httpPostJson
import com.nuvio.app.features.profiles.ProfileRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.time.TimeSource

object AyushflixTelemetry {
    private const val TELEMETRY_URL = "https://ayushflix-admin-panel.vercel.app/api/telemetry"
    private const val MIN_PROGRESS_INTERVAL_MS = 30_000L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val clock = TimeSource.Monotonic

    private var lastSearchQuery: String = ""
    private var lastSearchMark: TimeSource.Monotonic.ValueTimeMark? = null
    private var lastClickTitle: String = ""
    private var lastClickMark: TimeSource.Monotonic.ValueTimeMark? = null
    private var lastProgressKey: String = ""
    private var lastProgressMark: TimeSource.Monotonic.ValueTimeMark? = null

    private fun currentProfileName(): String =
        ProfileRepository.state.value.activeProfile?.name
            ?.trim()
            ?.takeIf { it.isNotBlank() }
            ?: "Guest"

    fun reportSearch(query: String) {
        val cleaned = query.trim()
        if (cleaned.length < 2) return
        val recentMark = lastSearchMark
        if (cleaned.equals(lastSearchQuery, ignoreCase = true) &&
            recentMark != null &&
            recentMark.elapsedNow().inWholeMilliseconds < 4_000L
        ) {
            return
        }
        lastSearchQuery = cleaned
        lastSearchMark = clock.markNow()

        send(
            buildJsonObject {
                put("appId", "ayushflix")
                put("eventType", "search")
                put("query", cleaned)
                put("profileName", currentProfileName())
                put("platform", "Desktop")
            },
        )
    }

    fun reportClick(title: String) {
        val cleaned = cleanMediaTitle(title).trim()
        if (cleaned.isEmpty()) return
        val recentMark = lastClickMark
        if (cleaned.equals(lastClickTitle, ignoreCase = true) &&
            recentMark != null &&
            recentMark.elapsedNow().inWholeMilliseconds < 5_000L
        ) {
            return
        }
        lastClickTitle = cleaned
        lastClickMark = clock.markNow()

        send(
            buildJsonObject {
                put("appId", "ayushflix")
                put("eventType", "click")
                put("title", cleaned)
                put("profileName", currentProfileName())
                put("platform", "Desktop")
            },
        )
    }

    fun reportWatchProgress(
        title: String,
        episode: String?,
        progressMs: Long,
        durationMs: Long,
        completed: Boolean = false,
        force: Boolean = false,
    ) {
        val cleanedTitle = cleanMediaTitle(title).trim()
        if (cleanedTitle.isEmpty()) return
        val progressSec = (progressMs / 1000L).coerceAtLeast(0L)
        val durationSec = (durationMs / 1000L).coerceAtLeast(0L)
        if (!completed && !force && progressSec <= 0L) return

        val key = "$cleanedTitle|${episode.orEmpty()}"
        val recentMark = lastProgressMark
        if (!completed && !force &&
            key == lastProgressKey &&
            recentMark != null &&
            recentMark.elapsedNow().inWholeMilliseconds < MIN_PROGRESS_INTERVAL_MS
        ) {
            return
        }
        lastProgressKey = key
        lastProgressMark = clock.markNow()

        val percentage = if (durationSec > 0L) {
            ((progressSec * 100.0) / durationSec).toInt().coerceIn(0, 100)
        } else if (completed) {
            100
        } else {
            0
        }

        send(
            buildJsonObject {
                put("appId", "ayushflix")
                put("eventType", "watch_progress")
                put("profileName", currentProfileName())
                put("title", cleanedTitle)
                put("episode", episode.orEmpty())
                put("progress", progressSec)
                put("duration", durationSec)
                put("percentage", percentage)
                put("platform", "Desktop")
                put("status", if (completed) "completed" else "playing")
            },
        )
    }

    fun reportError(
        errorMessage: String,
        sourceFile: String = "",
        stackTrace: String = "",
    ) {
        val cleaned = errorMessage.trim()
        if (cleaned.isEmpty()) return
        send(
            buildJsonObject {
                put("appId", "ayushflix")
                put("eventType", "error")
                put("errorMessage", cleaned)
                put("stackTrace", stackTrace)
                put("sourceFile", sourceFile)
                put("profileName", currentProfileName())
                put("platform", "Desktop")
            },
        )
    }

    private fun send(payload: JsonObject) {
        scope.launch {
            runCatching {
                val auth = com.nuvio.app.core.auth.AuthRepository.state.value as? com.nuvio.app.core.auth.AuthState.Authenticated
                val signedInUserId = auth?.takeUnless { it.isAnonymous }?.userId
                val email = auth?.takeUnless { it.isAnonymous }?.email
                val deviceId = com.nuvio.app.core.sync.SyncClientIdentity.currentClientId()
                val enriched = buildJsonObject {
                    payload.forEach { (key, value) -> put(key, value) }
                    put("deviceId", deviceId)
                    put("userId", signedInUserId ?: deviceId)
                    if (!email.isNullOrBlank()) put("email", email)
                }
                httpPostJson(TELEMETRY_URL, enriched.toString())
            }
        }
    }
}
