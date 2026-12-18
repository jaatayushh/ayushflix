package com.nuvio.app.core.firebase

import com.nuvio.app.core.storage.DesktopStorage
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection

internal actual object SupportPopupPlatform {
    private val store = DesktopStorage.store("ayushflix_support_popup")
    private const val KEY_LAUNCH_COUNT = "launch_count"
    private const val KEY_DONOR_SUPPRESSED = "donor_suppressed"

    actual fun getAndIncrementLaunchCount(): Int {
        val next = (store.getInt(KEY_LAUNCH_COUNT) ?: 0) + 1
        store.putInt(KEY_LAUNCH_COUNT, next)
        return next
    }

    actual fun isDonorSuppressedLocally(): Boolean =
        store.getBoolean(KEY_DONOR_SUPPRESSED) == true

    actual fun setDonorSuppressedLocally(value: Boolean) {
        store.putBoolean(KEY_DONOR_SUPPRESSED, value)
    }

    actual fun shareAppInvite(title: String, text: String): Boolean {
        runCatching {
            Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null)
        }
        return false
    }

    actual fun readAnnouncementState(): String? =
        store.getString("admin_ann_state_json")

    actual fun writeAnnouncementState(value: String) {
        store.putString("admin_ann_state_json", value)
    }

    actual fun platformKey(): String = "desktop"
}
