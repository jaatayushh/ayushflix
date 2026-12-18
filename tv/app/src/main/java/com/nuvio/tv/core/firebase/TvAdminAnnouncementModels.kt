package com.nuvio.tv.core.firebase

import android.content.Context
import java.net.URI
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import org.json.JSONObject

data class TvAnnouncementButton(
    val id: String,
    val label: String,
    val actionType: String,
    val url: String,
    val style: String
)

data class TvAdminAnnouncement(
    val id: String,
    val enabled: Boolean,
    val kind: String,
    val badge: String,
    val title: String,
    val message: String,
    val imageUrl: String,
    val accentColor: String,
    val targetPlatforms: List<String>,
    val displayMode: String,
    val maxImpressions: Int,
    val launchInterval: Int,
    val startAfterLaunches: Int,
    val autoDismissSec: Int,
    val dismissible: Boolean,
    val showQrForLinks: Boolean,
    val buttons: List<TvAnnouncementButton>,
    val expiresAt: Long
)

object TvAdminAnnouncementController {
    private const val PREFS_NAME = "ayushflix_tv_admin_ann_v1"
    private const val STATE_KEY = "seen_state_json"
    private const val DAY_MS = 24L * 60L * 60L * 1000L

    private var hasEvaluatedThisSession = false

    private val _activePopup = MutableStateFlow<TvAdminAnnouncement?>(null)
    val activePopup: StateFlow<TvAdminAnnouncement?> = _activePopup.asStateFlow()

    private val _activeBanner = MutableStateFlow<TvAdminAnnouncement?>(null)
    val activeBanner: StateFlow<TvAdminAnnouncement?> = _activeBanner.asStateFlow()

    suspend fun evaluateOnAppLaunch(context: Context): Boolean {
        if (hasEvaluatedThisSession) return false
        hasEvaluatedThisSession = true

        val root = TvFirebaseBackend.getAdminAnnouncementsJson() ?: return false
        val activeObj = root["activePopup"] as? JsonObject ?: return false
        val announcement = parseAnnouncement(activeObj) ?: return false
        if (!announcement.enabled) return false

        val nowMs = System.currentTimeMillis()
        if (announcement.expiresAt > 0L && nowMs >= announcement.expiresAt) return false

        val targets = announcement.targetPlatforms
        if (!targets.contains("all") && !targets.contains("tv")) return false

        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val rootState = runCatching {
            val raw = prefs.getString(STATE_KEY, null).orEmpty()
            if (raw.isBlank()) JSONObject() else JSONObject(raw)
        }.getOrElse { JSONObject() }

        val entry = rootState.optJSONObject(announcement.id) ?: JSONObject()
        val prevShown = entry.optInt("shownCount", 0).coerceAtLeast(0)
        val prevLastShown = entry.optLong("lastShownAt", 0L).coerceAtLeast(0L)
        val launchCount = entry.optInt("launchCount", 0).coerceAtLeast(0) + 1
        entry.put("launchCount", launchCount)
        rootState.put(announcement.id, entry)

        fun persistState() {
            // Trim older ids to keep SharedPreferences bounded
            while (rootState.length() > 20) {
                val firstKey = rootState.keys().asSequence().firstOrNull() ?: break
                rootState.remove(firstKey)
            }
            prefs.edit().putString(STATE_KEY, rootState.toString()).apply()
        }

        val effectiveMax = if (announcement.maxImpressions > 0) {
            announcement.maxImpressions
        } else if (announcement.displayMode == "once") {
            1
        } else {
            0
        }
        if (effectiveMax > 0 && prevShown >= effectiveMax) {
            persistState()
            return false
        }
        if (launchCount <= announcement.startAfterLaunches) {
            persistState()
            return false
        }
        val offset = launchCount - announcement.startAfterLaunches - 1
        if (announcement.launchInterval > 1 && offset % announcement.launchInterval != 0) {
            persistState()
            return false
        }
        if (announcement.displayMode == "daily" && prevLastShown > 0L && nowMs - prevLastShown < DAY_MS) {
            persistState()
            return false
        }

        entry.put("shownCount", prevShown + 1)
        entry.put("lastShownAt", nowMs)
        rootState.put(announcement.id, entry)
        persistState()

        val showBanner = announcement.kind == "notification" || announcement.kind == "both"
        val showDialog = announcement.kind == "popup" || announcement.kind == "both"
        if (showBanner) {
            _activeBanner.value = announcement
        }
        if (showDialog) {
            _activePopup.value = announcement
        }
        return showDialog
    }

    fun dismissPopup() {
        _activePopup.value = null
    }

    fun dismissBanner() {
        _activeBanner.value = null
    }

