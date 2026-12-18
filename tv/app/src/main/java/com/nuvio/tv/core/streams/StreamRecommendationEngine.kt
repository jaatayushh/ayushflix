package com.nuvio.tv.core.streams

import android.content.Context
import android.hardware.display.DisplayManager
import android.media.MediaCodecList
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.view.Display
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamDebridCacheState
import com.nuvio.tv.ui.screens.player.PlayerPlaybackNetworking
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Request
import java.util.concurrent.TimeUnit

internal object StreamRecommendationEngine {
    private val RegexHevc = Regex("""\b(hevc|h\.?265|x265)\b""", RegexOption.IGNORE_CASE)
    private val RegexAv1 = Regex("""\bav1\b""", RegexOption.IGNORE_CASE)
    private val RegexDv = Regex("""\b(dv|dovi|dolby\s*vision)\b""", RegexOption.IGNORE_CASE)
    private val RegexHdr = Regex("""\b(hdr10\+?|hdr|hlg)\b""", RegexOption.IGNORE_CASE)
    private val Regex4k = Regex("""\b(2160p|4k|uhd)\b""", RegexOption.IGNORE_CASE)
    private val Regex1080 = Regex("""\b1080[pi]\b""", RegexOption.IGNORE_CASE)
    private val Regex720 = Regex("""\b720[pi]\b""", RegexOption.IGNORE_CASE)
    private val Regex480 = Regex("""\b(480[pi]|360p)\b""", RegexOption.IGNORE_CASE)
    private val RegexRemux = Regex("""\bremux\b""", RegexOption.IGNORE_CASE)
    private val RegexSurround = Regex("""\b(truehd|atmos|dts[\s.-]?hd|dts|eac3|ac3|dd\+?5\.1|7\.1|5\.1)\b""", RegexOption.IGNORE_CASE)
    private val RegexCam = Regex("""\b(cam|hdcam|ts|telesync|hdts|camrip)\b""", RegexOption.IGNORE_CASE)

    internal data class TvDeviceCapabilities(
        val supports4k: Boolean,
        val supportsHevc: Boolean,
        val supportsAv1: Boolean,
        val supportsHdr: Boolean,
        val supportsDolbyVision: Boolean,
        val supportsAtmosOrSurround: Boolean,
        val downstreamKbps: Int?,
    )

    fun recommendationKey(stream: Stream): String = buildString {
        append(stream.infoHash?.takeIf { it.isNotBlank() } ?: stream.getStreamUrl() ?: stream.externalUrl ?: stream.url ?: "")
        append('|')
        append(stream.fileIdx ?: -1)
        append('|')
        append(stream.addonName)
        append('|')
        append(stream.name ?: "")
        append('|')
        append(stream.description ?: "")
        append('|')
        append(stream.title ?: "")
    }

    suspend fun selectRecommendedStreamKey(
        context: Context,
        streams: List<Stream>,
    ): String? = withContext(Dispatchers.IO) {
        val candidates = streams.filter { stream ->
            !stream.isUsenet() && (
                !stream.getStreamUrl().isNullOrBlank() ||
                    stream.serverTarget != null ||
                    stream.debridCacheStatus?.state == StreamDebridCacheState.CACHED ||
                    !stream.needsLocalDebridResolve()
                )
        }
        if (candidates.isEmpty()) return@withContext null

        val caps = detectCapabilities(context)
        val preScored = candidates.map { stream ->
            stream to scoreStreamBase(stream, caps)
        }.sortedByDescending { it.second }

        val probeTargets = preScored
            .map { it.first }
            .filter { stream ->
                val url = stream.getStreamUrl().orEmpty()
                url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
            }
            .distinctBy { it.getStreamUrl() }
            .take(4)

        val probeClient = PlayerPlaybackNetworking.playbackHttpClient.newBuilder()
            .callTimeout(2400, TimeUnit.MILLISECONDS)
            .connectTimeout(1800, TimeUnit.MILLISECONDS)
            .readTimeout(1800, TimeUnit.MILLISECONDS)
            .build()

        val probeByUrl = if (probeTargets.isNotEmpty()) {
            coroutineScope {
                probeTargets.map { stream ->
                    val url = stream.getStreamUrl()!!
                    val headers = stream.behaviorHints?.proxyHeaders?.request.orEmpty()
                    async { url to probeHttpCandidate(probeClient, url, headers) }
                }.associate { it.await() }
            }
        } else {
            emptyMap()
        }

        val best = preScored.maxByOrNull { (stream, baseScore) ->
            val probe = stream.getStreamUrl()?.let { probeByUrl[it] }
            baseScore + scoreProbe(stream, probe, caps.downstreamKbps)
        }?.first ?: return@withContext null

        recommendationKey(best)
    }

