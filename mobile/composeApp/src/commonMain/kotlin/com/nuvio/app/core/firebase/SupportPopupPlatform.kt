package com.nuvio.app.core.firebase

internal expect object SupportPopupPlatform {
    fun getAndIncrementLaunchCount(): Int
    fun isDonorSuppressedLocally(): Boolean
    fun setDonorSuppressedLocally(value: Boolean)
    fun shareAppInvite(title: String, text: String): Boolean
    fun readAnnouncementState(): String?
    fun writeAnnouncementState(value: String)
    fun platformKey(): String
}
