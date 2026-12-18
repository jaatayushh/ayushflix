package com.nuvio.app.core.firebase

import io.ktor.util.date.GMTDate
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

internal data class AnnouncementButton(
    val id: String,
    val label: String,
    val actionType: String,
    val url: String,
    val style: String,
)

internal data class AdminAnnouncement(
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
    val buttons: List<AnnouncementButton>,
    val expiresAt: Long,
)

@Serializable
private data class AnnouncementSeenEntry(
    val shownCount: Int = 0,
    val lastShownAt: Long = 0L,
    val launchCount: Int = 0,
)

@Serializable
private data class AnnouncementSeenStore(
    val seenById: Map<String, AnnouncementSeenEntry> = emptyMap(),
)

internal object AdminAnnouncementController {
    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private val json = Json { ignoreUnknownKeys = true }

    private var hasEvaluatedThisSession = false

    private val _activePopup = MutableStateFlow<AdminAnnouncement?>(null)
    val activePopup: StateFlow<AdminAnnouncement?> = _activePopup.asStateFlow()

    private val _activeBanner = MutableStateFlow<AdminAnnouncement?>(null)
    val activeBanner: StateFlow<AdminAnnouncement?> = _activeBanner.asStateFlow()

    suspend fun evaluateOnAppLaunch(platform: String): Boolean {
        if (hasEvaluatedThisSession) return false
        hasEvaluatedThisSession = true

        val root = FirebaseRtdbBackend.getAdminAnnouncementsJson() ?: return false
        val activeObj = root["activePopup"] as? JsonObject ?: return false
        val announcement = parseAnnouncement(activeObj) ?: return false
        if (!announcement.enabled) return false

        val nowMs = GMTDate().timestamp
        if (announcement.expiresAt > 0L && nowMs >= announcement.expiresAt) return false

        val targetPlat = platform.trim().lowercase()
        val subPlat = SupportPopupPlatform.platformKey().trim().lowercase()
        val targets = announcement.targetPlatforms
        if (!targets.contains("all") && !targets.contains(targetPlat) && !targets.contains(subPlat)) {
            return false
        }

        val store = readStore()
        val prev = store.seenById[announcement.id] ?: AnnouncementSeenEntry()
        val launchCount = prev.launchCount.coerceAtLeast(0) + 1

        fun persistEntry(entry: AnnouncementSeenEntry) {
            val mutable = store.seenById.toMutableMap()
            mutable[announcement.id] = entry
            val trimmed = if (mutable.size > 20) {
                mutable.entries.toList().takeLast(20).associate { it.key to it.value }
            } else {
                mutable
            }
            runCatching {
                SupportPopupPlatform.writeAnnouncementState(
                    json.encodeToString(AnnouncementSeenStore(seenById = trimmed))
                )
            }
        }

        val updatedLaunchOnly = prev.copy(launchCount = launchCount)
        val effectiveMax = when {
            announcement.maxImpressions > 0 -> announcement.maxImpressions
            announcement.displayMode == "once" -> 1
            else -> 0
        }
        if (effectiveMax > 0 && prev.shownCount >= effectiveMax) {
            persistEntry(updatedLaunchOnly)
            return false
        }
        if (launchCount <= announcement.startAfterLaunches) {
            persistEntry(updatedLaunchOnly)
            return false
        }
        val offset = launchCount - announcement.startAfterLaunches - 1
        if (announcement.launchInterval > 1 && offset % announcement.launchInterval != 0) {
            persistEntry(updatedLaunchOnly)
            return false
        }
        if (announcement.displayMode == "daily" && prev.lastShownAt > 0L && nowMs - prev.lastShownAt < DAY_MS) {
            persistEntry(updatedLaunchOnly)
            return false
        }

        persistEntry(
            updatedLaunchOnly.copy(
                shownCount = prev.shownCount.coerceAtLeast(0) + 1,
                lastShownAt = nowMs,
            )
        )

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

    private fun readStore(): AnnouncementSeenStore {
        val raw = SupportPopupPlatform.readAnnouncementState().orEmpty()
        if (raw.isBlank()) return AnnouncementSeenStore()
        return runCatching { json.decodeFromString<AnnouncementSeenStore>(raw) }
            .getOrDefault(AnnouncementSeenStore())
    }

    private fun parseAnnouncement(obj: JsonObject): AdminAnnouncement? {
        val id = obj["id"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val title = obj["title"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val message = obj["message"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (id.isEmpty() || title.isEmpty() || message.isEmpty()) return null

        val enabled = (obj["enabled"] as? JsonPrimitive)?.booleanOrNull ?: true
        val kind = obj["kind"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase()
            ?.takeIf { it == "popup" || it == "notification" || it == "both" } ?: "popup"

        var displayMode = obj["displayMode"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase()
            ?.takeIf { it == "once" || it == "daily" || it == "always" } ?: "once"

        val maxImpressionsRaw = (obj["maxImpressions"] as? JsonPrimitive)?.intOrNull
        val maxImpressions = (maxImpressionsRaw ?: if (displayMode == "once") 1 else 0).coerceIn(0, 100)
        if (maxImpressions > 1 && displayMode == "once") {
            displayMode = "always"
        }

        val targetPlatforms = (obj["targetPlatforms"] as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.lowercase()?.takeIf(String::isNotEmpty) }
            ?.takeIf { it.isNotEmpty() }
            ?: listOf("all")

        val buttons = (obj["buttons"] as? JsonArray)
            ?.take(3)
            ?.mapIndexedNotNull { idx, element ->
                val b = element as? JsonObject ?: return@mapIndexedNotNull null
                val label = b["label"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty().take(42)
                if (label.isEmpty()) return@mapIndexedNotNull null
                val actionType = b["actionType"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase()
                    ?.takeIf { it == "url" || it == "dismiss" || it == "share" } ?: "dismiss"
                val url = if (actionType == "url") {
                    sanitizeActionUrl(b["url"]?.jsonPrimitive?.contentOrNull).orEmpty()
                } else {
                    ""
                }
                if (actionType == "url" && url.isEmpty()) return@mapIndexedNotNull null
                val style = b["style"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase()
                    ?.takeIf { it == "primary" || it == "secondary" }
                    ?: if (idx == 0) "primary" else "secondary"
                AnnouncementButton(
                    id = b["id"]?.jsonPrimitive?.contentOrNull?.trim().takeUnless { it.isNullOrEmpty() } ?: "btn_${idx + 1}",
                    label = label,
                    actionType = actionType,
                    url = url,
                    style = style,
                )
            }
            ?.takeIf { it.isNotEmpty() }
            ?: listOf(AnnouncementButton("btn_1", "Got It", "dismiss", "", "primary"))

        return AdminAnnouncement(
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
            expiresAt = ((obj["expiresAt"] as? JsonPrimitive)?.longOrNull ?: 0L).coerceAtLeast(0L),
        )
    }

    private fun sanitizeActionUrl(raw: String?): String? {
        val valClean = raw?.trim().orEmpty()
        if (valClean.isEmpty()) return null
        val lower = valClean.lowercase()
        val allowed = listOf("https://", "http://", "mailto:", "tg://", "ayushflix://")
        return if (allowed.any { lower.startsWith(it) }) valClean else null
    }

    private fun sanitizeHttpUrl(raw: String?): String? {
        val valClean = raw?.trim().orEmpty()
        if (valClean.isEmpty()) return null
        val lower = valClean.lowercase()
        return if (lower.startsWith("https://") || lower.startsWith("http://")) valClean else null
    }
}