    private fun parseAnnouncement(obj: JsonObject): TvAdminAnnouncement? {
        val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val message = obj["message"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (id.isEmpty() || title.isEmpty() || message.isEmpty()) return null

        val enabled = (obj["enabled"] as? JsonPrimitive)?.booleanOrNull ?: true
        val kind = obj["kind"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.ROOT)
            ?.takeIf { it in setOf("popup", "notification", "both") } ?: "popup"

        var displayMode = obj["displayMode"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.ROOT)
            ?.takeIf { it in setOf("once", "daily", "always") } ?: "once"

        val maxImpressionsRaw = (obj["maxImpressions"] as? JsonPrimitive)?.intOrNull
        val maxImpressions = (maxImpressionsRaw ?: if (displayMode == "once") 1 else 0).coerceIn(0, 100)
        if (maxImpressions > 1 && displayMode == "once") {
            displayMode = "always"
        }

        val targetPlatforms = (obj["targetPlatforms"] as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.lowercase(Locale.ROOT)?.takeIf(String::isNotEmpty) }
            ?.takeIf { it.isNotEmpty() }
            ?: listOf("all")

        val buttons = (obj["buttons"] as? JsonArray)
            ?.take(3)
            ?.mapIndexedNotNull { idx, element ->
                val b = element as? JsonObject ?: return@mapIndexedNotNull null
                val label = b["label"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().take(42)
                if (label.isEmpty()) return@mapIndexedNotNull null
                val actionType = b["actionType"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.ROOT)
                    ?.takeIf { it in setOf("url", "dismiss", "share") } ?: "dismiss"
                val url = if (actionType == "url") {
                    sanitizeUrl(b["url"]?.jsonPrimitive?.contentOrNull).orEmpty()
                } else {
                    ""
                }
                if (actionType == "url" && url.isEmpty()) return@mapIndexedNotNull null
                val style = b["style"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.ROOT)
                    ?.takeIf { it == "primary" || it == "secondary" }
                    ?: if (idx == 0) "primary" else "secondary"
                TvAnnouncementButton(
                    id = b["id"]?.jsonPrimitive?.contentOrNull?.trim().takeUnless { it.isNullOrEmpty() } ?: "btn_${idx + 1}",
                    label = label,
                    actionType = actionType,
                    url = url,
                    style = style
                )
            }
            ?.takeIf { it.isNotEmpty() }
            ?: listOf(TvAnnouncementButton("btn_1", "Got It", "dismiss", "", "primary"))

        return TvAdminAnnouncement(
            id = id,
            enabled = enabled,
            kind = kind,
            badge = obj["badge"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().take(30),
            title = title.take(120),
            message = message.take(800),
            imageUrl = sanitizeHttpUrl(obj["imageUrl"]?.jsonPrimitive?.contentOrNull).orEmpty(),
            accentColor = obj["accentColor"]?.jsonPrimitive?.contentOrNull?.trim()
                ?.takeIf { Regex("^#[0-9A-Fa-f]{6}$").matches(it) } ?: "#E50914",
            targetPlatforms = targetPlatforms,
            displayMode = displayMode,
            maxImpressions = maxImpressions,
            launchInterval = ((obj["launchInterval"] as? JsonPrimitive)?.intOrNull ?: 1).coerceIn(1, 50),
            startAfterLaunches = ((obj["startAfterLaunches"] as? JsonPrimitive)?.intOrNull ?: 0).coerceIn(0, 50),
            autoDismissSec = ((obj["autoDismissSec"] as? JsonPrimitive)?.intOrNull ?: 0).coerceIn(0, 300),
            dismissible = (obj["dismissible"] as? JsonPrimitive)?.booleanOrNull ?: true,
            showQrForLinks = (obj["showQrForLinks"] as? JsonPrimitive)?.booleanOrNull ?: true,
            buttons = buttons,
            expiresAt = ((obj["expiresAt"] as? JsonPrimitive)?.longOrNull ?: 0L).coerceAtLeast(0L)
        )
    }

    private fun sanitizeUrl(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        val lower = value.lowercase(Locale.ROOT)
        if (lower.startsWith("javascript:") || lower.startsWith("data:") || lower.startsWith("vbscript:") || lower.startsWith("file:")) {
            return null
        }
        return runCatching {
            val scheme = URI(value).scheme?.lowercase(Locale.ROOT).orEmpty()
            if (scheme in setOf("http", "https", "mailto", "tg", "ayushflix")) value else null
        }.getOrNull()
    }

    private fun sanitizeHttpUrl(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null
        val lower = value.lowercase(Locale.ROOT)
        return if (lower.startsWith("https://") || lower.startsWith("http://")) value else null
    }
}
