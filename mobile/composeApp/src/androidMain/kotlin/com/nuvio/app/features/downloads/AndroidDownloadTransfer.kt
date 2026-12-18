package com.nuvio.app.features.downloads

import com.nuvio.app.core.network.IPv4FirstDns
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLongArray
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import okhttp3.Call
import okhttp3.ConnectionPool
import okhttp3.Dispatcher
import okhttp3.OkHttpClient
import okhttp3.Request

private const val DOWNLOAD_BUFFER_BYTES = 256 * 1024
private const val PARALLEL_MIN_BYTES = 4L * 1024L * 1024L
private const val PARALLEL_SEGMENTS = 4
private const val SEG_CHECKPOINT_INTERVAL_BYTES = 512L * 1024L

internal val downloadHttpClient = OkHttpClient.Builder()
    .dns(IPv4FirstDns())
    .connectionPool(ConnectionPool(8, 2, TimeUnit.MINUTES))
    .dispatcher(Dispatcher().apply {
        maxRequests = 32
        maxRequestsPerHost = 12
    })
    .connectTimeout(30, TimeUnit.SECONDS)
    .readTimeout(45, TimeUnit.SECONDS)
    .writeTimeout(45, TimeUnit.SECONDS)
    .retryOnConnectionFailure(true)
    .followRedirects(true)
    .followSslRedirects(true)
    .build()

internal class DownloadHttpException(val statusCode: Int) : IOException("Download failed: HTTP $statusCode")

private data class SegmentMeta(
    val totalBytes: Long,
    val validator: String?,
    val starts: LongArray,
    val ends: LongArray,
    val positions: AtomicLongArray,
) {
    fun totalDownloaded(): Long {
        var sum = 0L
        for (i in starts.indices) {
            sum += (positions.get(i) - starts[i]).coerceAtLeast(0L)
        }
        return sum
    }

    fun isComplete(): Boolean =
        starts.indices.all { i -> positions.get(i) > ends[i] }

    fun serialize(): String = buildString {
        append("v1\n")
        append(totalBytes).append('\n')
        append(validator.orEmpty()).append('\n')
        for (i in starts.indices) {
            append(starts[i]).append(',').append(ends[i]).append(',').append(positions.get(i)).append('\n')
        }
    }

    companion object {
        fun create(totalBytes: Long, validator: String?): SegmentMeta {
            val starts = LongArray(PARALLEL_SEGMENTS)
            val ends = LongArray(PARALLEL_SEGMENTS)
            val positions = AtomicLongArray(PARALLEL_SEGMENTS)
            val chunk = totalBytes / PARALLEL_SEGMENTS
            for (i in 0 until PARALLEL_SEGMENTS) {
                val s = i * chunk
                val e = if (i == PARALLEL_SEGMENTS - 1) totalBytes - 1L else ((i + 1) * chunk - 1L)
                starts[i] = s
                ends[i] = e
                positions.set(i, s)
            }
            return SegmentMeta(totalBytes, validator, starts, ends, positions)
        }

        fun load(segFile: File, expectedValidator: String?): SegmentMeta? {
            if (!segFile.isFile) return null
            return runCatching {
                val lines = segFile.readLines().filter { it.isNotEmpty() }
                if (lines.size < 3 + PARALLEL_SEGMENTS || lines[0] != "v1") return null
                val totalBytes = lines[1].toLongOrNull()?.takeIf { it >= PARALLEL_MIN_BYTES } ?: return null
                val storedValidator = lines[2].takeIf { it.isNotBlank() }
                if (!expectedValidator.isNullOrBlank() && storedValidator != null && expectedValidator != storedValidator) {
                    return null
                }
                val starts = LongArray(PARALLEL_SEGMENTS)
                val ends = LongArray(PARALLEL_SEGMENTS)
                val positions = AtomicLongArray(PARALLEL_SEGMENTS)
                for (i in 0 until PARALLEL_SEGMENTS) {
                    val parts = lines[3 + i].split(',')
                    if (parts.size != 3) return null
                    val s = parts[0].toLong()
                    val e = parts[1].toLong()
                    val p = parts[2].toLong()
                    if (s < 0 || e < s || e >= totalBytes || p < s || p > e + 1L) return null
                    starts[i] = s
                    ends[i] = e
                    positions.set(i, p)
                }
                SegmentMeta(totalBytes, storedValidator ?: expectedValidator, starts, ends, positions)
            }.getOrNull()
        }
    }
}

