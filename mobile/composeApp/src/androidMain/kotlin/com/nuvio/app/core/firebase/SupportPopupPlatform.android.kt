package com.nuvio.app.core.firebase

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import java.lang.ref.WeakReference

internal actual object SupportPopupPlatform {
    private const val PREFS_NAME = "ayushflix_support_popup"
    private const val KEY_LAUNCH_COUNT = "launch_count"
    private const val KEY_DONOR_SUPPRESSED = "donor_suppressed"

    private var appContext: Context? = null
    private var prefs: SharedPreferences? = null
    private var activityRef: WeakReference<Activity>? = null

    fun initialize(context: Context) {
        val app = context.applicationContext
        appContext = app
        prefs = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun bindActivity(activity: Activity) {
        initialize(activity)
        activityRef = WeakReference(activity)
    }

    actual fun getAndIncrementLaunchCount(): Int {
        val store = prefs ?: return 1
        val next = store.getInt(KEY_LAUNCH_COUNT, 0) + 1
        store.edit().putInt(KEY_LAUNCH_COUNT, next).apply()
        return next
    }

    actual fun isDonorSuppressedLocally(): Boolean =
        prefs?.getBoolean(KEY_DONOR_SUPPRESSED, false) == true

    actual fun setDonorSuppressedLocally(value: Boolean) {
        prefs?.edit()?.putBoolean(KEY_DONOR_SUPPRESSED, value)?.apply()
    }

    actual fun shareAppInvite(title: String, text: String): Boolean {
        val activity = activityRef?.get()
        val targetContext = activity ?: appContext ?: return false
        return runCatching {
            val sendIntent = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_SUBJECT, title)
                putExtra(Intent.EXTRA_TEXT, text)
            }
            val chooser = Intent.createChooser(sendIntent, title)
            if (activity == null) {
                chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            targetContext.startActivity(chooser)
            true
        }.getOrDefault(false)
    }

    actual fun readAnnouncementState(): String? =
        prefs?.getString("admin_ann_state_json", null)

    actual fun writeAnnouncementState(value: String) {
        prefs?.edit()?.putString("admin_ann_state_json", value)?.apply()
    }

    actual fun platformKey(): String = "android"
}
