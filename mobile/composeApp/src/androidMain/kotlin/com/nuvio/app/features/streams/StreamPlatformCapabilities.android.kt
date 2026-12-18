package com.nuvio.app.features.streams

import android.media.MediaCodecList
import android.os.Build

internal actual object StreamPlatformCapabilities {
    private val cached: StreamDeviceCapabilities by lazy {
        var supportsHevc = false
        var supportsAv1 = false
        var supportsDolbyVision = false
        var supports4k = false
        var supportsAtmosOrSurround = false

        runCatching {
            val codecInfos = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
            for (info in codecInfos) {
                if (info.isEncoder) continue
                for (type in info.supportedTypes) {
                    val mime = type.lowercase()
                    when {
                        mime == "video/hevc" -> {
                            supportsHevc = true
                            val vc = runCatching { info.getCapabilitiesForType(type)?.videoCapabilities }.getOrNull()
                            if (vc != null && runCatching { vc.isSizeSupported(3840, 2160) }.getOrDefault(false)) {
                                supports4k = true
                            }
                        }
                        mime == "video/av01" -> supportsAv1 = true
                        mime == "video/dolby-vision" -> supportsDolbyVision = true
                        mime == "audio/ac3" || mime == "audio/eac3" || mime == "audio/eac3-joc" ||
                            mime == "audio/true-hd" || mime == "audio/vnd.dts" -> supportsAtmosOrSurround = true
                        mime == "video/avc" && !supports4k -> {
                            val vc = runCatching { info.getCapabilitiesForType(type)?.videoCapabilities }.getOrNull()
                            if (vc != null && runCatching { vc.isSizeSupported(3840, 2160) }.getOrDefault(false)) {
                                supports4k = true
                            }
                        }
                    }
                }
            }
        }

        StreamDeviceCapabilities(
            supports4k = supports4k,
            supportsHevc = supportsHevc,
            supportsAv1 = supportsAv1,
            supportsHdr = supportsDolbyVision || (supportsHevc && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N),
            supportsDolbyVision = supportsDolbyVision,
            supportsAtmosOrSurround = supportsAtmosOrSurround,
        )
    }

    actual fun detect(): StreamDeviceCapabilities = cached
}