private fun saveSegmentMeta(segFile: File, meta: SegmentMeta, lock: Any) {
    synchronized(lock) {
        runCatching { segFile.writeText(meta.serialize()) }
    }
}

private fun buildSegmentRequest(
    item: DownloadItem,
    rangeHeader: String?,
    validatorHeader: String?,
): Request = Request.Builder().url(item.sourceUrl).apply {
    item.sourceHeaders.forEach { (key, value) ->
        if (!key.equals("Range", true) && !key.equals("If-Range", true) &&
            !key.equals("Accept-Encoding", true)) header(key, value)
    }
    header("Accept-Encoding", "identity")
    if (rangeHeader != null) {
        header("Range", rangeHeader)
        validatorHeader?.let { header("If-Range", it) }
    }
}.build()

internal suspend fun transferAndroidDownload(
    item: DownloadItem,
    directory: File,
    validator: String?,
    client: OkHttpClient = downloadHttpClient,
    onHeaders: (totalBytes: Long?, validator: String?) -> Unit,
    onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
): File = coroutineScope {
    val activeCall = AtomicReference<Call?>()
    val segCalls = Array(PARALLEL_SEGMENTS) { AtomicReference<Call?>(null) }
    val transfer = async(Dispatchers.IO) {
        try {
            require(File(item.fileName).name == item.fileName && item.fileName.isNotBlank())
            check(directory.isDirectory || directory.mkdirs()) { "Cannot create downloads directory" }
            val partial = File(directory, "${item.fileName}.part")
            val segFile = File(directory, "${item.fileName}.seg")

            val resumedMeta = if (partial.isFile) SegmentMeta.load(segFile, validator) else null
            if (resumedMeta != null) {
                onHeaders(resumedMeta.totalBytes, resumedMeta.validator)
                onProgress(resumedMeta.totalDownloaded(), resumedMeta.totalBytes)
                val segLock = Any()
                RandomAccessFile(partial, "rw").use { raf ->
                    raf.channel.use { channel ->
                        coroutineScope {
                            (0 until PARALLEL_SEGMENTS).map { segIdx ->
                                async(Dispatchers.IO) {
                                    transferSingleRangeSegment(
                                        segIdx = segIdx,
                                        item = item,
                                        meta = resumedMeta,
                                        segFile = segFile,
                                        segLock = segLock,
                                        channel = channel,
                                        client = client,
                                        callRef = segCalls[segIdx],
                                        onProgress = onProgress,
                                    )
                                }
                            }.awaitAll()
                        }
                        channel.force(true)
                    }
                }
                ensureActive()
                if (!resumedMeta.isComplete()) {
                    throw IOException("Download ended before all segments finished")
                }
                segFile.delete()
                return@async partial
            }

            if (segFile.exists()) {
                segFile.delete()
            }

            var offset = partial.takeIf(File::isFile)?.length() ?: 0L
            var restarted = false

            while (true) {
                ensureActive()
                val request = buildSegmentRequest(
                    item = item,
                    rangeHeader = if (offset > 0L) "bytes=$offset-" else null,
                    validatorHeader = if (offset > 0L) validator else null,
                )
                val call = client.newCall(request)
                activeCall.set(call)
                ensureActive()
                call.execute().use { response ->
                    if (response.code == 416 && offset > 0L && !restarted) {
                        offset = 0L
                        restarted = true
                        return@use
                    }
                    if (!response.isSuccessful) throw DownloadHttpException(response.code)
                    val range = response.header("Content-Range")?.let(::parseDownloadContentRange)
                    val resumed = response.code == 206
                    if (resumed && (range == null || range.first != offset)) {
                        throw IOException("Server returned an invalid download range")
                    }
                    val startingBytes = if (resumed) offset else 0L
                    val body = response.body ?: throw IOException("Download response is empty")
                    val contentLength = body.contentLength().takeIf { it >= 0L }
                    val totalBytes = range?.second ?: contentLength?.let { startingBytes + it }
                    val responseValidator = response.header("ETag")?.takeUnless { it.startsWith("W/") }
                        ?: response.header("Last-Modified")
                    val acceptsRanges = response.header("Accept-Ranges")
                        ?.contains("bytes", ignoreCase = true) == true

                    onHeaders(totalBytes, responseValidator)

                    if (!resumed &&
                        offset == 0L &&
                        acceptsRanges &&
                        totalBytes != null &&
                        totalBytes >= PARALLEL_MIN_BYTES &&
                        contentLength == totalBytes
                    ) {
                        val meta = SegmentMeta.create(totalBytes, responseValidator)
                        val segLock = Any()
                        saveSegmentMeta(segFile, meta, segLock)
                        onProgress(0L, totalBytes)

                        val fallbackToSingleStream = AtomicBoolean(false)
                        val handshakeResults = Array(PARALLEL_SEGMENTS - 1) { CompletableDeferred<Boolean>() }

                        RandomAccessFile(partial, "rw").use { raf ->
                            raf.setLength(0L)
                            raf.channel.use { channel ->
                                coroutineScope {
                                    val siblingJobs = (1 until PARALLEL_SEGMENTS).map { segIdx ->
                                        async(Dispatchers.IO) {
                                            try {
                                                transferSingleRangeSegment(
                                                    segIdx = segIdx,
                                                    item = item,
                                                    meta = meta,
                                                    segFile = segFile,
                                                    segLock = segLock,
                                                    channel = channel,
                                                    client = client,
                                                    callRef = segCalls[segIdx],
                                                    handshake = handshakeResults[segIdx - 1],
                                                    abortFlag = fallbackToSingleStream,
                                                    onProgress = onProgress,
                                                )
                                                true
                                            } catch (e: ParallelRangeRejectedException) {
                                                fallbackToSingleStream.set(true)
                                                handshakeResults[segIdx - 1].complete(false)
                                                false
                                            }
                                        }
                                    }

                                    val seg0End = meta.ends[0]
                                    val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
                                    var pos0 = 0L
                                    var sinceCheckpoint = 0L
                                    body.byteStream().use { input ->
                                        var siblingsConfirmed = false
                                        while (true) {
                                            ensureActive()
                                            if (!siblingsConfirmed &&
                                                handshakeResults.all { it.isCompleted }
                                            ) {
                                                siblingsConfirmed = true
                                            }
                                            val limit = if (!fallbackToSingleStream.get() && pos0 <= seg0End) {
                                                ((seg0End - pos0 + 1L).coerceAtMost(buffer.size.toLong())).toInt()
                                            } else if (!fallbackToSingleStream.get() && !siblingsConfirmed) {
                                                // Wait for sibling 206 confirmation before stopping segment 0.
                                                val allOk = handshakeResults.all { it.await() }
                                                siblingsConfirmed = true
                                                if (allOk && pos0 > seg0End) break
                                                if (!allOk) {
                                                    fallbackToSingleStream.set(true)
                                                }
                                                buffer.size
                                            } else if (!fallbackToSingleStream.get()) {
                                                break
                                            } else {
                                                buffer.size
                                            }

                                            if (!fallbackToSingleStream.get() && pos0 > seg0End) {
                                                val allOk = handshakeResults.all { it.await() }
                                                if (allOk) break
                                                fallbackToSingleStream.set(true)
                                            }

                                            val read = input.read(buffer, 0, limit)
                                            if (read == -1) break
                                            writeFully(channel, ByteBuffer.wrap(buffer, 0, read), pos0)
                                            pos0 += read
                                            sinceCheckpoint += read
                                            if (!fallbackToSingleStream.get()) {
                                                meta.positions.set(0, pos0.coerceAtMost(seg0End + 1L))
                                                onProgress(meta.totalDownloaded(), totalBytes)
                                                if (sinceCheckpoint >= SEG_CHECKPOINT_INTERVAL_BYTES) {
                                                    sinceCheckpoint = 0L
                                                    saveSegmentMeta(segFile, meta, segLock)
                                                }
                                            } else {
                                                onProgress(pos0, totalBytes)
                                            }
                                        }
                                    }

                                    if (fallbackToSingleStream.get()) {
                                        for (i in 1 until PARALLEL_SEGMENTS) {
                                            segCalls[i].get()?.cancel()
                                        }
                                        siblingJobs.forEach { runCatching { it.await() } }
                                        segFile.delete()
                                        channel.truncate(pos0)
                                        channel.force(true)
                                        if (pos0 != totalBytes) {
                                            throw IOException("Download ended before all bytes were received")
                                        }
                                        return@coroutineScope
                                    }

                                    saveSegmentMeta(segFile, meta, segLock)
                                    siblingJobs.awaitAll()
                                    channel.force(true)
                                    ensureActive()
                                    if (!meta.isComplete()) {
                                        throw IOException("Download ended before all segments finished")
                                    }
                                    segFile.delete()
                                }
                            }
                        }
                        return@async partial
                    }

                    var downloaded = startingBytes
                    onProgress(downloaded, totalBytes)
                    body.byteStream().use { input ->
                        FileOutputStream(partial, resumed && offset > 0L).use { output ->
                            val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
                            while (true) {
                                ensureActive()
                                val size = input.read(buffer)
                                if (size == -1) break
                                output.write(buffer, 0, size)
                                downloaded += size
                                onProgress(downloaded, totalBytes)
                            }
                            output.fd.sync()
                        }
                    }
                    ensureActive()
                    if (totalBytes != null && downloaded != totalBytes) {
                        throw IOException("Download ended before all bytes were received")
                    }
                    return@async partial
                }
            }
            @Suppress("UNREACHABLE_CODE")
            partial
        } catch (error: Exception) {
            // Closing a cancelled HTTP call throws IOException from its blocking read.
            ensureActive()
            throw error
        }
    }
    try {
        transfer.await()
    } finally {
        activeCall.get()?.cancel()
        segCalls.forEach { it.get()?.cancel() }
    }
}

