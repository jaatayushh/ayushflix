package com.nuvio.app.features.streams

internal data class StreamDeviceCapabilities(
    val supports4k: Boolean,
    val supportsHevc: Boolean,
    val supportsAv1: Boolean,
    val supportsHdr: Boolean,
    val supportsDolbyVision: Boolean,
    val supportsAtmosOrSurround: Boolean,
)

internal expect object StreamPlatformCapabilities {
    fun detect(): StreamDeviceCapabilities
}
