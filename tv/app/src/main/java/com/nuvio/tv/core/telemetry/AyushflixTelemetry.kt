package com.nuvio.tv.core.telemetry

import android.util.Log
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.SyncClientIdentity
import com.nuvio.tv.core.util.cleanMediaTitle
import com.nuvio.tv.domain.model.AuthState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AyushflixTelemetry @Inject constructor(
    private val profileManager: ProfileManager,
    private val syncClientIdentity: SyncClientIdentity,
    private val authManager: AuthManager
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .build()

    @Volatile private var lastSearchQuery: String = ""
    @Volatile private var lastSearchAtMs: Long = 0L
    @Volatile private var lastClickTitle: String = ""
    @Volatile private var lastClickAtMs: Long = 0L
    @Volatile private var lastProgressKey: String = ""
    @Volatile private var lastProgressAtMs: Long = 0L

    private fun currentProfileName(): String {
        val id = profileManager.activeProfileId.value
        return profileManager.profiles.value.firstOrNull { it.id == id }?.name?.takeIf { it.isNotBlank() } ?: "Guest"
    }

    fun reportSearch(query: String) {
        val cleaned = query.trim()
        if (cleaned.length < 2) return
        val now = System.currentTimeMillis()
        if (cleaned.equals(lastSearchQuery, ignoreCase = true) && now - lastSearchAtMs < 4_000L) return
        lastSearchQuery = cleaned
        lastSearchAtMs = now
        post(
            JSONObject().apply {
                put("appId", "ayushflix")
                put("eventType", "search")
                put("query", cleaned)
                put("profileName", currentProfileName())
                put("platform", "AndroidTV")
            }
        )
    }

    fun reportClick(title: String) {
        val cleaned = cleanMediaTitle(title)
        if (cleaned.isEmpty()) return
        val now = System.currentTimeMillis()
        if (cleaned.equals(lastClickTitle, ignoreCase = true) && now - lastClickAtMs < 5_000L) return
        lastClickTitle = cleaned
        lastClickAtMs = now
        post(
            JSONObject().apply {
                put("appId", "ayushflix")
                put("eventType", "click")
                put("title", cleaned)
                put("profileName", currentProfileName())
                put("platform", "AndroidTV")
            }
        )
    }

    fun reportWatchProgress(
        title: String,
        episode: String = "",
        progressMs: Long,
        durationMs: Long,
        completed: Boolean = false,
        force: Boolean = false
    ) {
        val cleaned = cleanMediaTitle(title)
        if (cleaned.isEmpty()) return
        val progressSec = (progressMs / 1000L).coerceAtLeast(0L)
        val durationSec = (durationMs / 1000L).coerceAtLeast(0L)
        if (!completed && !force && progressSec <= 0L) return

        val key = "$cleaned|$episode"
        val now = System.currentTimeMillis()
        if (!completed && !force && key == lastProgressKey && now - lastProgressAtMs < 30_000L) return
        lastProgressKey = key
        lastProgressAtMs = now

        val pct = if (durationSec > 0L) ((progressSec * 100L) / durationSec).toInt().coerceIn(0, 100) else if (completed) 100 else 0
        post(
            JSONObject().apply {
                put("appId", "ayushflix")
                put("eventType", "watch_progress")
                put("profileName", currentProfileName())
                put("title", cleaned)
                put("episode", episode)
                put("progress", progressSec)
                put("duration", durationSec)
                put("percentage", pct)
                put("platform", "AndroidTV")
                put("status", if (completed) "completed" else "playing")
            }
        )
    }

    fun reportError(message: String, sourceFile: String = "", stackTrace: String = "") {
        val cleaned = message.trim()
        if (cleaned.isEmpty()) return
        post(
            JSONObject().apply {
                put("appId", "ayushflix")
                put("eventType", "error")
                put("errorMessage", cleaned)
                put("stackTrace", stackTrace)
                put("sourceFile", sourceFile)
                put("profileName", currentProfileName())
                put("platform", "AndroidTV")
            }
        )
    }

    private fun post(payload: JSONObject) {
        runCatching {
            val devId = syncClientIdentity.currentClientId()
            if (devId.isNotBlank() && !payload.has("deviceId")) {
                payload.put("deviceId", devId)
            }
            val auth = authManager.authState.value as? AuthState.FullAccount
            if (auth != null) {
                if (!payload.has("userId") && auth.userId.isNotBlank()) payload.put("userId", auth.userId)
                if (!payload.has("email") && auth.email.isNotBlank()) payload.put("email", auth.email)
            }
        }
        scope.launch {
            runCatching {
                val req = Request.Builder()
                    .url(TELEMETRY_URL)
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                client.newCall(req).execute().close()
            }.onFailure {
                Log.w("AyushflixTelemetry", "Telemetry send failed", it)
            }
        }
    }

    companion object {
        private const val TELEMETRY_URL = "https://ayushflix-admin-panel.vercel.app/api/telemetry"
    }
}