private class ParallelRangeRejectedException : IOException("Parallel range request rejected")

private fun writeFully(channel: FileChannel, buffer: ByteBuffer, startPosition: Long) {
    var pos = startPosition
    while (buffer.hasRemaining()) {
        val written = channel.write(buffer, pos)
        if (written <= 0) throw IOException("Failed to write download segment bytes")
        pos += written
    }
}

private suspend fun transferSingleRangeSegment(
    segIdx: Int,
    item: DownloadItem,
    meta: SegmentMeta,
    segFile: File,
    segLock: Any,
    channel: FileChannel,
    client: OkHttpClient,
    callRef: AtomicReference<Call?>,
    handshake: CompletableDeferred<Boolean>? = null,
    abortFlag: AtomicBoolean? = null,
    onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
) {
    var currentPos = meta.positions.get(segIdx)
    val segEnd = meta.ends[segIdx]
    if (currentPos > segEnd) {
        handshake?.complete(true)
        return
    }
    val request = buildSegmentRequest(
        item = item,
        rangeHeader = "bytes=$currentPos-$segEnd",
        validatorHeader = meta.validator,
    )
    val call = client.newCall(request)
    callRef.set(call)
    try {
        call.execute().use { response ->
            if (response.code != 206) {
                throw ParallelRangeRejectedException()
            }
            val range = response.header("Content-Range")?.let(::parseDownloadContentRange)
            if (range == null || range.first != currentPos) {
                throw ParallelRangeRejectedException()
            }
            handshake?.complete(true)
            val body = response.body ?: throw IOException("Segment response is empty")
            val buffer = ByteArray(DOWNLOAD_BUFFER_BYTES)
            var sinceCheckpoint = 0L
            body.byteStream().use { input ->
                while (currentPos <= segEnd) {
                    if (abortFlag?.get() == true) return
                    val remaining = (segEnd - currentPos + 1L).coerceAtMost(buffer.size.toLong()).toInt()
                    val read = input.read(buffer, 0, remaining)
                    if (read == -1) break
                    if (abortFlag?.get() == true) return
                    writeFully(channel, ByteBuffer.wrap(buffer, 0, read), currentPos)
                    currentPos += read
                    sinceCheckpoint += read
                    meta.positions.set(segIdx, currentPos)
                    onProgress(meta.totalDownloaded(), meta.totalBytes)
                    if (sinceCheckpoint >= SEG_CHECKPOINT_INTERVAL_BYTES) {
                        sinceCheckpoint = 0L
                        saveSegmentMeta(segFile, meta, segLock)
                    }
                }
            }
            saveSegmentMeta(segFile, meta, segLock)
            if (abortFlag?.get() != true && currentPos <= segEnd) {
                throw IOException("Segment $segIdx ended early at $currentPos/$segEnd")
            }
        }
    } catch (e: Exception) {
        handshake?.complete(false)
        throw e
    }
}

internal fun parseDownloadContentRange(value: String): Pair<Long, Long?>? {
    val match = Regex("bytes (\\d+)-(\\d+)/(\\d+|\\*)").matchEntire(value.trim()) ?: return null
    val start = match.groupValues[1].toLongOrNull() ?: return null
    val end = match.groupValues[2].toLongOrNull() ?: return null
    val total = match.groupValues[3].toLongOrNull()
    if (end < start || (total != null && end >= total)) return null
    return start to total
}
