package com.nuvio.app.features.streams

internal actual object StreamPlatformCapabilities {
    actual fun detect(): StreamDeviceCapabilities = StreamDeviceCapabilities(
        supports4k = true,
        supportsHevc = true,
        supportsAv1 = true,
        supportsHdr = true,
        supportsDolbyVision = false,
        supportsAtmosOrSurround = true,
    )
}
