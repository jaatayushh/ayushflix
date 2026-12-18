package com.nuvio.app.features.streams

import com.nuvio.app.features.addons.httpRequestRaw
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.TimeSource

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

    fun recommendationKey(stream: StreamItem): String = buildString {
        append(stream.infoHash?.takeIf { it.isNotBlank() } ?: stream.playableDirectUrl ?: stream.externalOpenUrl ?: stream.url ?: "")
        append('|')
        append(stream.fileIdx ?: -1)
        append('|')
        append(stream.addonId)
        append('|')
        append(stream.name ?: "")
        append('|')
        append(stream.description ?: "")
        append('|')
        append(stream.title ?: "")
    }

    suspend fun selectRecommendedStreamKey(groups: List<AddonStreamGroup>): String? {
        val candidates = groups
            .asSequence()
            .flatMap { it.streams.asSequence() }
            .filter { stream ->
                stream.playableDirectUrl != null ||
                    stream.serverTarget != null ||
                    stream.debridCacheStatus?.state == StreamDebridCacheState.CACHED ||
                    stream.isDirectDebridStream
            }
            .toList()
        if (candidates.isEmpty()) return null

        val caps = StreamPlatformCapabilities.detect()
        val preScored = candidates.map { stream ->
            stream to scoreStreamBase(stream, caps)
        }.sortedByDescending { it.second }

        val probeTargets = preScored
            .map { it.first }
            .filter { stream ->
                val url = stream.playableDirectUrl.orEmpty()
                url.startsWith("http://", ignoreCase = true) || url.startsWith("https://", ignoreCase = true)
            }
            .distinctBy { it.playableDirectUrl }
            .take(4)

        val probeByUrl = if (probeTargets.isNotEmpty()) {
            coroutineScope {
                probeTargets.map { stream ->
                    val url = stream.playableDirectUrl!!
                    async { url to probeHttpCandidate(url, stream.behaviorHints.proxyHeaders?.request.orEmpty()) }
                }.associate { it.await() }
            }
        } else {
            emptyMap()
        }

        val best = preScored.maxByOrNull { (stream, baseScore) ->
            val probe = stream.playableDirectUrl?.let { probeByUrl[it] }
            baseScore + scoreProbe(stream, probe)
        }?.first ?: return null

        return recommendationKey(best)
    }

    fun promoteRecommendedStream(
        groups: List<AddonStreamGroup>,
        recommendedKey: String?,
    ): List<AddonStreamGroup> {
        if (recommendedKey.isNullOrBlank() || groups.isEmpty()) return groups
        val targetGroupIndex = groups.indexOfFirst { group ->
            group.streams.any { recommendationKey(it) == recommendedKey }
        }
        if (targetGroupIndex < 0) return groups

        val targetGroup = groups[targetGroupIndex]
        val streamIndex = targetGroup.streams.indexOfFirst { recommendationKey(it) == recommendedKey }
        val reorderedGroup = if (streamIndex > 0) {
            val reorderedStreams = ArrayList<StreamItem>(targetGroup.streams.size).apply {
                add(targetGroup.streams[streamIndex])
                targetGroup.streams.forEachIndexed { idx, item ->
                    if (idx != streamIndex) add(item)
                }
            }
            targetGroup.copy(streams = reorderedStreams)
        } else {
            targetGroup
        }

        return ArrayList<AddonStreamGroup>(groups.size).apply {
            add(reorderedGroup)
            groups.forEachIndexed { idx, item ->
                if (idx != targetGroupIndex) add(item)
            }
        }
    }

    private fun scoreStreamBase(
        stream: StreamItem,
        caps: StreamDeviceCapabilities,
    ): Double {
        var score = 0.0
        val text = buildSearchText(stream)
        val url = stream.playableDirectUrl.orEmpty().lowercase()
        val sizeBytes = stream.behaviorHints.videoSize
            ?: stream.debridCacheStatus?.cachedSize
            ?: stream.clientResolve?.stream?.raw?.size
        val sizeGb = if (sizeBytes != null && sizeBytes > 0L) {
            sizeBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
        } else {
            null
        }

        if (stream.playableDirectUrl != null || stream.serverTarget != null) {
            score += 75.0
        } else if (stream.debridCacheStatus?.state == StreamDebridCacheState.CACHED || stream.isDirectDebridStream) {
            score += 65.0
        } else {
            score -= 220.0
        }

        if (stream.debridCacheStatus?.state == StreamDebridCacheState.CACHED || stream.isDirectDebridStream) {
            score += 45.0
        }

        if (RegexCam.containsMatchIn(text)) {
            score -= 180.0
        }

        val is4k = Regex4k.containsMatchIn(text)
        val is1080 = Regex1080.containsMatchIn(text)
        val is720 = Regex720.containsMatchIn(text)
        val is480 = Regex480.containsMatchIn(text)

        score += when {
            is4k -> if (caps.supports4k) {
                if (sizeGb != null && sizeGb > 30.0) 95.0 else 125.0
            } else {
                -140.0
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

        val isDash = stream.streamType.equals("dash", ignoreCase = true) || ".mpd" in url
        val isHls = stream.streamType.equals("hls", ignoreCase = true) || ".m3u8" in url
        val isMp4 = ".mp4" in url || stream.behaviorHints.filename?.endsWith(".mp4", ignoreCase = true) == true
        val isMkv = ".mkv" in url || stream.behaviorHints.filename?.endsWith(".mkv", ignoreCase = true) == true

        score += when {
            isMp4 -> 18.0
            isHls || isDash -> 15.0
            isMkv -> 10.0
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
        url: String,
        headers: Map<String, String>,
    ): ProbeResult? {
        val started = TimeSource.Monotonic.markNow()
        val response = withTimeoutOrNull(2200L) {
            runCatching {
                httpRequestRaw(
                    method = "HEAD",
                    url = url,
                    headers = headers,
                    body = "",
                    followRedirects = true,
                    maxResponseBodyBytes = 4096,
                )
            }.getOrNull()
        } ?: return ProbeResult(ok = false, ttfbMs = 2200L, supportsRange = false)

        val elapsedMs = started.elapsedNow().inWholeMilliseconds.coerceAtLeast(1L)
        val ok = response.status in 200..399 || response.status == 405
        val acceptRanges = response.headers.entries
            .firstOrNull { it.key.equals("accept-ranges", ignoreCase = true) }
            ?.value
            ?.contains("bytes", ignoreCase = true) == true

        return ProbeResult(
            ok = ok,
            ttfbMs = elapsedMs,
            supportsRange = acceptRanges,
        )
    }

    private fun scoreProbe(stream: StreamItem, probe: ProbeResult?): Double {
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

        val sizeBytes = stream.behaviorHints.videoSize
            ?: stream.debridCacheStatus?.cachedSize
            ?: stream.clientResolve?.stream?.raw?.size
        if (sizeBytes != null && sizeBytes > 16L * 1024 * 1024 * 1024 && probe.ttfbMs > 900L) {
            delta -= 40.0
        }

        return delta
    }

    private fun buildSearchText(stream: StreamItem): String = buildString {
        stream.name?.let { append(it).append(' ') }
        stream.title?.let { append(it).append(' ') }
        stream.description?.let { append(it).append(' ') }
        stream.behaviorHints.filename?.let { append(it).append(' ') }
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
