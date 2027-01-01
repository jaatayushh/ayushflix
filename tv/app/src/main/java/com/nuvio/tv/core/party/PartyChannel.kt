package com.nuvio.tv.core.party

import com.nuvio.tv.core.firebase.TvFirebaseBackend
import io.github.jan.supabase.realtime.Realtime
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.broadcastFlow
import io.github.jan.supabase.realtime.channel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive

internal class PartyChannel(
    private val realtime: Realtime,
    private val partyId: String,
    private val memberId: String,
    private val useFirebaseBackend: Boolean = false
) {
    private var channel: RealtimeChannel? = null
    private var jobs: List<Job> = emptyList()
    private var pollJob: Job? = null

    @Volatile
    private var firebaseConnected: Boolean = false

    val isConnected: Boolean
        get() = if (useFirebaseBackend) {
            firebaseConnected
        } else {
            channel?.status?.value == RealtimeChannel.Status.SUBSCRIBED
        }

    suspend fun open(
        scope: CoroutineScope,
        onMessage: (String, JsonObject) -> Unit,
        onPresence: (joins: Map<String, JsonObject>, leaves: Map<String, JsonObject>) -> Unit,
        onConnected: (Boolean) -> Unit
    ) {
        if (useFirebaseBackend) {
            firebaseConnected = true
            onConnected(true)
            pollJob?.cancel()
            pollJob = scope.launch {
                var lastPlaybackStr = ""
                var lastHostOnly: Boolean? = null
                var lastMediaStr = ""
                var lastStreamStr = ""
                var lastMembers: Set<String> = emptySet()
                var lastPresence: Map<String, JsonObject> = emptyMap()

                while (isActive) {
                    val room = TvFirebaseBackend.getWatchPartyRaw(partyId)
                    if (room == null || room["ended"]?.jsonPrimitive?.contentOrNull == "true") {
                        onMessage("ended", JsonObject(emptyMap()))
                        break
                    }
                    val party = room["party"] as? JsonObject
                    if (party != null) {
                        val playback = party["playback"] as? JsonObject
                        val playbackStr = playback?.toString().orEmpty()
                        if (playback != null && playbackStr != lastPlaybackStr) {
                            lastPlaybackStr = playbackStr
                            onMessage("state", playback)
                        }
                        val hostOnlyStr = party["host_only"]?.jsonPrimitive?.contentOrNull
                        val hostOnly = hostOnlyStr?.toBooleanStrictOrNull()
                        if (hostOnly != null && lastHostOnly != null && hostOnly != lastHostOnly) {
                            onMessage("control", buildJsonObject {
                                put("host_only", kotlinx.serialization.json.JsonPrimitive(hostOnly))
                            })
                        }
                        lastHostOnly = hostOnly

                        val media = party["media"] as? JsonObject
                        val mediaStr = media?.toString().orEmpty()
                        if (media != null && lastMediaStr.isNotEmpty() && mediaStr != lastMediaStr) {
                            onMessage("media", buildJsonObject {
                                put("media", media)
                                playback?.let { put("playback", it) }
                            })
                        }
                        if (mediaStr.isNotEmpty()) lastMediaStr = mediaStr

                        val streamEl = party["stream"]
                        val streamStr = streamEl?.takeIf { it !is JsonNull }?.toString().orEmpty()
                        if (streamStr != lastStreamStr) {
                            lastStreamStr = streamStr
                            onMessage("stream", buildJsonObject {
                                put("stream", streamEl ?: JsonNull)
                                put("member_id", party["stream_member_id"] ?: kotlinx.serialization.json.JsonPrimitive(memberId))
                            })
                        }
                    }

                    val membersMap = room["members"] as? JsonObject ?: JsonObject(emptyMap())
                    val currentIds = membersMap.keys
                    if (lastMembers.isNotEmpty()) {
                        (currentIds - lastMembers).forEach { joinedId ->
                            val m = membersMap[joinedId] as? JsonObject ?: return@forEach
                            onMessage("member_joined", buildJsonObject { put("member", m) })
                        }
                        (lastMembers - currentIds).forEach { leftId ->
                            onMessage("member_left", buildJsonObject {
                                put("member_id", kotlinx.serialization.json.JsonPrimitive(leftId))
                            })
                        }
                    }
                    lastMembers = currentIds

                    val nextPresence = buildMap<String, JsonObject> {
                        membersMap.forEach { (mid, rawMember) ->
                            val pres = (rawMember as? JsonObject)?.get("presence") as? JsonObject
                            if (pres != null) put(mid, pres)
                        }
                    }
                    if (nextPresence != lastPresence) {
                        val joinedPresence = nextPresence.filterKeys { key ->
                            lastPresence[key] != nextPresence[key]
                        }
                        val leftPresence = lastPresence.filterKeys { key -> key !in nextPresence }
                        if (joinedPresence.isNotEmpty() || leftPresence.isNotEmpty()) {
                            onPresence(joinedPresence, leftPresence)
                        }
                        lastPresence = nextPresence
                    }

                    delay(1500)
                }
            }
            return
        }

        val created = realtime.channel("watch-party:$partyId") {
            isPrivate = false
            broadcast {
                receiveOwnBroadcasts = false
                acknowledgeBroadcasts = false
            }
            presence {
                key = memberId
            }
        }
        channel = created
        jobs = EVENTS.map { event ->
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                created.broadcastFlow<JsonObject>(event).collect { payload -> onMessage(event, payload) }
            }
        } + scope.launch(start = CoroutineStart.UNDISPATCHED) {
            created.presenceChangeFlow().collect { action ->
                val joins = action.joins.mapValues { (_, p) -> p.state }
                val leaves = action.leaves.mapValues { (_, p) -> p.state }
                onPresence(joins, leaves)
            }
        } + scope.launch(start = CoroutineStart.UNDISPATCHED) {
            created.status.collect { status -> onConnected(status == RealtimeChannel.Status.SUBSCRIBED) }
        }
        yield()
        created.subscribe(blockUntilSubscribed = false)
    }

    suspend fun send(event: String, payload: JsonObject) {
        if (useFirebaseBackend) {
            TvFirebaseBackend.writeWatchPartyChannelEvent(partyId, memberId, event, payload)
            return
        }
        val current = channel ?: return
        if (current.status.value != RealtimeChannel.Status.SUBSCRIBED) return
        current.broadcast(event, payload)
    }

    suspend fun track(payload: JsonObject) {
        if (useFirebaseBackend) {
            TvFirebaseBackend.updateWatchPartyPresence(partyId, memberId, payload)
            return
        }
        val current = channel ?: return
        if (current.status.value != RealtimeChannel.Status.SUBSCRIBED) return
        current.track(payload)
    }

    suspend fun close() {
        pollJob?.cancel()
        pollJob = null
        firebaseConnected = false
        jobs.forEach { it.cancel() }
        jobs = emptyList()
        val current = channel ?: return
        channel = null
        runCatching { realtime.removeChannel(current) }
    }

    private companion object {
        val EVENTS = listOf("state", "state_request", "status", "control", "member_joined", "member_left", "ended", "media", "stream")
    }
}
