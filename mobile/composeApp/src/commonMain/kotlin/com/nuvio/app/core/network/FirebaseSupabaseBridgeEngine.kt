package com.nuvio.app.core.network

import com.nuvio.app.core.firebase.FirebaseRtdbBackend
import io.ktor.client.engine.HttpClientEngineBase
import io.ktor.client.engine.HttpClientEngineCapability
import io.ktor.client.engine.HttpClientEngineConfig
import io.ktor.client.engine.callContext
import io.ktor.client.plugins.HttpTimeoutCapability
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpProtocolVersion
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.OutgoingContent
import io.ktor.util.date.GMTDate
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readRemaining
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.io.readByteArray

internal class FirebaseSupabaseBridgeEngine : HttpClientEngineBase("ayushflix-firebase-bridge") {
    override val config: HttpClientEngineConfig = HttpClientEngineConfig()
    override val dispatcher: CoroutineDispatcher = Dispatchers.Default

    override val supportedCapabilities: Set<HttpClientEngineCapability<*>> = setOf(
        HttpTimeoutCapability,
    )

    @io.ktor.utils.io.InternalAPI
    override suspend fun execute(data: HttpRequestData): HttpResponseData {
        val responseCallContext = callContext()
        val requestTime = GMTDate()
        val requestHeaders = buildMap {
            data.headers.forEach { name, values ->
                put(name, values.joinToString(","))
            }
            data.body.contentType?.let { ct ->
                if (keys.none { it.equals(HttpHeaders.ContentType, ignoreCase = true) }) {
                    put(HttpHeaders.ContentType, ct.toString())
                }
            }
        }
        val bodyText = extractBodyText(data.body)
        val result = FirebaseRtdbBackend.handleHttpRequest(
            method = data.method.value,
            fullUrl = data.url.toString(),
            headers = requestHeaders,
            bodyText = bodyText,
        )
        val responseHeaders = Headers.build {
            result.headers.forEach { (key, value) -> append(key, value) }
        }
        val statusCode = HttpStatusCode.fromValue(result.status)
        val responseBytes = result.body.encodeToByteArray()
        return HttpResponseData(
            statusCode = statusCode,
            requestTime = requestTime,
            headers = responseHeaders,
            version = HttpProtocolVersion.HTTP_1_1,
            body = ByteReadChannel(responseBytes),
            callContext = responseCallContext,
        )
    }

    private suspend fun extractBodyText(body: OutgoingContent): String =
        when (body) {
            is OutgoingContent.NoContent -> ""
            is OutgoingContent.ByteArrayContent -> body.bytes().decodeToString()
            is OutgoingContent.ReadChannelContent -> {
                val packet = body.readFrom().readRemaining()
                packet.readByteArray().decodeToString()
            }
            is OutgoingContent.WriteChannelContent -> coroutineScope {
                val channel = ByteChannel(autoFlush = true)
                launch {
                    body.writeTo(channel)
                    channel.close()
                }
                channel.readRemaining().readByteArray().decodeToString()
            }
            else -> ""
        }
}
