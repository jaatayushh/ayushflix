package com.cncverse.stremiobridge.ui

/**
 * Android actual — no-op (Android uses the native WebView-based CloudflareKiller
 * from the cloudstream-api.jar; the settings card is hidden on Android).
 */
object CloudflareSolverState {
    val isSupported: Boolean = false
    var enabled: Boolean = false
    val clearedDomainCount: Int get() = 0
    val tlsBoundDomainCount: Int get() = 0
    fun clearAll() {}
}