    fun promoteRecommendedStream(
        streams: List<Stream>,
        recommendedKey: String?,
    ): List<Stream> {
        if (recommendedKey.isNullOrBlank() || streams.isEmpty()) return streams
        val index = streams.indexOfFirst { recommendationKey(it) == recommendedKey }
        if (index <= 0) return streams
        return ArrayList<Stream>(streams.size).apply {
            add(streams[index])
            streams.forEachIndexed { idx, item ->
                if (idx != index) add(item)
            }
        }
    }

    private fun detectCapabilities(context: Context): TvDeviceCapabilities {
        var supportsHevc = false
        var supportsAv1 = false
        var supportsDolbyVision = false
        var supports4kCodec = false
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
                                supports4kCodec = true
                            }
                        }
                        mime == "video/av01" -> supportsAv1 = true
                        mime == "video/dolby-vision" -> supportsDolbyVision = true
                        mime == "audio/ac3" || mime == "audio/eac3" || mime == "audio/eac3-joc" ||
                            mime == "audio/true-hd" || mime == "audio/vnd.dts" -> supportsAtmosOrSurround = true
                    }
                }
            }
        }

        val supports4kDisplay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                val dm = context.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
                val display = dm?.getDisplay(Display.DEFAULT_DISPLAY)
                display?.supportedModes?.any { it.physicalWidth >= 3840 || it.physicalHeight >= 2160 } ?: true
            }.getOrDefault(true)
        } else {
            false
        }

        val downstreamKbps = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val nc = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
                nc?.linkDownstreamBandwidthKbps?.takeIf { it > 0 }
            }.getOrNull()
        } else {
            null
        }

        return TvDeviceCapabilities(
            supports4k = supports4kCodec && supports4kDisplay,
            supportsHevc = supportsHevc,
            supportsAv1 = supportsAv1,
            supportsHdr = supportsDolbyVision || (supportsHevc && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N),
            supportsDolbyVision = supportsDolbyVision,
            supportsAtmosOrSurround = supportsAtmosOrSurround,
            downstreamKbps = downstreamKbps,
        )
    }

    private fun scoreStreamBase(
        stream: Stream,
        caps: TvDeviceCapabilities,
    ): Double {
        var score = 0.0
        val text = buildSearchText(stream)
        val url = (stream.getStreamUrl() ?: "").lowercase()
        val sizeBytes = stream.behaviorHints?.videoSize
            ?: stream.debridCacheStatus?.cachedSize
            ?: stream.clientResolve?.stream?.raw?.size
        val sizeGb = if (sizeBytes != null && sizeBytes > 0L) {
            sizeBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
        } else {
            null
        }

        if (!stream.getStreamUrl().isNullOrBlank() || stream.serverTarget != null) {
            score += 75.0
        } else if (stream.debridCacheStatus?.state == StreamDebridCacheState.CACHED || stream.debridResolved) {
            score += 65.0
        } else {
            score -= 220.0
        }

        if (stream.debridCacheStatus?.state == StreamDebridCacheState.CACHED || stream.debridResolved) {
            score += 45.0
        }

        if (RegexCam.containsMatchIn(text)) {
            score -= 180.0
        }

        val is4k = Regex4k.containsMatchIn(text)
        val is1080 = Regex1080.containsMatchIn(text)
        val is720 = Regex720.containsMatchIn(text)
        val is480 = Regex480.containsMatchIn(text)

        val slowLink = caps.downstreamKbps != null && caps.downstreamKbps < 18_000
        score += when {
            is4k -> if (!caps.supports4k) {
                -140.0
            } else if (slowLink) {
                55.0
            } else if (sizeGb != null && sizeGb > 30.0) {
                95.0
            } else {
                125.0
            }
            is1080 -> 115.0
            is720 -> 80.0
            is480 -> 20.0
            else -> 65.0
        }

        if (RegexHevc.containsMatchIn(text)) {
            score += if (caps.supportsHevc) 14.0 else -180.0
        }
        if (RegexAv1.containsMatchIn(text)) {
            score += if (caps.supportsAv1) 10.0 else -180.0
        }

        val hasDv = RegexDv.containsMatchIn(text)
        val hasHdr = RegexHdr.containsMatchIn(text)
        if (hasDv) {
            score += when {
                caps.supportsDolbyVision -> 12.0
                hasHdr && caps.supportsHdr -> 4.0
                else -> -150.0
            }
        } else if (hasHdr) {
            score += if (caps.supportsHdr) 8.0 else -50.0
        }

        if (RegexSurround.containsMatchIn(text)) {
            score += if (caps.supportsAtmosOrSurround) 8.0 else -18.0
        }

        val isMp4 = ".mp4" in url || stream.behaviorHints?.filename?.endsWith(".mp4", ignoreCase = true) == true
        val isHlsOrDash = ".m3u8" in url || ".mpd" in url ||
            stream.declaredType.equals("hls", ignoreCase = true) ||
            stream.declaredType.equals("dash", ignoreCase = true)
        val isMkv = ".mkv" in url || stream.behaviorHints?.filename?.endsWith(".mkv", ignoreCase = true) == true

        score += when {
            isMp4 -> 18.0
            isHlsOrDash -> 15.0
            isMkv -> 12.0
            else -> 5.0
        }

        if (RegexRemux.containsMatchIn(text) && sizeGb != null && sizeGb > 35.0) {
            score -= 22.0
        } else if (sizeGb != null && sizeGb in 1.2..16.0) {
            score += 14.0
        }

        return score
    }

    private suspend fun probeHttpCandidate(
        client: okhttp3.OkHttpClient,
        url: String,
        headers: Map<String, String>,
    ): ProbeResult {
        val started = System.nanoTime()
        return withTimeoutOrNull(2200L) {
            runCatching {
                val requestBuilder = Request.Builder().url(url).head()
                headers.forEach { (key, value) -> requestBuilder.header(key, value) }
                client.newCall(requestBuilder.build()).execute().use { response ->
                    val elapsedMs = ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
                    val ok = response.isSuccessful || response.code == 405
                    val supportsRange = response.header("Accept-Ranges")
                        ?.contains("bytes", ignoreCase = true) == true
                    ProbeResult(ok = ok, ttfbMs = elapsedMs, supportsRange = supportsRange)
                }
            }.getOrElse {
                ProbeResult(ok = false, ttfbMs = 2200L, supportsRange = false)
            }
        } ?: ProbeResult(ok = false, ttfbMs = 2200L, supportsRange = false)
    }

    private fun scoreProbe(
        stream: Stream,
        probe: ProbeResult?,
        downstreamKbps: Int?,
    ): Double {
        if (probe == null) return 0.0
        if (!probe.ok) return -220.0

        var delta = when {
            probe.ttfbMs <= 250L -> 55.0
            probe.ttfbMs <= 550L -> 35.0
            probe.ttfbMs <= 1000L -> 12.0
            probe.ttfbMs <= 1700L -> -15.0
            else -> -45.0
        }
        if (probe.supportsRange) {
            delta += 18.0
        }

        val sizeBytes = stream.behaviorHints?.videoSize
            ?: stream.debridCacheStatus?.cachedSize
            ?: stream.clientResolve?.stream?.raw?.size
        if (sizeBytes != null && sizeBytes > 16L * 1024 * 1024 * 1024 && (probe.ttfbMs > 900L || (downstreamKbps != null && downstreamKbps < 25_000))) {
            delta -= 45.0
        }

        return delta
    }

    private fun buildSearchText(stream: Stream): String = buildString {
        stream.name?.let { append(it).append(' ') }
        stream.title?.let { append(it).append(' ') }
        stream.description?.let { append(it).append(' ') }
        stream.quality?.let { append(it).append(' ') }
        stream.behaviorHints?.filename?.let { append(it).append(' ') }
        stream.clientResolve?.torrentName?.let { append(it).append(' ') }
        stream.clientResolve?.filename?.let { append(it).append(' ') }
        stream.badges.forEach { append(it.name).append(' ') }
    }

    private data class ProbeResult(
        val ok: Boolean,
        val ttfbMs: Long,
        val supportsRange: Boolean,
    )
}
