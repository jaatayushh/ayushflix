package com.nuvio.app.features.party

import com.nuvio.app.core.firebase.FirebaseRtdbBackend
import com.nuvio.app.core.network.ServerConfigurationRepository
import com.nuvio.app.core.network.SupabaseProvider
import io.github.jan.supabase.realtime.RealtimeChannel
import io.github.jan.supabase.realtime.broadcastFlow
import io.github.jan.supabase.realtime.channel
import io.github.jan.supabase.realtime.realtime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

internal class PartyChannel(
    private val partyId: String,
    private val memberId: String,
    private val events: List<String> = PARTY_EVENTS,
) {
    private var channel: RealtimeChannel? = null
    private var jobs: List<Job> = emptyList()
    private var firebasePollJob: Job? = null
    private var firebaseConnected = false
    private val useFirebaseRtdb: Boolean
        get() = !ServerConfigurationRepository.active.value.isCustom

    val isConnected: Boolean
        get() = if (useFirebaseRtdb) firebaseConnected else channel?.status?.value == RealtimeChannel.Status.SUBSCRIBED

    suspend fun open(
        scope: CoroutineScope,
        onMessage: (String, JsonObject) -> Unit,
        onConnected: (Boolean) -> Unit,
        onPresence: ((joins: Map<String, JsonObject>, leaves: Map<String, JsonObject>) -> Unit)? = null,
    ) {
        if (useFirebaseRtdb) {
            firebasePollJob?.cancel()
            firebasePollJob = scope.launch {
                var initialized = false
                var knownMembers = emptyMap<String, JsonObject>()
                var knownPresences = emptyMap<String, JsonObject>()
                var knownPlaybackSeq = Long.MIN_VALUE
                var knownHostOnly: Boolean? = null
                var knownMediaKey: String? = null
                var knownStreamKey: String? = null
                var knownMaxMessageId = 0L

                while (isActive) {
                    val room = FirebaseRtdbBackend.getWatchPartyRaw(partyId)
                    if (room == null) {
                        if (!initialized) {
                            delay(POLL_INTERVAL_MS)
                            continue
                        }
                        if (firebaseConnected) {
                            firebaseConnected = false
                            onConnected(false)
                        }
                        delay(POLL_INTERVAL_MS)
                        continue
                    }

                    if (!firebaseConnected) {
                        firebaseConnected = true
                        onConnected(true)
                    }

                    if (room["ended"]?.jsonPrimitive?.booleanOrNull == true) {
                        onMessage("ended", buildJsonObject { })
                        break
                    }

                    val partyObj = room["party"] as? JsonObject
                    val membersObj = (room["members"] as? JsonObject).orEmpty()
                    val currentMembers = membersObj.mapValuesNotNull { (_, v) -> v as? JsonObject }
                    val hostMemberId = partyObj?.get("host_member_id")?.jsonPrimitive?.contentOrNull

                    val currentPresences = buildMap {
                        currentMembers.forEach { (id, member) ->
                            val pres = member["presence"] as? JsonObject
                            if (pres != null) put(id, pres)
                        }
                    }

                    if (!initialized) {
                        knownMembers = currentMembers
                        knownPresences = currentPresences
                        knownHostOnly = partyObj?.get("host_only")?.jsonPrimitive?.booleanOrNull
                        knownMediaKey = (partyObj?.get("media") as? JsonObject)?.toString()
                        knownStreamKey = (partyObj?.get("stream") as? JsonObject)?.toString()
                        knownPlaybackSeq = (partyObj?.get("playback") as? JsonObject)?.get("seq")?.jsonPrimitive?.longOrNull ?: Long.MIN_VALUE
                        knownMaxMessageId = (room["messages"] as? JsonObject).orEmpty().values
                            .mapNotNull { (it as? JsonObject)?.get("id")?.jsonPrimitive?.longOrNull }
                            .maxOrNull() ?: 0L
                        initialized = true

                        if (onPresence != null && currentPresences.isNotEmpty()) {
                            onPresence(currentPresences, emptyMap())
                        }
                        partyObj?.get("stream")?.let { streamEl ->
                            if (streamEl is JsonObject) {
                                onMessage("stream", buildJsonObject {
                                    put("member_id", partyObj["stream_member_id"] ?: JsonPrimitive(hostMemberId.orEmpty()))
                                    put("stream", streamEl)
                                })
                            }
                        }
                    } else {
                        // Members joined/left
                        val joinedIds = currentMembers.keys - knownMembers.keys
                        val leftIds = knownMembers.keys - currentMembers.keys
                        joinedIds.forEach { id ->
                            if (id != memberId) {
                                onMessage("member_joined", buildJsonObject { put("member_id", id) })
                            }
                        }
                        leftIds.forEach { id ->
                            onMessage("member_left", buildJsonObject {
                                put("member_id", id)
                                hostMemberId?.let { put("host_member_id", it) }
                            })
                        }

                        // Presence diffs
                        val pJoins = currentPresences.filter { (id, p) -> knownPresences[id] != p }
                        val pLeaves = knownPresences.filterKeys { it !in currentPresences }
                        if ((pJoins.isNotEmpty() || pLeaves.isNotEmpty()) && onPresence != null) {
                            onPresence(pJoins, pLeaves)
                        }
                        pJoins.forEach { (id, pres) ->
                            if (id != memberId && "status" in events) {
                                onMessage("status", pres)
                            }
                        }

                        // Host-only toggle
                        val hostOnly = partyObj?.get("host_only")?.jsonPrimitive?.booleanOrNull
                        if (hostOnly != null && hostOnly != knownHostOnly) {
                            knownHostOnly = hostOnly
                            if ("control" in events) {
                                onMessage("control", buildJsonObject { put("host_only", hostOnly) })
                            }
                        }

                        // Media changes
                        val mediaObj = partyObj?.get("media") as? JsonObject
                        val mediaStr = mediaObj?.toString()
                        if (mediaStr != null && mediaStr != knownMediaKey) {
                            knownMediaKey = mediaStr
                            if ("media" in events) {
                                onMessage("media", buildJsonObject {
                                    put("media", mediaObj)
                                    partyObj["playback"]?.let { put("playback", it) }
                                })
                            }
                        }

                        // Stream sharing changes
                        val streamObj = partyObj?.get("stream") as? JsonObject
                        val streamStr = streamObj?.toString()
                        if (streamStr != knownStreamKey) {
                            knownStreamKey = streamStr
                            if ("stream" in events && streamObj != null) {
                                onMessage("stream", buildJsonObject {
                                    put("member_id", partyObj["stream_member_id"] ?: JsonPrimitive(hostMemberId.orEmpty()))
                                    put("stream", streamObj)
                                })
                            }
                        }

                        // Playback state updates
                        val playbackObj = partyObj?.get("playback") as? JsonObject
                        val seq = playbackObj?.get("seq")?.jsonPrimitive?.longOrNull ?: Long.MIN_VALUE
                        val senderId = playbackObj?.get("member_id")?.jsonPrimitive?.contentOrNull
                        if (playbackObj != null && seq > knownPlaybackSeq) {
                            knownPlaybackSeq = seq
                            if (senderId != memberId && "state" in events) {
                                onMessage("state", playbackObj)
                            }
                        }

                        // Chat messages
                        val messagesObj = (room["messages"] as? JsonObject).orEmpty()
                        val newMsgs = messagesObj.values
                            .mapNotNull { it as? JsonObject }
                            .filter { (it["id"]?.jsonPrimitive?.longOrNull ?: 0L) > knownMaxMessageId }
                            .sortedBy { it["id"]?.jsonPrimitive?.longOrNull ?: 0L }
                        newMsgs.forEach { msg ->
                            val msgId = msg["id"]?.jsonPrimitive?.longOrNull ?: 0L
                            if (msgId > knownMaxMessageId) knownMaxMessageId = msgId
                            if ("chat" in events && msg["member_id"]?.jsonPrimitive?.contentOrNull != memberId) {
                                onMessage("chat", msg)
                            }
                        }

                        knownMembers = currentMembers
                        knownPresences = currentPresences
                    }

                    delay(POLL_INTERVAL_MS)
                }
            }
            return
        }

        val created = SupabaseProvider.client.channel("watch-party:$partyId") {
            isPrivate = true
            broadcast {
                receiveOwnBroadcasts = false
                acknowledgeBroadcasts = false
            }
            presence {
                key = memberId
            }
        }
        channel = created
        jobs = events.map { event ->
            scope.launch(start = CoroutineStart.UNDISPATCHED) {
                created.broadcastFlow<JsonObject>(event).collect { payload -> onMessage(event, payload) }
            }
        } + listOfNotNull(
            onPresence?.let { handler ->
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    created.presenceChangeFlow().collect { action ->
                        handler(
                            action.joins.mapValues { (_, p) -> p.state },
                            action.leaves.mapValues { (_, p) -> p.state },
                        )
                    }
                }
            },
        ) + scope.launch(start = CoroutineStart.UNDISPATCHED) {
            created.status.collect { status -> onConnected(status == RealtimeChannel.Status.SUBSCRIBED) }
        }
        yield()
        created.subscribe(blockUntilSubscribed = false)
    }

    suspend fun send(event: String, payload: JsonObject) {
        if (useFirebaseRtdb) {
            FirebaseRtdbBackend.writeWatchPartyChannelEvent(partyId, memberId, event, payload)
            return
        }
        val current = channel ?: return
        if (current.status.value != RealtimeChannel.Status.SUBSCRIBED) return
        current.broadcast(event, payload)
    }

    suspend fun track(payload: JsonObject) {
        if (useFirebaseRtdb) {
            FirebaseRtdbBackend.updateWatchPartyPresence(partyId, memberId, payload)
            return
        }
        val current = channel ?: return
        if (current.status.value != RealtimeChannel.Status.SUBSCRIBED) return
        current.track(payload)
    }

    suspend fun close() {
        firebasePollJob?.cancel()
        firebasePollJob = null
        firebaseConnected = false
        jobs.forEach { it.cancel() }
        jobs = emptyList()
        val current = channel ?: return
        channel = null
        runCatching { SupabaseProvider.client.realtime.removeChannel(current) }
    }

    private inline fun <K, V, R> Map<K, V>.mapValuesNotNull(transform: (Map.Entry<K, V>) -> R?): Map<K, R> =
        buildMap {
            for (entry in this@mapValuesNotNull) {
                transform(entry)?.let { put(entry.key, it) }
            }
        }

    companion object {
        private const val POLL_INTERVAL_MS = 1500L
        val PARTY_EVENTS = listOf("state", "state_request", "status", "control", "member_joined", "member_left", "ended", "media", "stream", "chat")
        val COMPANION_EVENTS = listOf("chat", "media", "member_left", "ended")
    }
}
