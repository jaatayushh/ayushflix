package com.nuvio.tv.core.firebase

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit

internal data class TvFirebaseHttpResult(
    val status: Int,
    val body: String,
    val headers: Map<String, String> = mapOf("Content-Type" to "application/json; charset=utf-8")
)

internal object TvFirebaseBackend {
    const val BASE_URL = "https://movieauth-46600-default-rtdb.firebaseio.com"
    const val NAMESPACE = "ayushflix_v3"
    const val FIREBASE_PROJECT_ID = "movieauth-46600"
    const val FIREBASE_WEB_API_KEY = "AIzaSyC3_PQOTM1nKWBSwGeUclofBKIVYfx2E6A"
    private const val FIRESTORE_KV_BASE = "https://firestore.googleapis.com/v1/projects/$FIREBASE_PROJECT_ID/databases/(default)/documents/ayushflix_kv"
    private const val FIRESTORE_DOCS_BASE = "https://firestore.googleapis.com/v1/projects/$FIREBASE_PROJECT_ID/databases/(default)/documents"
    private const val IDENTITY_TOOLKIT_BASE = "https://identitytoolkit.googleapis.com/v1"
    private const val SECURE_TOKEN_BASE = "https://securetoken.googleapis.com/v1"
    const val KOFI_URL = "https://ko-fi.com/jaatayushh"
    const val RELEASE_URL = "https://github.com/jaatayushh/ayushflix/releases/latest"
    const val DEVICE_LINK_URL = "https://ayushflix-admin-panel.vercel.app/link"

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = true
    }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
    private val authLock = Mutex()
    private val random = SecureRandom()

    // Dedicated client with NO interceptors so Firebase RTDB requests never loop back into interception.
    private val directClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var activeSessionUserId: String? = null

    @Volatile
    private var activeSessionEmail: String? = null

    fun setActiveSessionHint(userId: String?, email: String?) {
        activeSessionUserId = userId?.takeIf { it.isNotBlank() }
        activeSessionEmail = email?.takeIf { it.isNotBlank() }
    }

    fun currentSessionUserId(): String? = activeSessionUserId

    fun currentSessionEmail(): String? = activeSessionEmail

    fun currentServerNowMs(): Long = System.currentTimeMillis()

    fun interceptOkHttpRequest(request: Request): Response {
        val bodyText = request.body?.let { body ->
            runCatching {
                val buffer = Buffer()
                body.writeTo(buffer)
                buffer.readUtf8()
            }.getOrNull()
        }.orEmpty()

        val headerMap = buildMap<String, String> {
            for (i in 0 until request.headers.size) {
                put(request.headers.name(i), request.headers.value(i))
            }
        }

        val res = runBlocking(Dispatchers.IO) {
            handleHttpRequest(
                method = request.method,
                fullUrl = request.url.toString(),
                headers = headerMap,
                bodyText = bodyText
            )
        }

        val builder = Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(res.status)
            .message(if (res.status in 200..299) "OK" else "Error")
            .body(res.body.toResponseBody(jsonMediaType))
        res.headers.forEach { (k, v) -> builder.header(k, v) }
        return builder.build()
    }

    private val leafOnlyRoots = setOf(
        "tv_logins",
        "tv_login_user_codes",
        "sync_codes",
        "supporters",
        "watch_party_codes",
        "legacy_accounts",
        "legacy_sessions",
        "uid_map"
    )

    private fun cleanKvPath(path: String): String = path.trim('/')

    private fun kvDocId(path: String): String = cleanKvPath(path).replace('/', '~')

    private fun urlEncodePart(raw: String): String =
        java.net.URLEncoder.encode(raw, "UTF-8").replace("+", "%20")

    private fun makeKvFields(path: String, data: JsonElement): JsonObject {
        val clean = cleanKvPath(path)
        val parts = clean.split('/').filter { it.isNotEmpty() }
        val root = parts.firstOrNull().orEmpty()
        val scope = if (parts.size >= 2) "${parts[0]}/${parts[1]}" else clean
        return buildJsonObject {
            put("fields", buildJsonObject {
                put("path", buildJsonObject { put("stringValue", clean) })
                put("root", buildJsonObject { put("stringValue", root) })
                put("scope", buildJsonObject { put("stringValue", scope) })
                put("valueJson", buildJsonObject { put("stringValue", data.toString()) })
                put("updatedAt", buildJsonObject { put("integerValue", currentServerNowMs().toString()) })
            })
        }
    }

    private suspend fun firestoreGetDoc(path: String): JsonElement? = withContext(Dispatchers.IO) {
        val clean = cleanKvPath(path)
        if (clean.isEmpty()) return@withContext null
        val req = Request.Builder()
            .url("$FIRESTORE_KV_BASE/${urlEncodePart(kvDocId(clean))}?key=$FIREBASE_WEB_API_KEY")
            .header("Accept", "application/json")
            .get()
            .build()
        directClient.newCall(req).execute().use { resp ->
            if (resp.code == 404) return@withContext null
            val rawBody = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Firestore GET $clean failed (${resp.code})")
            }
            val doc = runCatching { json.parseToJsonElement(rawBody.trim()) as? JsonObject }.getOrNull() ?: return@withContext null
            val fields = doc["fields"] as? JsonObject ?: return@withContext null
            val valueRaw = (fields["valueJson"] as? JsonObject)?.get("stringValue")?.jsonPrimitive?.contentOrNull ?: return@withContext null
            runCatching { json.parseToJsonElement(valueRaw) }.getOrNull()
        }
    }

    private suspend fun firestoreWriteDoc(path: String, data: JsonElement): JsonElement = withContext(Dispatchers.IO) {
        val clean = cleanKvPath(path)
        val req = Request.Builder()
            .url("$FIRESTORE_KV_BASE/${urlEncodePart(kvDocId(clean))}?key=$FIREBASE_WEB_API_KEY")
            .header("Accept", "application/json")
            .patch(makeKvFields(clean, data).toString().toRequestBody(jsonMediaType))
            .build()
        directClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("Firestore PUT $clean failed (${resp.code})")
            }
            data
        }
    }

    private suspend fun firestoreDeleteDoc(path: String) = withContext(Dispatchers.IO) {
        val clean = cleanKvPath(path)
        if (clean.isEmpty()) return@withContext
        val req = Request.Builder()
            .url("$FIRESTORE_KV_BASE/${urlEncodePart(kvDocId(clean))}?key=$FIREBASE_WEB_API_KEY")
            .header("Accept", "application/json")
            .delete()
            .build()
        directClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful && resp.code != 404) {
                throw IllegalStateException("Firestore DELETE $clean failed (${resp.code})")
            }
        }
    }

    private suspend fun firestoreQueryField(fieldName: String, fieldValue: String): List<Pair<String, JsonElement>> =
        withContext(Dispatchers.IO) {
            val queryBody = buildJsonObject {
                put("structuredQuery", buildJsonObject {
                    put("from", buildJsonArray { add(buildJsonObject { put("collectionId", "ayushflix_kv") }) })
                    put("where", buildJsonObject {
                        put("fieldFilter", buildJsonObject {
                            put("field", buildJsonObject { put("fieldPath", fieldName) })
                            put("op", "EQUAL")
                            put("value", buildJsonObject { put("stringValue", fieldValue) })
                        })
                    })
                })
            }
            val req = Request.Builder()
                .url("$FIRESTORE_DOCS_BASE:runQuery?key=$FIREBASE_WEB_API_KEY")
                .header("Accept", "application/json")
                .post(queryBody.toString().toRequestBody(jsonMediaType))
                .build()
            directClient.newCall(req).execute().use { resp ->
                val rawBody = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IllegalStateException("Firestore query $fieldName=$fieldValue failed (${resp.code})")
                }
                val rows = runCatching { json.parseToJsonElement(rawBody.trim()) as? JsonArray }.getOrNull() ?: return@withContext emptyList()
                val out = ArrayList<Pair<String, JsonElement>>(rows.size)
                for (row in rows) {
                    val doc = (row as? JsonObject)?.get("document") as? JsonObject ?: continue
                    val fields = doc["fields"] as? JsonObject ?: continue
                    val p = (fields["path"] as? JsonObject)?.get("stringValue")?.jsonPrimitive?.contentOrNull ?: continue
                    val valueRaw = (fields["valueJson"] as? JsonObject)?.get("stringValue")?.jsonPrimitive?.contentOrNull ?: continue
                    val parsed = runCatching { json.parseToJsonElement(valueRaw) }.getOrNull() ?: continue
                    out.add(p to parsed)
                }
                out
            }
        }

    private fun mergeJsonIntoMap(target: MutableMap<String, JsonElement>, segs: List<String>, idx: Int, value: JsonElement) {
        val key = segs[idx]
        if (idx == segs.lastIndex) {
            if (key == "__meta" && value is JsonObject) {
                value.forEach { (k, v) -> target[k] = v }
            } else {
                val existing = target[key]
                if (existing is JsonObject && value is JsonObject) {
                    val merged = existing.toMutableMap()
                    value.forEach { (k, v) -> merged[k] = v }
                    target[key] = JsonObject(merged)
                } else {
                    target[key] = value
                }
            }
            return
        }
        val childMap = (target[key] as? JsonObject)?.toMutableMap() ?: LinkedHashMap()
        mergeJsonIntoMap(childMap, segs, idx + 1, value)
        target[key] = JsonObject(childMap)
    }

    private suspend fun rtdbGet(path: String): JsonElement? {
        val clean = cleanKvPath(path)
        if (clean.isEmpty()) return null
        val parts = clean.split('/').filter { it.isNotEmpty() }
        val isParentNode = (parts[0] == "watch_party" && parts.size == 2) || (parts[0] == "users" && parts.size == 2)
        if (!isParentNode) {
            val direct = firestoreGetDoc(clean)
            if (direct != null) return direct
            if (parts.size >= 2 && leafOnlyRoots.contains(parts[0])) return null
            if (parts[0] == "users" && parts.size >= 4 && parts[2] != "profiles") return null
            if (parts[0] == "users" && parts.size >= 5) return null
        }

        val field = if (parts.size == 1) "root" else "scope"
        val valStr = if (parts.size == 1) parts[0] else "${parts[0]}/${parts[1]}"
        val rows = firestoreQueryField(field, valStr)
            .filter { (p, _) -> p == clean || p.startsWith("$clean/") }
            .sortedBy { (p, _) -> p.count { ch -> ch == '/' } }
        if (rows.isEmpty()) return null
        if (rows.size == 1 && rows[0].first == clean) return rows[0].second

        val rootMap = LinkedHashMap<String, JsonElement>()
        for ((p, v) in rows) {
            val rel = if (p == clean) "" else p.removePrefix("$clean/")
            if (rel.isEmpty() || rel == "__meta") {
                if (v is JsonObject) v.forEach { (k, item) -> rootMap[k] = item }
                continue
            }
            val segs = rel.split('/').filter { it.isNotEmpty() }
            if (segs.isNotEmpty()) mergeJsonIntoMap(rootMap, segs, 0, v)
        }
        return JsonObject(rootMap)
    }

    private suspend fun rtdbPut(path: String, data: JsonElement): JsonElement? {
        val clean = cleanKvPath(path)
        val parts = clean.split('/').filter { it.isNotEmpty() }
        if (parts.getOrNull(0) == "watch_party" && parts.size == 2 && data is JsonObject) {
            val meta = LinkedHashMap<String, JsonElement>()
            for ((k, v) in data) {
                when {
                    k == "party" -> firestoreWriteDoc("$clean/party", v)
                    k == "members" && v is JsonObject -> v.forEach { (mid, m) -> firestoreWriteDoc("$clean/members/$mid", m) }
                    k == "messages" && v is JsonObject -> v.forEach { (msgid, m) -> firestoreWriteDoc("$clean/messages/$msgid", m) }
                    else -> meta[k] = v
                }
            }
            if (meta.isNotEmpty()) firestoreWriteDoc("$clean/__meta", JsonObject(meta))
            return data
        }
        return firestoreWriteDoc(clean, data)
    }

    private suspend fun rtdbPatch(path: String, data: JsonObject): JsonElement? {
        val clean = cleanKvPath(path)
        val parts = clean.split('/').filter { it.isNotEmpty() }
        if (parts.getOrNull(0) == "watch_party" && parts.size == 2) {
            val existingMeta = (firestoreGetDoc("$clean/__meta") as? JsonObject)?.toMutableMap() ?: LinkedHashMap()
            var wroteMeta = false
            for ((k, v) in data) {
                if (k == "party" && v is JsonObject) {
                    rtdbPatch("$clean/party", v)
                } else {
                    existingMeta[k] = v
                    wroteMeta = true
                }
            }
            if (wroteMeta) firestoreWriteDoc("$clean/__meta", JsonObject(existingMeta))
            return data
        }
        val existing = firestoreGetDoc(clean) as? JsonObject
        val merged = if (existing != null) {
            val map = existing.toMutableMap()
            data.forEach { (k, v) -> map[k] = v }
            JsonObject(map)
        } else {
            data
        }
        return firestoreWriteDoc(clean, merged)
    }

    private suspend fun rtdbDelete(path: String) {
        val clean = cleanKvPath(path)
        if (clean.isEmpty()) return
        val parts = clean.split('/').filter { it.isNotEmpty() }
        firestoreDeleteDoc(clean)
        val mightHaveChildren = parts.size == 1 ||
            (parts[0] == "users" && parts.size == 2) ||
            (parts[0] == "watch_party" && (parts.size == 2 || (parts.size == 4 && parts[2] == "members")))
        if (!mightHaveChildren) return
        val field = if (parts.size == 1) "root" else "scope"
        val valStr = if (parts.size == 1) parts[0] else "${parts[0]}/${parts[1]}"
        val rows = runCatching { firestoreQueryField(field, valStr) }.getOrNull().orEmpty()
        for ((p, _) in rows) {
            if (p == clean || p.startsWith("$clean/")) {
                runCatching { firestoreDeleteDoc(p) }
            }
        }
    }

    private suspend fun firebaseAuthCall(endpoint: String, body: JsonObject): Pair<Boolean, JsonObject> =
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url("$IDENTITY_TOOLKIT_BASE/$endpoint?key=$FIREBASE_WEB_API_KEY")
                .header("Accept", "application/json")
                .post(body.toString().toRequestBody(jsonMediaType))
                .build()
            directClient.newCall(req).execute().use { resp ->
                val rawBody = resp.body?.string().orEmpty()
                val parsed = runCatching { json.parseToJsonElement(rawBody.trim()) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
                resp.isSuccessful to parsed
            }
        }

    private suspend fun firebaseTokenRefresh(refreshToken: String): Pair<Boolean, JsonObject> =
        withContext(Dispatchers.IO) {
            val formBody = "grant_type=refresh_token&refresh_token=${urlEncodePart(refreshToken)}"
            val req = Request.Builder()
                .url("$SECURE_TOKEN_BASE/token?key=$FIREBASE_WEB_API_KEY")
                .header("Accept", "application/json")
                .post(formBody.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
                .build()
            directClient.newCall(req).execute().use { resp ->
                val rawBody = resp.body?.string().orEmpty()
                val parsed = runCatching { json.parseToJsonElement(rawBody.trim()) as? JsonObject }.getOrNull() ?: JsonObject(emptyMap())
                resp.isSuccessful to parsed
            }
        }

    private fun extractFirebaseErrorMessage(data: JsonObject): String =
        ((data["error"] as? JsonObject)?.get("message")?.jsonPrimitive?.contentOrNull).orEmpty()

    private fun mapFirebaseAuthError(fbMessage: String, fallbackMsg: String): Triple<Int, String, String> = when {
        fbMessage.contains("EMAIL_EXISTS") -> Triple(422, "user_already_exists", "User already registered with this email.")
        fbMessage.contains("WEAK_PASSWORD") -> Triple(400, "weak_password", "Password must be at least 6 characters.")
        fbMessage.contains("INVALID_EMAIL") -> Triple(400, "validation_failed", "Invalid email address.")
        fbMessage.contains("INVALID_LOGIN_CREDENTIALS") || fbMessage.contains("INVALID_PASSWORD") || fbMessage.contains("EMAIL_NOT_FOUND") ->
            Triple(400, "invalid_grant", "Invalid login credentials")
        fbMessage.contains("USER_DISABLED") -> Triple(403, "user_banned", "This account has been disabled.")
        fbMessage.contains("TOO_MANY_ATTEMPTS") -> Triple(429, "over_request_rate_limit", "Too many attempts. Please wait a moment.")
        else -> Triple(400, "invalid_grant", fallbackMsg.ifBlank { fbMessage.ifBlank { "Authentication failed." } })
    }

    private fun resolvedSupabaseUrl(): String =
        com.nuvio.tv.BuildConfig.SUPABASE_URL.trimEnd('/').ifBlank { "https://vxdhcweqpssaawohmsbd.supabase.co" }

    private fun resolvedSupabaseKey(): String =
        com.nuvio.tv.BuildConfig.SUPABASE_ANON_KEY.trim().ifBlank { "sb_publishable_ZCSRlBGG78IJFvfFCR4Lgg_c0q23hqE" }

    suspend fun isSupporterSuppressed(identifiers: Collection<String>): Boolean = withContext(Dispatchers.IO) {
        val candidates = identifiers
            .mapNotNull { it.trim().takeIf { value -> value.isNotEmpty() && !value.equals("guest", ignoreCase = true) } }
            .distinct()
        if (candidates.isEmpty()) return@withContext false
        val hashes = candidates.map { sha256Hex(it.lowercase(Locale.ROOT)) }
        val payload = buildJsonObject {
            put("p_hashes", JsonArray(hashes.map { JsonPrimitive(it) }))
        }.toString()
        runCatching {
            val req = Request.Builder()
                .url("${resolvedSupabaseUrl()}/rest/v1/rpc/check_supporter_hashes")
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .header("apikey", resolvedSupabaseKey())
                .post(payload.toRequestBody(jsonMediaType))
                .build()
            directClient.newCall(req).execute().use { res ->
                res.isSuccessful && res.body?.string()?.trim().equals("true", ignoreCase = true)
            }
        }.getOrDefault(false)
    }

    suspend fun getAdminAnnouncementsJson(): JsonObject? = withContext(Dispatchers.IO) {
        val fromSupabase = runCatching {
            val req = Request.Builder()
                .url("${resolvedSupabaseUrl()}/rest/v1/rpc/get_admin_announcements")
                .header("Accept", "application/json")
                .header("Content-Type", "application/json")
                .header("apikey", resolvedSupabaseKey())
                .post("{}".toRequestBody(jsonMediaType))
                .build()
            directClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) null
                else res.body?.string()?.trim()?.let { raw ->
                    json.parseToJsonElement(raw) as? JsonObject
                }
            }
        }.getOrNull()
        if (fromSupabase != null) return@withContext fromSupabase

        runCatching {
            val req = Request.Builder()
                .url("https://ayushflix-admin-panel.vercel.app/api/announcements")
                .header("Accept", "application/json")
                .get()
                .build()
            directClient.newCall(req).execute().use { res ->
                if (!res.isSuccessful) null
                else res.body?.string()?.trim()?.let { raw ->
                    json.parseToJsonElement(raw) as? JsonObject
                }
            }
        }.getOrNull()
    }

    suspend fun getWatchPartyRaw(partyId: String): JsonObject? =
        runCatching { rtdbGet("watch_party/${sanitizeSegment(partyId)}") as? JsonObject }.getOrNull()

    suspend fun updateWatchPartyPresence(partyId: String, memberId: String, payload: JsonObject) {
        runCatching {
            rtdbPut(
                "watch_party/${sanitizeSegment(partyId)}/members/${sanitizeSegment(memberId)}/presence",
                payload
            )
        }
    }

    suspend fun writeWatchPartyChannelEvent(
        partyId: String,
        memberId: String,
        event: String,
        payload: JsonObject
    ) {
        val pid = sanitizeSegment(partyId)
        val mid = sanitizeSegment(memberId)
        when (event) {
            "state" -> rtdbPatch(
                "watch_party/$pid/party",
                buildJsonObject {
                    put("playback", payload)
                    put("updated_at", currentServerNowMs())
                }
            )
            "status" -> rtdbPut("watch_party/$pid/members/$mid/presence", payload)
            "control" -> {
                val hostOnly = payload["host_only"]?.jsonPrimitive?.booleanOrNull ?: return
                rtdbPatch(
                    "watch_party/$pid/party",
                    buildJsonObject {
                        put("host_only", hostOnly)
                        put("updated_at", currentServerNowMs())
                    }
                )
            }
            "media" -> {
                val media = payload["media"] ?: return
                val patchObj = buildJsonObject {
                    put("media", media)
                    payload["playback"]?.takeIf { it !is JsonNull }?.let { put("playback", it) }
                    put("updated_at", currentServerNowMs())
                }
                rtdbPatch("watch_party/$pid/party", patchObj)
            }
            "stream" -> {
                val streamObj = payload["stream"] ?: JsonNull
                rtdbPatch(
                    "watch_party/$pid/party",
                    buildJsonObject {
                        put("stream", streamObj)
                        put("stream_member_id", payload["member_id"] ?: JsonPrimitive(memberId))
                        put("updated_at", currentServerNowMs())
                    }
                )
            }
        }
    }

    suspend fun handleHttpRequest(
        method: String,
        fullUrl: String,
        headers: Map<String, String>,
        bodyText: String
    ): TvFirebaseHttpResult = runCatching {
        val (path, queryParams) = parsePathAndQuery(fullUrl)
        val bodyObj = bodyText.trim()
            .takeIf { it.startsWith("{") }
            ?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            ?: JsonObject(emptyMap())

        val authSession = resolveCallerSession(headers)

        when {
            path.endsWith("/auth/v1/signup") -> handleSignup(bodyObj)
            path.endsWith("/auth/v1/token") -> handleToken(queryParams["grant_type"].orEmpty(), bodyObj, authSession)
            path.endsWith("/auth/v1/user") -> handleGetOrUpdateUser(method, headers, bodyObj, authSession)
            path.endsWith("/auth/v1/logout") -> TvFirebaseHttpResult(204, "")
            path.endsWith("/functions/v1/delete-account") -> handleDeleteAccount(authSession)
            path.endsWith("/functions/v1/tv-logins-exchange") -> handleTvLoginExchange(bodyObj)
            path.contains("/rest/v1/rpc/") -> {
                val fn = path.substringAfter("/rest/v1/rpc/").substringBefore('/').trim()
                handleRpc(fn, bodyObj, authSession)
            }
            path.endsWith("/rest/v1/addons") -> handleRestCollection("addons", method, queryParams, bodyText, authSession)
            path.endsWith("/rest/v1/plugins") -> handleRestCollection("plugins", method, queryParams, bodyText, authSession)
            path.endsWith("/rest/v1/linked_devices") -> handleRestLinkedDevices(authSession)
            else -> TvFirebaseHttpResult(200, "[]")
        }
    }.getOrElse { error ->
        TvFirebaseHttpResult(
            status = 500,
            body = jsonError(error.message ?: "Firebase backend error", code = "500")
        )
    }

    private suspend fun handleSignup(body: JsonObject): TvFirebaseHttpResult = authLock.withLock {
        val email = body["email"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val password = body["password"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (!email.contains("@") || !email.contains(".")) {
            return TvFirebaseHttpResult(400, authError("Invalid email address.", "validation_failed"))
        }
        if (password.length < 6) {
            return TvFirebaseHttpResult(400, authError("Password is too short (minimum 6 characters).", "weak_password"))
        }
        val emailKey = sha256Hex(email)
        val legacy = rtdbGet("legacy_accounts/$emailKey") as? JsonObject
        if (legacy != null) {
            return TvFirebaseHttpResult(422, authError("User already registered with this email.", "user_already_exists"))
        }
        val (ok, fbData) = firebaseAuthCall("accounts:signUp", buildJsonObject {
            put("email", email)
            put("password", password)
            put("returnSecureToken", true)
        })
        if (!ok) {
            val (status, code, msg) = mapFirebaseAuthError(extractFirebaseErrorMessage(fbData), "Registration failed.")
            return TvFirebaseHttpResult(status, authError(msg, code))
        }
        val userId = fbData["localId"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val idToken = fbData["idToken"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val refreshToken = fbData["refreshToken"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val expiresIn = fbData["expiresIn"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 3600L
        val nowMs = currentServerNowMs()

        rtdbPut("uid_map/${sanitizeSegment(userId)}", buildJsonObject {
            put("ownerId", userId)
            put("email", email)
            put("createdAt", nowMs)
        })
        rtdbPut("users/${sanitizeSegment(userId)}/profiles/items", buildJsonArray {
            add(defaultProfileJson(userId, currentIsoTimestamp()))
        })

        setActiveSessionHint(userId, email)
        TvFirebaseHttpResult(200, buildSessionResponse(userId, email, refreshToken, nowMs, idToken, expiresIn).toString())
    }

    private suspend fun handleToken(
        grantType: String,
        body: JsonObject,
        caller: CallerSession?
    ): TvFirebaseHttpResult = when (grantType) {
        "password" -> {
            val email = body["email"]?.jsonPrimitive?.contentOrNull?.trim()?.lowercase(Locale.ROOT).orEmpty()
            val password = body["password"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (email.isBlank() || password.isBlank()) {
                TvFirebaseHttpResult(400, authError("Email and password are required.", "invalid_grant"))
            } else {
                val emailKey = sha256Hex(email)
                var (ok, fbData) = firebaseAuthCall("accounts:signInWithPassword", buildJsonObject {
                    put("email", email)
                    put("password", password)
                    put("returnSecureToken", true)
                })
                if (!ok) {
                    val errCode = extractFirebaseErrorMessage(fbData)
                    if (errCode.contains("INVALID_LOGIN_CREDENTIALS") || errCode.contains("EMAIL_NOT_FOUND") || errCode.contains("INVALID_PASSWORD")) {
                        val legacy = rtdbGet("legacy_accounts/$emailKey") as? JsonObject
                        if (legacy != null) {
                            val salt = legacy["passwordSalt"]?.jsonPrimitive?.contentOrNull.orEmpty()
                            val expectedHash = legacy["passwordHash"]?.jsonPrimitive?.contentOrNull.orEmpty()
                            if (sha256Hex("$salt:$password") == expectedHash) {
                                val (mOk, mData) = firebaseAuthCall("accounts:signUp", buildJsonObject {
                                    put("email", email)
                                    put("password", password)
                                    put("returnSecureToken", true)
                                })
                                if (mOk) {
                                    val newUid = mData["localId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                                    val legacyUserId = legacy["userId"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { newUid }
                                    rtdbPut("uid_map/${sanitizeSegment(newUid)}", buildJsonObject {
                                        put("ownerId", legacyUserId)
                                        put("email", email)
                                        put("migratedAt", currentServerNowMs())
                                    })
                                    runCatching { rtdbDelete("legacy_accounts/$emailKey") }
                                    ok = true
                                    fbData = mData
                                }
                            }
                        }
                    }
                }
                if (!ok) {
                    val (status, code, msg) = mapFirebaseAuthError(extractFirebaseErrorMessage(fbData), "Invalid login credentials")
                    TvFirebaseHttpResult(status, authError(msg, code))
                } else {
                    val userId = fbData["localId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val idToken = fbData["idToken"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val refreshToken = fbData["refreshToken"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val expiresIn = fbData["expiresIn"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 3600L
                    val existingMap = runCatching { rtdbGet("uid_map/${sanitizeSegment(userId)}") as? JsonObject }.getOrNull()
                    if (existingMap == null) {
                        val legacy = runCatching { rtdbGet("legacy_accounts/$emailKey") as? JsonObject }.getOrNull()
                        val ownerId = legacy?.get("userId")?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { userId }
                        runCatching {
                            rtdbPut("uid_map/${sanitizeSegment(userId)}", buildJsonObject {
                                put("ownerId", ownerId)
                                put("email", email)
                                put("linkedAt", currentServerNowMs())
                            })
                        }
                    }
                    setActiveSessionHint(userId, email)
                    TvFirebaseHttpResult(200, buildSessionResponse(userId, email, refreshToken, currentServerNowMs(), idToken, expiresIn).toString())
                }
            }
        }
        "refresh_token" -> {
            val token = body["refresh_token"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            var handled: TvFirebaseHttpResult? = null
            if (token.isNotBlank()) {
                val (ok, fbRef) = firebaseTokenRefresh(token)
                val fbUid = fbRef["user_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (ok && fbUid.isNotBlank()) {
                    val idToken = fbRef["id_token"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val nextRefresh = fbRef["refresh_token"]?.jsonPrimitive?.contentOrNull.orEmpty().ifBlank { token }
                    val expiresIn = fbRef["expires_in"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 3600L
                    val mapped = runCatching { rtdbGet("uid_map/${sanitizeSegment(fbUid)}") as? JsonObject }.getOrNull()
                    val email = caller?.email?.takeIf { it.isNotBlank() }
                        ?: mapped?.get("email")?.jsonPrimitive?.contentOrNull.orEmpty()
                    setActiveSessionHint(fbUid, email)
                    handled = TvFirebaseHttpResult(200, buildSessionResponse(fbUid, email, nextRefresh, currentServerNowMs(), idToken, expiresIn).toString())
                }
            }
            if (handled != null) {
                handled
            } else {
                val session = if (token.isNotBlank()) rtdbGet("legacy_sessions/${sanitizeSegment(token)}") as? JsonObject else null
                val userId = session?.get("userId")?.jsonPrimitive?.contentOrNull ?: caller?.userId
                val email = session?.get("email")?.jsonPrimitive?.contentOrNull ?: caller?.email.orEmpty()
                if (userId.isNullOrBlank()) {
                    TvFirebaseHttpResult(401, authError("Invalid refresh token", "invalid_grant"))
                } else {
                    val nowMs = currentServerNowMs()
                    val nextToken = token.ifBlank { generateRandomHex(24) }
                    setActiveSessionHint(userId, email)
                    TvFirebaseHttpResult(200, buildSessionResponse(userId, email, nextToken, nowMs).toString())
                }
            }
        }
        else -> TvFirebaseHttpResult(400, authError("Unsupported grant_type: $grantType", "unsupported_grant_type"))
    }

    private suspend fun handleGetOrUpdateUser(
        method: String,
        headers: Map<String, String>,
        body: JsonObject,
        caller: CallerSession?
    ): TvFirebaseHttpResult {
        if (caller == null || caller.userId.isBlank()) {
            return TvFirebaseHttpResult(401, authError("Invalid JWT", "bad_jwt"))
        }
        if (method.equals("PUT", ignoreCase = true)) {
            val newPassword = body["password"]?.jsonPrimitive?.contentOrNull
            if (!newPassword.isNullOrBlank()) {
                val authHeader = headers.entries.firstOrNull { it.key.equals("authorization", ignoreCase = true) }?.value.orEmpty()
                val bearerToken = authHeader.removePrefix("Bearer ").removePrefix("bearer ").trim()
                val (ok, fbData) = firebaseAuthCall("accounts:update", buildJsonObject {
                    put("idToken", bearerToken)
                    put("password", newPassword)
                    put("returnSecureToken", true)
                })
                if (!ok) {
                    val (status, code, msg) = mapFirebaseAuthError(extractFirebaseErrorMessage(fbData), "Password update failed.")
                    return TvFirebaseHttpResult(status, authError(msg, code))
                }
            }
        }
        return TvFirebaseHttpResult(200, buildUserJson(caller.userId, caller.email).toString())
    }

    private suspend fun handleDeleteAccount(caller: CallerSession?): TvFirebaseHttpResult {
        val userId = caller?.userId?.takeIf { it.isNotBlank() }
            ?: return TvFirebaseHttpResult(401, authError("Unauthorized", "unauthorized"))
        val ownerSeg = sanitizeSegment(resolveEffectiveOwnerId(userId))
        val activeToken = caller.idToken
        if (!activeToken.isNullOrBlank()) {
            runCatching { firebaseAuthCall("accounts:delete", buildJsonObject { put("idToken", activeToken) }) }
        }
        if (caller.email.isNotBlank()) {
            runCatching { rtdbDelete("legacy_accounts/${sha256Hex(caller.email.lowercase(Locale.ROOT))}") }
        }
        runCatching { rtdbDelete("uid_map/${sanitizeSegment(userId)}") }
        runCatching { rtdbDelete("users/$ownerSeg") }
        if (ownerSeg != sanitizeSegment(userId)) {
            runCatching { rtdbDelete("users/${sanitizeSegment(userId)}") }
        }
        setActiveSessionHint(null, null)
        return TvFirebaseHttpResult(200, buildJsonObject { put("ok", true) }.toString())
    }

    private suspend fun handleTvLoginExchange(body: JsonObject): TvFirebaseHttpResult {
        val code = body["code"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val nonce = body["device_nonce"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        var deviceCode = code
        var session = rtdbGet("tv_logins/${sanitizeSegment(code)}") as? JsonObject
        if (session == null && code.isNotBlank()) {
            val lookup = rtdbGet("tv_login_user_codes/${sanitizeSegment(code.uppercase(Locale.ROOT))}") as? JsonObject
            val resolvedDeviceCode = lookup?.get("device_code")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            if (resolvedDeviceCode != null) {
                deviceCode = resolvedDeviceCode
                session = (rtdbGet("tv_logins/${sanitizeSegment(resolvedDeviceCode)}") as? JsonObject) ?: lookup
            }
        }
        if (session == null) {
            return TvFirebaseHttpResult(404, jsonError("Invalid TV login session"))
        }
        val expiresAt = session["expires_at_ms"]?.jsonPrimitive?.longOrNull ?: 0L
        if (expiresAt > 0L && currentServerNowMs() > expiresAt) {
            return TvFirebaseHttpResult(410, jsonError("TV login code expired"))
        }
        val expectedNonce = session["device_nonce"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (expectedNonce.isNotBlank() && nonce.isNotBlank() && expectedNonce != nonce) {
            return TvFirebaseHttpResult(403, jsonError("TV login nonce mismatch"))
        }
        if (session["status"]?.jsonPrimitive?.contentOrNull != "approved") {
            return TvFirebaseHttpResult(409, jsonError("TV login is pending approval"))
        }
        val userId = session["userId"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val email = session["email"]?.jsonPrimitive?.contentOrNull.orEmpty()
        var refreshToken = session["sessionToken"]?.jsonPrimitive?.contentOrNull ?: generateRandomHex(24)
        var accessToken = session["idToken"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        var expiresIn = 3600L
        if (refreshToken.isNotBlank()) {
            val (ok, fbRef) = runCatching { firebaseTokenRefresh(refreshToken) }.getOrElse { false to JsonObject(emptyMap()) }
            if (ok) {
                fbRef["id_token"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { accessToken = it }
                fbRef["refresh_token"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { refreshToken = it }
                fbRef["expires_in"]?.jsonPrimitive?.contentOrNull?.toLongOrNull()?.let { expiresIn = it }
            }
        }
        rtdbPatch("tv_logins/${sanitizeSegment(deviceCode)}", buildJsonObject { put("status", "consumed") })
        session["user_code"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { userCode ->
            runCatching { rtdbPatch("tv_login_user_codes/${sanitizeSegment(userCode.uppercase(Locale.ROOT))}", buildJsonObject { put("status", "consumed") }) }
        }
        setActiveSessionHint(userId, email)
        return TvFirebaseHttpResult(200, buildSessionResponse(userId, email, refreshToken, currentServerNowMs(), accessToken, expiresIn).toString())
    }

    private suspend fun handleRpc(
        fn: String,
        params: JsonObject,
        caller: CallerSession?
    ): TvFirebaseHttpResult {
        val userId = caller?.userId?.takeIf { it.isNotBlank() }
        val email = caller?.email.orEmpty()

        return when (fn) {
            "watch_party_enabled" -> TvFirebaseHttpResult(200, "true")
            "watch_party_clock" -> TvFirebaseHttpResult(200, currentServerNowMs().toString())
            "watch_party_create" -> handleWatchPartyCreate(params, caller)
            "watch_party_join" -> handleWatchPartyJoin(params, caller)
            "watch_party_link_profile" -> handleWatchPartyLinkProfile(params, caller)
            "watch_party_preview" -> handleWatchPartyPreview(params)
            "watch_party_heartbeat" -> handleWatchPartyHeartbeat(params, caller)
            "watch_party_update" -> handleWatchPartyUpdate(params, caller)
            "watch_party_leave" -> handleWatchPartyLeave(params, caller)
            "watch_party_end" -> handleWatchPartyEnd(params, caller)
            "watch_party_set_host_only" -> handleWatchPartyHostOnly(params, caller)
            "watch_party_remove_member" -> handleWatchPartyRemoveMember(params, caller)
            "watch_party_send_message" -> handleWatchPartySendMessage(params, caller)
            "watch_party_list_messages" -> handleWatchPartyListMessages(params, caller)

            "start_device_login_session", "start_tv_login_session" -> handleStartDeviceLogin(params)
            "poll_tv_login_session" -> handlePollTvLogin(params)

            "get_avatar_catalog",
            "get_member_profile_avatar_catalog",
            "get_member_profile_background_catalog",
            "get_my_member_access",
            "get_my_membership_overview" -> TvFirebaseHttpResult(200, "[]")

            else -> {
                if (userId == null) {
                    return TvFirebaseHttpResult(401, jsonError("Not authenticated", code = "401"))
                }
                val ownerId = resolveEffectiveOwnerId(userId)
                val ownerSeg = sanitizeSegment(ownerId)
                when (fn) {
                    "get_sync_overview" -> handleGetSyncOverview(ownerSeg)
                    "register_current_device" -> handleRegisterDevice(ownerSeg, userId, params)
                    "unlink_device" -> handleUnlinkDevice(ownerSeg, params)
                    "generate_sync_code", "get_sync_code" -> handleSyncCode(ownerId, params, createIfMissing = (fn == "generate_sync_code"))
                    "claim_sync_code" -> handleClaimSyncCode(userId, params)
                    "get_sync_owner" -> TvFirebaseHttpResult(200, JsonPrimitive(ownerId).toString())

                    "sync_pull_profiles" -> handlePullProfiles(ownerSeg, ownerId)
                    "sync_push_profiles" -> handlePushProfiles(ownerSeg, ownerId, params)
                    "sync_delete_profile_data" -> handleDeleteProfile(ownerSeg, params)
                    "sync_copy_profile_setup" -> handleCopyProfileSetup(ownerSeg, params)
                    "sync_pull_profile_locks" -> handlePullProfileLocks(ownerSeg)
                    "set_profile_pin" -> handleSetProfilePin(ownerSeg, params)
                    "clear_profile_pin" -> handleClearProfilePin(ownerSeg, params, email, checkPassword = false)
                    "clear_profile_pin_with_account_password" -> handleClearProfilePin(ownerSeg, params, email, checkPassword = true)
                    "verify_profile_pin" -> handleVerifyProfilePin(ownerSeg, params)

                    "sync_push_addons" -> handlePushList(ownerSeg, "addons", params["p_profile_id"], params["p_addons"])
                    "sync_push_plugins" -> handlePushList(ownerSeg, "plugins", params["p_profile_id"], params["p_plugins"])

                    "sync_pull_library" -> handlePullMapCollection(ownerSeg, "library", params["p_profile_id"], offset = params["p_offset"]?.jsonPrimitive?.intOrNull ?: 0, limit = params["p_limit"]?.jsonPrimitive?.intOrNull ?: 500)
                    "sync_get_library_delta_cursor" -> handleGetCursor(ownerSeg, "library", params["p_profile_id"])
                    "sync_pull_library_delta" -> handlePullDelta(ownerSeg, "library", params["p_profile_id"], params["p_since_event_id"]?.jsonPrimitive?.longOrNull ?: 0L, params["p_limit"]?.jsonPrimitive?.intOrNull ?: 500)
                    "sync_push_library_items" -> handlePushMapItems(ownerSeg, "library", params["p_profile_id"], params["p_items"]) { item ->
                        val cid = item["content_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val ctype = item["content_type"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        sha256Hex("$ctype:$cid")
                    }
                    "sync_delete_library_items" -> handleDeleteMapItems(ownerSeg, "library", params["p_profile_id"], params["p_keys"]) { key ->
                        val cid = key["content_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        val ctype = key["content_type"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        sha256Hex("$ctype:$cid")
                    }

                    "sync_get_watch_progress_delta_cursor" -> handleGetCursor(ownerSeg, "progress", params["p_profile_id"])
                    "sync_pull_watch_progress_delta" -> handlePullDelta(ownerSeg, "progress", params["p_profile_id"], params["p_since_event_id"]?.jsonPrimitive?.longOrNull ?: 0L, params["p_limit"]?.jsonPrimitive?.intOrNull ?: 500)
                    "sync_pull_watch_progress" -> handlePullMapCollection(
                        ownerSeg,
                        "progress",
                        params["p_profile_id"],
                        offset = 0,
                        limit = params["p_limit"]?.jsonPrimitive?.intOrNull ?: 2000,
                        sinceLastWatched = params["p_since_last_watched"]?.jsonPrimitive?.longOrNull
                    )
                    "sync_push_watch_progress" -> handlePushMapItems(ownerSeg, "progress", params["p_profile_id"], params["p_entries"]) { item ->
                        val pk = item["progress_key"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                            ?: "${item["content_id"]?.jsonPrimitive?.contentOrNull.orEmpty()}:${item["video_id"]?.jsonPrimitive?.contentOrNull.orEmpty()}"
                        sha256Hex(pk)
                    }
                    "sync_delete_watch_progress" -> handleDeleteProgressKeys(ownerSeg, params["p_profile_id"], params["p_keys"])

                    "sync_get_watched_items_delta_cursor" -> handleGetCursor(ownerSeg, "watched", params["p_profile_id"])
                    "sync_pull_watched_items_delta" -> handlePullDelta(ownerSeg, "watched", params["p_profile_id"], params["p_since_event_id"]?.jsonPrimitive?.longOrNull ?: 0L, params["p_limit"]?.jsonPrimitive?.intOrNull ?: 500)
                    "sync_pull_watched_items" -> {
                        val page = (params["p_page"]?.jsonPrimitive?.intOrNull ?: 1).coerceAtLeast(1)
                        val pageSize = (params["p_page_size"]?.jsonPrimitive?.intOrNull ?: 500).coerceAtLeast(1)
                        handlePullMapCollection(ownerSeg, "watched", params["p_profile_id"], offset = (page - 1) * pageSize, limit = pageSize)
                    }
                    "sync_push_watched_items" -> handlePushMapItems(ownerSeg, "watched", params["p_profile_id"], params["p_items"]) { item ->
                        watchedKey(
                            item["content_id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            item["season"]?.jsonPrimitive?.intOrNull,
                            item["episode"]?.jsonPrimitive?.intOrNull
                        )
                    }
                    "sync_delete_watched_items" -> handleDeleteMapItems(ownerSeg, "watched", params["p_profile_id"], params["p_keys"]) { key ->
                        watchedKey(
                            key["content_id"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                            key["season"]?.jsonPrimitive?.intOrNull,
                            key["episode"]?.jsonPrimitive?.intOrNull
                        )
                    }

                    "sync_pull_profile_settings_blob" -> {
                        val pid = profileKey(params["p_profile_id"])
                        val platform = sanitizeSegment(params["p_platform"]?.jsonPrimitive?.contentOrNull ?: "tv")
                        val stored = rtdbGet("users/$ownerSeg/settings_blob/${pid}_$platform")
                        val arr = if (stored != null && stored !is JsonNull) {
                            buildJsonArray {
                                add(buildJsonObject {
                                    put("profile_id", pid.toIntOrNull() ?: 1)
                                    put("settings_json", stored)
                                    put("updated_at", currentIsoTimestamp())
                                })
                            }
                        } else {
                            JsonArray(emptyList())
                        }
                        TvFirebaseHttpResult(200, arr.toString())
                    }
                    "sync_push_profile_settings_blob" -> {
                        val pid = profileKey(params["p_profile_id"])
                        val platform = sanitizeSegment(params["p_platform"]?.jsonPrimitive?.contentOrNull ?: "tv")
                        val payload = params["p_settings_json"] ?: JsonObject(emptyMap())
                        rtdbPut("users/$ownerSeg/settings_blob/${pid}_$platform", payload)
                        TvFirebaseHttpResult(200, "[]")
                    }

                    "sync_pull_home_catalog_settings" -> {
                        val pid = profileKey(params["p_profile_id"])
                        val platform = sanitizeSegment(params["p_platform"]?.jsonPrimitive?.contentOrNull ?: "home_catalog_shared")
                        val stored = rtdbGet("users/$ownerSeg/home_catalogs/${pid}_$platform")
                        val arr = if (stored is JsonObject) {
                            buildJsonArray {
                                add(buildJsonObject {
                                    put("profile_id", pid.toIntOrNull() ?: 1)
                                    put("settings_json", stored)
                                })
                            }
                        } else {
                            JsonArray(emptyList())
                        }
                        TvFirebaseHttpResult(200, arr.toString())
                    }
                    "sync_push_home_catalog_settings" -> {
                        val pid = profileKey(params["p_profile_id"])
                        val platform = sanitizeSegment(params["p_platform"]?.jsonPrimitive?.contentOrNull ?: "home_catalog_shared")
                        val payload = params["p_settings_json"] ?: JsonObject(emptyMap())
                        rtdbPut("users/$ownerSeg/home_catalogs/${pid}_$platform", payload)
                        TvFirebaseHttpResult(200, "[]")
                    }

                    "sync_pull_collections" -> {
                        val pid = profileKey(params["p_profile_id"])
                        val stored = rtdbGet("users/$ownerSeg/collections/$pid")
                        val arr = if (stored != null && stored !is JsonNull) {
                            buildJsonArray {
                                add(buildJsonObject {
                                    put("profile_id", pid.toIntOrNull() ?: 1)
                                    put("collections_json", stored)
                                })
                            }
                        } else {
                            JsonArray(emptyList())
                        }
                        TvFirebaseHttpResult(200, arr.toString())
                    }
                    "sync_push_collections" -> {
                        val pid = profileKey(params["p_profile_id"])
                        rtdbPut("users/$ownerSeg/collections/$pid", params["p_collections_json"] ?: JsonArray(emptyList()))
                        TvFirebaseHttpResult(200, "[]")
                    }

                    "sync_pull_media_servers" -> {
                        val pid = profileKey(params["p_profile_id"])
                        val stored = rtdbGet("users/$ownerSeg/media_servers/$pid") as? JsonArray
                        val arr = if (stored != null) {
                            buildJsonArray {
                                add(buildJsonObject {
                                    put("servers_json", stored)
                                    put("updated_at", currentIsoTimestamp())
                                })
                            }
                        } else {
                            JsonArray(emptyList())
                        }
                        TvFirebaseHttpResult(200, arr.toString())
                    }
                    "sync_push_media_servers" -> {
                        val pid = profileKey(params["p_profile_id"])
                        rtdbPut("users/$ownerSeg/media_servers/$pid", params["p_servers"] ?: JsonArray(emptyList()))
                        TvFirebaseHttpResult(200, "[]")
                    }

                    "sync_pull_provider_credentials" -> {
                        val pid = profileKey(params["p_profile_id"])
                        val stored = rtdbGet("users/$ownerSeg/provider_credentials/$pid") as? JsonArray ?: JsonArray(emptyList())
                        TvFirebaseHttpResult(200, stored.toString())
                    }
                    "sync_push_provider_credentials", "sync_seed_provider_credentials" -> {
                        val pid = profileKey(params["p_profile_id"])
                        rtdbPut("users/$ownerSeg/provider_credentials/$pid", params["p_credentials"] ?: JsonArray(emptyList()))
                        TvFirebaseHttpResult(200, "[]")
                    }

                    "sync_pull_calendar_series" -> {
                        val pid = profileKey(params["p_profile_id"])
                        val stored = rtdbGet("users/$ownerSeg/calendar_series/$pid") as? JsonArray ?: JsonArray(emptyList())
                        TvFirebaseHttpResult(200, stored.toString())
                    }
                    "sync_push_calendar_series" -> {
                        val pid = profileKey(params["p_profile_id"])
                        rtdbPut("users/$ownerSeg/calendar_series/$pid", params["p_series"] ?: JsonArray(emptyList()))
                        TvFirebaseHttpResult(200, "[]")
                    }

                    else -> TvFirebaseHttpResult(200, "[]")
                }
            }
        }
    }

    private suspend fun resolveEffectiveOwnerId(userId: String): String {
        val seg = sanitizeSegment(userId)
        val owner = rtdbGet("users/$seg/effective_owner")
            ?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        if (owner != null) return owner
        val mapped = runCatching { rtdbGet("uid_map/$seg") as? JsonObject }.getOrNull()
        val mappedOwner = mapped?.get("ownerId")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        return mappedOwner ?: userId
    }

    private suspend fun handleGetSyncOverview(ownerSeg: String): TvFirebaseHttpResult {
        val userRoot = rtdbGet("users/$ownerSeg") as? JsonObject ?: JsonObject(emptyMap())
        val profilesArr = ((userRoot["profiles"] as? JsonObject)?.get("items") as? JsonArray).orEmpty()
        val profilesMap = buildJsonObject {
            profilesArr.mapNotNull { it as? JsonObject }.forEach { p ->
                val idx = p["profile_index"]?.jsonPrimitive?.intOrNull ?: 1
                put(
                    idx.toString(),
                    buildJsonObject {
                        put("name", p["name"]?.jsonPrimitive?.contentOrNull ?: "Profile $idx")
                        put("color", p["avatar_color_hex"]?.jsonPrimitive?.contentOrNull ?: "#1E88E5")
                    }
                )
            }
        }

        fun countListMap(nodeName: String): JsonObject {
            val container = userRoot[nodeName] as? JsonObject ?: return JsonObject(emptyMap())
            return buildJsonObject {
                container.forEach { (pid, value) ->
                    val count = when (value) {
                        is JsonArray -> value.size
                        is JsonObject -> value.values.count { (it as? JsonObject)?.get("deleted")?.jsonPrimitive?.booleanOrNull != true }
                        else -> 0
                    }
                    put(pid, count)
                }
            }
        }

        val result = buildJsonObject {
            put("addons", countListMap("addons"))
            put("plugins", countListMap("plugins"))
            put("library_items", countListMap("library"))
            put("watch_progress", countListMap("progress"))
            put("watched_items", countListMap("watched"))
            put("profiles", profilesMap)
        }
        return TvFirebaseHttpResult(200, result.toString())
    }

    private suspend fun handleRegisterDevice(ownerSeg: String, deviceUserId: String, params: JsonObject): TvFirebaseHttpResult {
        val devId = sanitizeSegment(deviceUserId)
        val obj = buildJsonObject {
            put("id", devId)
            put("owner_id", ownerSeg)
            put("device_user_id", deviceUserId)
            put("device_name", params["p_device_name"]?.jsonPrimitive?.contentOrNull ?: "Android TV")
            put("linked_at", currentIsoTimestamp())
        }
        rtdbPut("users/$ownerSeg/linked_devices/$devId", obj)
        return TvFirebaseHttpResult(200, obj.toString())
    }

    private suspend fun handleUnlinkDevice(ownerSeg: String, params: JsonObject): TvFirebaseHttpResult {
        val target = params["p_device_user_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        if (target.isNotBlank()) rtdbDelete("users/$ownerSeg/linked_devices/${sanitizeSegment(target)}")
        return TvFirebaseHttpResult(200, "[]")
    }

    private suspend fun handleSyncCode(ownerId: String, params: JsonObject, createIfMissing: Boolean): TvFirebaseHttpResult {
        val pin = params["p_pin"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val ownerSeg = sanitizeSegment(ownerId)
        val existingCode = (rtdbGet("users/$ownerSeg/sync_code") as? JsonObject)
            ?.takeIf { pin.isEmpty() || it["pin"]?.jsonPrimitive?.contentOrNull == pin }
            ?.get("code")?.jsonPrimitive?.contentOrNull
        val code = existingCode ?: if (createIfMissing) generatePartyCode() else ""
        if (code.isNotBlank() && existingCode == null) {
            val payload = buildJsonObject {
                put("code", code)
                put("pin", pin)
                put("ownerId", ownerId)
                put("createdAt", currentServerNowMs())
            }
            rtdbPut("users/$ownerSeg/sync_code", payload)
            rtdbPut("sync_codes/${sanitizeSegment(code)}", payload)
        }
        val arr = if (code.isNotBlank()) buildJsonArray { add(buildJsonObject { put("code", code) }) } else JsonArray(emptyList())
        return TvFirebaseHttpResult(200, arr.toString())
    }

    private suspend fun handleClaimSyncCode(userId: String, params: JsonObject): TvFirebaseHttpResult {
        val code = params["p_code"]?.jsonPrimitive?.contentOrNull?.trim()?.uppercase(Locale.ROOT).orEmpty()
        val pin = params["p_pin"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val record = rtdbGet("sync_codes/${sanitizeSegment(code)}") as? JsonObject
        val result = when {
            record == null -> buildJsonObject {
                put("result_owner_id", JsonNull); put("success", false); put("message", "No sync code found")
            }
            record["pin"]?.jsonPrimitive?.contentOrNull.orEmpty() != pin -> buildJsonObject {
                put("result_owner_id", JsonNull); put("success", false); put("message", "Incorrect PIN")
            }
            else -> {
                val ownerId = record["ownerId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                rtdbPut("users/${sanitizeSegment(userId)}/effective_owner", JsonPrimitive(ownerId))
                buildJsonObject {
                    put("result_owner_id", ownerId); put("success", true); put("message", "Linked successfully")
                }
            }
        }
        return TvFirebaseHttpResult(200, buildJsonArray { add(result) }.toString())
    }

    private suspend fun handlePullProfiles(ownerSeg: String, ownerId: String): TvFirebaseHttpResult {
        val items = (rtdbGet("users/$ownerSeg/profiles/items") as? JsonArray)
            ?.takeIf { it.isNotEmpty() }
            ?: buildJsonArray { add(defaultProfileJson(ownerId, currentIsoTimestamp())) }.also {
                rtdbPut("users/$ownerSeg/profiles/items", it)
            }
        val locks = decodeLocksByIndex(rtdbGet("users/$ownerSeg/profiles/locks"))
        val enriched = buildJsonArray {
            items.forEach { el ->
                val obj = el as? JsonObject ?: return@forEach
                val idx = obj["profile_index"]?.jsonPrimitive?.intOrNull ?: 1
                val lockObj = locks[idx]
                val pinEnabled = lockObj?.get("pin_enabled")?.jsonPrimitive?.booleanOrNull == true
                add(buildJsonObject {
                    obj.forEach { (k, v) -> put(k, v) }
                    put("pin_enabled", pinEnabled)
                })
            }
        }
        return TvFirebaseHttpResult(200, enriched.toString())
    }

    private suspend fun handlePushProfiles(ownerSeg: String, ownerId: String, params: JsonObject): TvFirebaseHttpResult {
        val rawProfiles = params["p_profiles"] as? JsonArray ?: JsonArray(emptyList())
        val existing = (rtdbGet("users/$ownerSeg/profiles/items") as? JsonArray).orEmpty()
            .mapNotNull { it as? JsonObject }
            .associateBy { it["profile_index"]?.jsonPrimitive?.intOrNull ?: -1 }
        val nowIso = currentIsoTimestamp()
        val next = buildJsonArray {
            rawProfiles.forEach { el ->
                val p = el as? JsonObject ?: return@forEach
                val idx = p["profile_index"]?.jsonPrimitive?.intOrNull ?: 1
                val prev = existing[idx]
                add(buildJsonObject {
                    put("id", prev?.get("id")?.jsonPrimitive?.contentOrNull ?: "${ownerSeg}_$idx")
                    put("user_id", ownerId)
                    put("profile_index", idx)
                    put("name", p["name"]?.jsonPrimitive?.contentOrNull ?: "Profile $idx")
                    put("avatar_color_hex", p["avatar_color_hex"]?.jsonPrimitive?.contentOrNull ?: "#1E88E5")
                    put("uses_primary_addons", p["uses_primary_addons"]?.jsonPrimitive?.booleanOrNull ?: false)
                    put("uses_primary_plugins", p["uses_primary_plugins"]?.jsonPrimitive?.booleanOrNull ?: false)
                    put("avatar_id", p["avatar_id"] ?: JsonNull)
                    put("avatar_url", p["avatar_url"] ?: JsonNull)
                    put("profile_background_id", p["profile_background_id"] ?: JsonNull)
                    put("profile_background_url", p["profile_background_url"] ?: JsonNull)
                    put("created_at", prev?.get("created_at")?.jsonPrimitive?.contentOrNull ?: nowIso)
                    put("updated_at", nowIso)
                })
            }
        }
        rtdbPut("users/$ownerSeg/profiles/items", next)
        return TvFirebaseHttpResult(200, next.toString())
    }

    private suspend fun handleDeleteProfile(ownerSeg: String, params: JsonObject): TvFirebaseHttpResult {
        val pid = params["p_profile_id"]?.jsonPrimitive?.intOrNull ?: return TvFirebaseHttpResult(200, "[]")
        val existing = (rtdbGet("users/$ownerSeg/profiles/items") as? JsonArray).orEmpty()
        val remaining = buildJsonArray {
            existing.forEach { el ->
                val obj = el as? JsonObject ?: return@forEach
                if (obj["profile_index"]?.jsonPrimitive?.intOrNull != pid) add(obj)
            }
        }
        rtdbPut("users/$ownerSeg/profiles/items", remaining)
        rtdbDelete("users/$ownerSeg/profiles/locks/$pid")
        rtdbDelete("users/$ownerSeg/addons/$pid")
        rtdbDelete("users/$ownerSeg/library/$pid")
        rtdbDelete("users/$ownerSeg/progress/$pid")
        rtdbDelete("users/$ownerSeg/watched/$pid")
        return TvFirebaseHttpResult(200, "[]")
    }

    private suspend fun handleCopyProfileSetup(ownerSeg: String, params: JsonObject): TvFirebaseHttpResult {
        val fromId = profileKey(params["p_source_profile_id"] ?: params["p_from_profile_id"]).toIntOrNull() ?: 1
        val toId = profileKey(params["p_target_profile_id"] ?: params["p_to_profile_id"]).toIntOrNull() ?: 1
        val copyTv = params["p_copy_tv"]?.jsonPrimitive?.booleanOrNull ?: true
        val copyCreds = params["p_copy_provider_credentials"]?.jsonPrimitive?.booleanOrNull ?: false
        var tvStatus = "unchanged"
        var credStatus = "unchanged"
        if (fromId != toId) {
            rtdbGet("users/$ownerSeg/addons/$fromId")?.let { rtdbPut("users/$ownerSeg/addons/$toId", it) }
            rtdbGet("users/$ownerSeg/plugins/$fromId")?.let { rtdbPut("users/$ownerSeg/plugins/$toId", it) }
            if (copyTv) {
                rtdbGet("users/$ownerSeg/settings_blob/${fromId}_tv")?.let {
                    rtdbPut("users/$ownerSeg/settings_blob/${toId}_tv", it)
                    tvStatus = "copied"
                }
            }
            if (copyCreds) {
                val creds = rtdbGet("users/$ownerSeg/provider_credentials/$fromId")
                if (creds != null) {
                    rtdbPut("users/$ownerSeg/provider_credentials/$toId", creds)
                    credStatus = "copied"
                } else {
                    credStatus = "source_missing"
                }
            }
        }
        val row = buildJsonObject {
            put("source_profile_id", fromId)
            put("target_profile_id", toId)
            put("tv_status", tvStatus)
            put("provider_credentials_status", credStatus)
        }
        return TvFirebaseHttpResult(200, buildJsonArray { add(row) }.toString())
    }

    private fun decodeLocksByIndex(locksEl: JsonElement?): Map<Int, JsonObject> = buildMap {
        when (locksEl) {
            is JsonObject -> locksEl.forEach { (k, v) ->
                val idx = k.removePrefix("p").toIntOrNull()
                val obj = v as? JsonObject
                if (idx != null && obj != null) put(idx, obj)
            }
            is JsonArray -> locksEl.forEachIndexed { idx, v ->
                val obj = v as? JsonObject
                if (obj != null) put(idx, obj)
            }
            else -> Unit
        }
    }

    private suspend fun handlePullProfileLocks(ownerSeg: String): TvFirebaseHttpResult {
        val locks = decodeLocksByIndex(rtdbGet("users/$ownerSeg/profiles/locks"))
        val list = buildJsonArray {
            locks.forEach { (idx, obj) ->
                add(buildJsonObject {
                    put("profile_index", idx)
                    put("pin_enabled", obj["pin_enabled"]?.jsonPrimitive?.booleanOrNull == true)
                    put("pin_locked_until", obj["pin_locked_until"] ?: JsonNull)
                })
            }
        }
        return TvFirebaseHttpResult(200, list.toString())
    }

    private suspend fun handleSetProfilePin(ownerSeg: String, params: JsonObject): TvFirebaseHttpResult {
        val idx = params["p_profile_id"]?.jsonPrimitive?.intOrNull ?: 1
        val newPin = params["p_pin"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val currentPin = params["p_current_pin"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val existing = rtdbGet("users/$ownerSeg/profiles/locks/$idx") as? JsonObject
        if (existing != null && existing["pin_enabled"]?.jsonPrimitive?.booleanOrNull == true) {
            val expected = existing["pin_hash"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val salt = existing["pin_salt"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (currentPin.isEmpty()) {
                return TvFirebaseHttpResult(400, jsonError("Current PIN is required"))
            }
            if (sha256Hex("$salt:$currentPin") != expected) {
                return TvFirebaseHttpResult(400, jsonError("Current PIN is incorrect"))
            }
        }
        val salt = generateRandomHex(8)
        rtdbPut("users/$ownerSeg/profiles/locks/$idx", buildJsonObject {
            put("pin_enabled", true)
            put("pin_salt", salt)
            put("pin_hash", sha256Hex("$salt:$newPin"))
            put("pin_locked_until", JsonNull)
        })
        return TvFirebaseHttpResult(200, "[]")
    }

    private suspend fun handleClearProfilePin(ownerSeg: String, params: JsonObject, email: String, checkPassword: Boolean): TvFirebaseHttpResult {
        val idx = params["p_profile_id"]?.jsonPrimitive?.intOrNull ?: 1
        val existing = rtdbGet("users/$ownerSeg/profiles/locks/$idx") as? JsonObject
        if (existing != null && existing["pin_enabled"]?.jsonPrimitive?.booleanOrNull == true) {
            if (checkPassword) {
                val pwd = params["p_account_password"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val cleanEmail = email.trim().lowercase(Locale.ROOT)
                var verified = false
                if (cleanEmail.isNotBlank() && pwd.isNotBlank()) {
                    val (ok, _) = firebaseAuthCall("accounts:signInWithPassword", buildJsonObject {
                        put("email", cleanEmail)
                        put("password", pwd)
                        put("returnSecureToken", false)
                    })
                    if (ok) {
                        verified = true
                    } else {
                        val legacy = rtdbGet("legacy_accounts/${sha256Hex(cleanEmail)}") as? JsonObject
                        val salt = legacy?.get("passwordSalt")?.jsonPrimitive?.contentOrNull.orEmpty()
                        val hash = legacy?.get("passwordHash")?.jsonPrimitive?.contentOrNull.orEmpty()
                        verified = legacy != null && sha256Hex("$salt:$pwd") == hash
                    }
                }
                if (!verified) {
                    return TvFirebaseHttpResult(400, jsonError("Invalid login credentials"))
                }
            } else {
                val currentPin = params["p_current_pin"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val salt = existing["pin_salt"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val expected = existing["pin_hash"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (sha256Hex("$salt:$currentPin") != expected) {
                    return TvFirebaseHttpResult(400, jsonError("Incorrect PIN"))
                }
            }
        }
        rtdbDelete("users/$ownerSeg/profiles/locks/$idx")
        return TvFirebaseHttpResult(200, "[]")
    }

    private suspend fun handleVerifyProfilePin(ownerSeg: String, params: JsonObject): TvFirebaseHttpResult {
        val idx = params["p_profile_id"]?.jsonPrimitive?.intOrNull ?: 1
        val pin = params["p_pin"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val existing = rtdbGet("users/$ownerSeg/profiles/locks/$idx") as? JsonObject
        val unlocked = if (existing == null || existing["pin_enabled"]?.jsonPrimitive?.booleanOrNull != true) {
            true
        } else {
            val salt = existing["pin_salt"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val expected = existing["pin_hash"]?.jsonPrimitive?.contentOrNull.orEmpty()
            sha256Hex("$salt:$pin") == expected
        }
        return TvFirebaseHttpResult(200, buildJsonArray {
            add(buildJsonObject { put("unlocked", unlocked); put("retry_after_seconds", 0) })
        }.toString())
    }

    private suspend fun handlePushList(ownerSeg: String, collection: String, profileIdEl: JsonElement?, itemsEl: JsonElement?): TvFirebaseHttpResult {
        val pid = profileKey(profileIdEl)
        rtdbPut("users/$ownerSeg/$collection/$pid", itemsEl ?: JsonArray(emptyList()))
        return TvFirebaseHttpResult(200, "[]")
    }

    private suspend fun handleRestCollection(
        collection: String,
        method: String,
        query: Map<String, String>,
        bodyText: String,
        caller: CallerSession?
    ): TvFirebaseHttpResult {
        val userId = caller?.userId?.takeIf { it.isNotBlank() }
            ?: return TvFirebaseHttpResult(401, jsonError("Not authenticated", code = "401"))
        val ownerSeg = sanitizeSegment(resolveEffectiveOwnerId(userId))
        val pid = extractEqParam(query["profile_id"]) ?: "1"
        return when (method.uppercase(Locale.ROOT)) {
            "GET" -> TvFirebaseHttpResult(200, (rtdbGet("users/$ownerSeg/$collection/$pid") as? JsonArray ?: JsonArray(emptyList())).toString())
            "DELETE" -> { rtdbDelete("users/$ownerSeg/$collection/$pid"); TvFirebaseHttpResult(200, "[]") }
            else -> {
                val parsed = runCatching { json.parseToJsonElement(bodyText) as? JsonArray }.getOrNull() ?: JsonArray(emptyList())
                rtdbPut("users/$ownerSeg/$collection/$pid", parsed)
                TvFirebaseHttpResult(200, parsed.toString())
            }
        }
    }

    private suspend fun handleRestLinkedDevices(caller: CallerSession?): TvFirebaseHttpResult {
        val userId = caller?.userId?.takeIf { it.isNotBlank() }
            ?: return TvFirebaseHttpResult(401, jsonError("Not authenticated", code = "401"))
        val ownerSeg = sanitizeSegment(resolveEffectiveOwnerId(userId))
        val mapObj = rtdbGet("users/$ownerSeg/linked_devices") as? JsonObject ?: JsonObject(emptyMap())
        return TvFirebaseHttpResult(200, buildJsonArray { mapObj.values.forEach { add(it) } }.toString())
    }

    private suspend fun handleGetCursor(ownerSeg: String, bucket: String, profileIdEl: JsonElement?): TvFirebaseHttpResult {
        val pid = profileKey(profileIdEl)
        val mapObj = rtdbGet("users/$ownerSeg/$bucket/$pid") as? JsonObject ?: JsonObject(emptyMap())
        val maxCursor = mapObj.values.mapNotNull { (it as? JsonObject)?.get("event_id")?.jsonPrimitive?.longOrNull }.maxOrNull() ?: 0L
        return TvFirebaseHttpResult(200, maxCursor.toString())
    }

    private suspend fun handlePullMapCollection(
        ownerSeg: String,
        bucket: String,
        profileIdEl: JsonElement?,
        offset: Int,
        limit: Int,
        sinceLastWatched: Long? = null
    ): TvFirebaseHttpResult {
        val pid = profileKey(profileIdEl)
        val mapObj = rtdbGet("users/$ownerSeg/$bucket/$pid") as? JsonObject ?: JsonObject(emptyMap())
        val filtered = mapObj.values
            .mapNotNull { it as? JsonObject }
            .filter { it["deleted"]?.jsonPrimitive?.booleanOrNull != true }
            .filter { sinceLastWatched == null || (it["last_watched"]?.jsonPrimitive?.longOrNull ?: 0L) >= sinceLastWatched }
            .drop(offset.coerceAtLeast(0))
            .take(limit.coerceAtLeast(1))
        return TvFirebaseHttpResult(200, JsonArray(filtered).toString())
    }

    private suspend fun handlePullDelta(
        ownerSeg: String,
        bucket: String,
        profileIdEl: JsonElement?,
        sinceEventId: Long,
        limit: Int
    ): TvFirebaseHttpResult {
        val pid = profileKey(profileIdEl)
        val mapObj = rtdbGet("users/$ownerSeg/$bucket/$pid") as? JsonObject ?: JsonObject(emptyMap())
        val events = mapObj.values
            .mapNotNull { it as? JsonObject }
            .filter { (it["event_id"]?.jsonPrimitive?.longOrNull ?: 0L) > sinceEventId }
            .sortedBy { it["event_id"]?.jsonPrimitive?.longOrNull ?: 0L }
            .take(limit.coerceAtLeast(1))
            .map { obj ->
                val op = if (obj["deleted"]?.jsonPrimitive?.booleanOrNull == true) "delete" else "upsert"
                buildJsonObject {
                    obj.forEach { (k, v) -> if (k != "deleted") put(k, v) }
                    put("operation", op)
                }
            }
        return TvFirebaseHttpResult(200, JsonArray(events).toString())
    }

    private suspend fun handlePushMapItems(
        ownerSeg: String,
        bucket: String,
        profileIdEl: JsonElement?,
        itemsEl: JsonElement?,
        keyOf: (JsonObject) -> String
    ): TvFirebaseHttpResult {
        val pid = profileKey(profileIdEl)
        val items = itemsEl as? JsonArray ?: return TvFirebaseHttpResult(200, "[]")
        val patch = buildJsonObject {
            var cursor = currentServerNowMs()
            items.forEach { el ->
                val item = el as? JsonObject ?: return@forEach
                val key = keyOf(item)
                cursor += 1
                put(key, buildJsonObject {
                    item.forEach { (k, v) -> put(k, v) }
                    put("deleted", false)
                    put("event_id", cursor)
                })
            }
        }
        if (patch.isNotEmpty()) rtdbPatch("users/$ownerSeg/$bucket/$pid", patch)
        return TvFirebaseHttpResult(200, "[]")
    }

    private suspend fun handleDeleteMapItems(
        ownerSeg: String,
        bucket: String,
        profileIdEl: JsonElement?,
        keysEl: JsonElement?,
        keyOf: (JsonObject) -> String
    ): TvFirebaseHttpResult {
        val pid = profileKey(profileIdEl)
        val keys = keysEl as? JsonArray ?: return TvFirebaseHttpResult(200, "[]")
        val existing = rtdbGet("users/$ownerSeg/$bucket/$pid") as? JsonObject ?: JsonObject(emptyMap())
        val patch = buildJsonObject {
            var cursor = currentServerNowMs()
            keys.forEach { el ->
                val keyObj = el as? JsonObject ?: return@forEach
                val key = keyOf(keyObj)
                val prev = existing[key] as? JsonObject
                cursor += 1
                put(key, buildJsonObject {
                    prev?.forEach { (k, v) -> put(k, v) }
                    keyObj.forEach { (k, v) -> put(k, v) }
                    put("deleted", true)
                    put("event_id", cursor)
                })
            }
        }
        if (patch.isNotEmpty()) rtdbPatch("users/$ownerSeg/$bucket/$pid", patch)
        return TvFirebaseHttpResult(200, "[]")
    }

    private suspend fun handleDeleteProgressKeys(ownerSeg: String, profileIdEl: JsonElement?, keysEl: JsonElement?): TvFirebaseHttpResult {
        val pid = profileKey(profileIdEl)
        val keys = keysEl as? JsonArray ?: return TvFirebaseHttpResult(200, "[]")
        val existing = rtdbGet("users/$ownerSeg/progress/$pid") as? JsonObject ?: JsonObject(emptyMap())
        val patch = buildJsonObject {
            var cursor = currentServerNowMs()
            keys.forEach { el ->
                val pk = el.jsonPrimitive.contentOrNull ?: return@forEach
                val key = sha256Hex(pk)
                val prev = existing[key] as? JsonObject
                cursor += 1
                put(key, buildJsonObject {
                    prev?.forEach { (k, v) -> put(k, v) }
                    put("progress_key", pk)
                    put("deleted", true)
                    put("event_id", cursor)
                })
            }
        }
        if (patch.isNotEmpty()) rtdbPatch("users/$ownerSeg/progress/$pid", patch)
        return TvFirebaseHttpResult(200, "[]")
    }

    private suspend fun handleStartDeviceLogin(params: JsonObject): TvFirebaseHttpResult {
        val nonce = params["p_device_nonce"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val redirectBase = params["p_redirect_base_url"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val deviceName = params["p_device_name"]?.jsonPrimitive?.contentOrNull ?: "Android TV"
        val deviceType = params["p_device_type"]?.jsonPrimitive?.contentOrNull ?: "tv"
        val deviceCode = generateRandomHex(12)
        val userCode = generatePartyCode()
        val nowMs = currentServerNowMs()
        val expiresMs = nowMs + 10 * 60 * 1000L
        val verifyBase = redirectBase.trimEnd('/').ifBlank { DEVICE_LINK_URL }
        val verifyUrl = "$verifyBase?code=$userCode"
        val record = buildJsonObject {
            put("device_code", deviceCode)
            put("user_code", userCode)
            put("device_nonce", nonce)
            put("device_name", deviceName)
            put("device_type", deviceType)
            put("status", "pending")
            put("created_at_ms", nowMs)
            put("expires_at_ms", expiresMs)
        }
        rtdbPut("tv_logins/${sanitizeSegment(deviceCode)}", record)
        rtdbPut("tv_login_user_codes/${sanitizeSegment(userCode)}", record)

        val responseObj = buildJsonObject {
            put("device_code", deviceCode)
            put("user_code", userCode)
            put("code", userCode)
            put("web_url", verifyUrl)
            put("verification_uri", verifyBase)
            put("verification_uri_complete", verifyUrl)
            put("expires_at", currentIsoTimestamp(expiresMs))
            put("poll_interval_seconds", 3)
            put("legacy", false)
        }
        return TvFirebaseHttpResult(200, buildJsonArray { add(responseObj) }.toString())
    }

    private suspend fun handlePollTvLogin(params: JsonObject): TvFirebaseHttpResult {
        val code = params["p_code"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val record = rtdbGet("tv_logins/${sanitizeSegment(code)}") as? JsonObject
            ?: rtdbGet("tv_login_user_codes/${sanitizeSegment(code.uppercase(Locale.ROOT))}") as? JsonObject
        val expiresMs = record?.get("expires_at_ms")?.jsonPrimitive?.longOrNull ?: 0L
        val status = when {
            record == null -> "expired"
            expiresMs in 1 until currentServerNowMs() -> "expired"
            else -> record["status"]?.jsonPrimitive?.contentOrNull ?: "pending"
        }
        val row = buildJsonObject {
            put("status", status)
            if (expiresMs > 0L) put("expires_at", currentIsoTimestamp(expiresMs))
            put("poll_interval_seconds", 3)
        }
        return TvFirebaseHttpResult(200, buildJsonArray { add(row) }.toString())
    }

    private fun findPartyMemberEntry(
        members: Map<String, JsonElement>,
        deviceId: String,
        callerUserId: String?,
        allowCompanionDevice: Boolean = false,
    ): Map.Entry<String, JsonElement>? {
        val devSeg = deviceId.takeIf { it.isNotBlank() }?.let(::sanitizeSegment)
        return members.entries.firstOrNull { (_, v) ->
            val obj = v as? JsonObject ?: return@firstOrNull false
            val memberUserId = obj["user_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val userMatches = callerUserId == null || memberUserId == null || memberUserId == callerUserId
            if (!userMatches) return@firstOrNull false
            val memberDevice = obj["device_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
            if (deviceId.isNotBlank() && memberDevice == deviceId) return@firstOrNull true
            if (allowCompanionDevice && devSeg != null && callerUserId != null && memberUserId == callerUserId) {
                val companions = obj["companion_devices"] as? JsonObject
                if (companions?.get(devSeg)?.jsonPrimitive?.booleanOrNull == true) return@firstOrNull true
            }
            false
        }
    }

    private suspend fun handleWatchPartyCreate(params: JsonObject, caller: CallerSession?): TvFirebaseHttpResult {
        val callerUserId = caller?.userId?.takeIf { it.isNotBlank() }
            ?: return TvFirebaseHttpResult(200, partyErrorSnapshot("unauthorized").toString())
        val partyId = UUID.randomUUID().toString()
        val code = generatePartyCode()
        val memberId = "m_${generateRandomHex(8)}"
        val nowMs = currentServerNowMs()
        val member = buildMemberObject(memberId, params, nowMs, callerUserId)
        val partyInfo = buildJsonObject {
            put("id", partyId)
            put("code", code)
            put("host_member_id", memberId)
            put("host_user_id", callerUserId)
            put("host_only", false)
            put("max_members", 10)
            put("media", params["p_media"] ?: JsonNull)
            put("playback", params["p_playback"] ?: JsonNull)
            put("updated_at", nowMs)
        }
        val room = buildJsonObject {
            put("party", partyInfo)
            put("ended", false)
            put("members", buildJsonObject { put(memberId, member) })
            put("updated_at", nowMs)
        }
        rtdbPut("watch_party/${sanitizeSegment(partyId)}", room)
        rtdbPut("watch_party_codes/$code", buildJsonObject {
            put("partyId", partyId)
            put("updated_at", nowMs)
        })
        return TvFirebaseHttpResult(200, buildPartySnapshot(room, memberId, nowMs).toString())
    }

    private suspend fun handleWatchPartyJoin(params: JsonObject, caller: CallerSession?): TvFirebaseHttpResult {
        val callerUserId = caller?.userId?.takeIf { it.isNotBlank() }
            ?: return TvFirebaseHttpResult(200, partyErrorSnapshot("unauthorized").toString())
        val rawCode = params["p_code"]?.jsonPrimitive?.contentOrNull.orEmpty().uppercase(Locale.ROOT).filter { it.isLetterOrDigit() }
        val codeEntry = rtdbGet("watch_party_codes/$rawCode") as? JsonObject
            ?: return TvFirebaseHttpResult(200, partyErrorSnapshot("party_not_found").toString())
        val partyId = codeEntry["partyId"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val room = rtdbGet("watch_party/${sanitizeSegment(partyId)}") as? JsonObject
            ?: return TvFirebaseHttpResult(200, partyErrorSnapshot("party_not_found").toString())
        if (room["ended"]?.jsonPrimitive?.booleanOrNull == true) {
            return TvFirebaseHttpResult(200, partyErrorSnapshot("party_ended").toString())
        }
        val nowMs = currentServerNowMs()
        val deviceId = params["p_device_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val existingMembers = (room["members"] as? JsonObject).orEmpty()
        val existingEntry = findPartyMemberEntry(existingMembers, deviceId, callerUserId)
        val existingMemberId = existingEntry?.key
        val maxMembers = (room["party"] as? JsonObject)?.get("max_members")?.jsonPrimitive?.intOrNull ?: 10
        if (existingMemberId == null && existingMembers.size >= maxMembers) {
            return TvFirebaseHttpResult(200, partyErrorSnapshot("party_full").toString())
        }
        val memberId = existingMemberId ?: "m_${generateRandomHex(8)}"
        val existingPresence = (existingEntry?.value as? JsonObject)?.get("presence")
        val memberObj = buildMemberObject(memberId, params, nowMs, callerUserId, existingPresence)
        rtdbPut("watch_party/${sanitizeSegment(partyId)}/members/${sanitizeSegment(memberId)}", memberObj)
        val refreshed = rtdbGet("watch_party/${sanitizeSegment(partyId)}") as? JsonObject ?: room
        return TvFirebaseHttpResult(200, buildPartySnapshot(refreshed, memberId, nowMs).toString())
    }

    private suspend fun handleWatchPartyLinkProfile(params: JsonObject, caller: CallerSession?): TvFirebaseHttpResult {
        val callerUserId = caller?.userId?.takeIf { it.isNotBlank() }
            ?: return TvFirebaseHttpResult(200, partyErrorSnapshot("party_not_found").toString())
        val memberId = params["p_member_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val deviceId = params["p_device_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val profileIndex = params["p_profile_index"]?.jsonPrimitive?.intOrNull ?: 1
        val allParties = rtdbGet("watch_party") as? JsonObject ?: return TvFirebaseHttpResult(200, partyErrorSnapshot("party_not_found").toString())
        for ((partyId, roomEl) in allParties) {
            val room = roomEl as? JsonObject ?: continue
            if (room["ended"]?.jsonPrimitive?.booleanOrNull == true) continue
            val members = (room["members"] as? JsonObject) ?: continue
            val matchedEntry = members.entries.firstOrNull { (id, v) ->
                val obj = v as? JsonObject ?: return@firstOrNull false
                val ownerUserId = obj["user_id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                if (ownerUserId != callerUserId) return@firstOrNull false
                if (memberId != null) {
                    id == memberId
                } else {
                    val memberProfileIdx = obj["profile_index"]?.jsonPrimitive?.intOrNull
                    val memberDeviceId = obj["device_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    memberProfileIdx == profileIndex && (deviceId.isBlank() || memberDeviceId != deviceId)
                }
            } ?: continue
            if (deviceId.isNotBlank()) {
                runCatching {
                    rtdbPut(
                        "watch_party/${sanitizeSegment(partyId)}/members/${sanitizeSegment(matchedEntry.key)}/companion_devices/${sanitizeSegment(deviceId)}",
                        JsonPrimitive(true)
                    )
                }
            }
            return TvFirebaseHttpResult(200, buildPartySnapshot(room, matchedEntry.key, currentServerNowMs()).toString())
        }
        return TvFirebaseHttpResult(200, partyErrorSnapshot("party_not_found").toString())
    }

    private suspend fun handleWatchPartyPreview(params: JsonObject): TvFirebaseHttpResult {
        val rawCode = params["p_code"]?.jsonPrimitive?.contentOrNull.orEmpty().uppercase(Locale.ROOT).filter { it.isLetterOrDigit() }
        val codeEntry = rtdbGet("watch_party_codes/$rawCode") as? JsonObject
            ?: return TvFirebaseHttpResult(200, buildJsonObject { put("error", "party_not_found") }.toString())
        val partyId = codeEntry["partyId"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val room = rtdbGet("watch_party/${sanitizeSegment(partyId)}") as? JsonObject
            ?: return TvFirebaseHttpResult(200, buildJsonObject { put("error", "party_not_found") }.toString())
        if (room["ended"]?.jsonPrimitive?.booleanOrNull == true) {
            return TvFirebaseHttpResult(200, buildJsonObject { put("error", "party_ended") }.toString())
        }
        val party = room["party"] as? JsonObject ?: JsonObject(emptyMap())
        val membersMap = room["members"] as? JsonObject ?: JsonObject(emptyMap())
        val hostId = party["host_member_id"]?.jsonPrimitive?.contentOrNull
        val hostObj = hostId?.let { membersMap[it] as? JsonObject }
        return TvFirebaseHttpResult(
            200,
            buildJsonObject {
                put("media", party["media"] ?: JsonNull)
                hostObj?.let { put("host", sanitizePartyMember(it)) }
                put("members", membersMap.size)
                put("max_members", party["max_members"]?.jsonPrimitive?.intOrNull ?: 10)
            }.toString()
        )
    }

    private suspend fun handleWatchPartyHeartbeat(params: JsonObject, caller: CallerSession?): TvFirebaseHttpResult {
        val partyId = params["p_party_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val deviceId = params["p_device_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val callerUserId = caller?.userId?.takeIf { it.isNotBlank() }
        val pid = sanitizeSegment(partyId)
        val room = rtdbGet("watch_party/$pid") as? JsonObject
            ?: return TvFirebaseHttpResult(200, partyErrorSnapshot("party_ended").toString())
        if (room["ended"]?.jsonPrimitive?.booleanOrNull == true) {
            return TvFirebaseHttpResult(200, partyErrorSnapshot("party_ended").toString())
        }
        val members = (room["members"] as? JsonObject).orEmpty()
        val memberEntry = findPartyMemberEntry(members, deviceId, callerUserId)
            ?: return TvFirebaseHttpResult(200, partyErrorSnapshot("not_member").toString())
        val nowMs = currentServerNowMs()
        rtdbPatch("watch_party/$pid/members/${sanitizeSegment(memberEntry.key)}", buildJsonObject { put("last_seen", nowMs) })
        return TvFirebaseHttpResult(200, buildPartySnapshot(room, memberEntry.key, nowMs).toString())
    }

    private suspend fun handleWatchPartyUpdate(params: JsonObject, caller: CallerSession?): TvFirebaseHttpResult {
        val partyId = params["p_party_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val deviceId = params["p_device_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val callerUserId = caller?.userId?.takeIf { it.isNotBlank() }
        val pid = sanitizeSegment(partyId)
        val room = rtdbGet("watch_party/$pid") as? JsonObject
            ?: return TvFirebaseHttpResult(200, partyErrorSnapshot("party_ended").toString())
        if (room["ended"]?.jsonPrimitive?.booleanOrNull == true) {
            return TvFirebaseHttpResult(200, partyErrorSnapshot("party_ended").toString())
        }
        val members = (room["members"] as? JsonObject).orEmpty()
        val callerEntry = findPartyMemberEntry(members, deviceId, callerUserId)
            ?: return TvFirebaseHttpResult(200, partyErrorSnapshot("not_member").toString())
        val partyObj = room["party"] as? JsonObject
        val hostId = partyObj?.get("host_member_id")?.jsonPrimitive?.contentOrNull
        val isHost = callerEntry.key == hostId
        val hostOnly = partyObj?.get("host_only")?.jsonPrimitive?.booleanOrNull == true
        val nowMs = currentServerNowMs()
        val patchObj = buildJsonObject {
            if (isHost) {
                params["p_media"]?.takeIf { it !is JsonNull }?.let { put("media", it) }
            }
            if (!hostOnly || isHost) {
                params["p_playback"]?.takeIf { it !is JsonNull }?.let { put("playback", it) }
            }
            put("updated_at", nowMs)
        }
        if (patchObj.size > 1) rtdbPatch("watch_party/$pid/party", patchObj)
        val refreshed = rtdbGet("watch_party/$pid") as? JsonObject ?: room
        val memberId = findPartyMemberEntry((refreshed["members"] as? JsonObject).orEmpty(), deviceId, callerUserId)?.key
        return TvFirebaseHttpResult(200, buildPartySnapshot(refreshed, memberId, nowMs).toString())
    }

    private suspend fun handleWatchPartyLeave(params: JsonObject, caller: CallerSession?): TvFirebaseHttpResult {
        val partyId = params["p_party_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val deviceId = params["p_device_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val callerUserId = caller?.userId?.takeIf { it.isNotBlank() }
        val pid = sanitizeSegment(partyId)
        val room = rtdbGet("watch_party/$pid") as? JsonObject
            ?: return TvFirebaseHttpResult(200, buildJsonObject { put("ok", true) }.toString())
        val members = (room["members"] as? JsonObject).orEmpty()
        val leavingId = findPartyMemberEntry(members, deviceId, callerUserId)?.key
        if (leavingId != null) {
            rtdbDelete("watch_party/$pid/members/${sanitizeSegment(leavingId)}")
            val partyObj = room["party"] as? JsonObject
            val hostId = partyObj?.get("host_member_id")?.jsonPrimitive?.contentOrNull
            if (hostId == leavingId) {
                val nextHost = members.keys.firstOrNull { it != leavingId }
                if (nextHost != null) {
                    rtdbPatch("watch_party/$pid/party", buildJsonObject { put("host_member_id", nextHost) })
                } else {
                    rtdbPatch("watch_party/$pid", buildJsonObject { put("ended", true) })
                    val code = partyObj["code"]?.jsonPrimitive?.contentOrNull
                    if (!code.isNullOrBlank()) rtdbDelete("watch_party_codes/${sanitizeSegment(code)}")
                }
            }
        }
        return TvFirebaseHttpResult(200, buildJsonObject { put("ok", true) }.toString())
    }

    private suspend fun handleWatchPartyEnd(params: JsonObject, caller: CallerSession?): TvFirebaseHttpResult {
        val partyId = params["p_party_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val deviceId = params["p_device_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val callerUserId = caller?.userId?.takeIf { it.isNotBlank() }
        val pid = sanitizeSegment(partyId)
        val room = rtdbGet("watch_party/$pid") as? JsonObject
            ?: return TvFirebaseHttpResult(200, buildJsonObject { put("ok", true) }.toString())
        val partyObj = room["party"] as? JsonObject
        val hostId = partyObj?.get("host_member_id")?.jsonPrimitive?.contentOrNull
        val members = (room["members"] as? JsonObject).orEmpty()
        val callerEntry = findPartyMemberEntry(members, deviceId, callerUserId)
        if (callerEntry?.key != hostId) {
            return TvFirebaseHttpResult(200, partyErrorSnapshot("not_host").toString())
        }
        val code = partyObj?.get("code")?.jsonPrimitive?.contentOrNull
        rtdbPatch("watch_party/$pid", buildJsonObject { put("ended", true); put("updated_at", currentServerNowMs()) })
        if (!code.isNullOrBlank()) rtdbDelete("watch_party_codes/${sanitizeSegment(code)}")
        return TvFirebaseHttpResult(200, buildJsonObject { put("ok", true) }.toString())
    }

    private suspend fun handleWatchPartyHostOnly(params: JsonObject, caller: CallerSession?): TvFirebaseHttpResult {
        val partyId = params["p_party_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val deviceId = params["p_device_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val callerUserId = caller?.userId?.takeIf { it.isNotBlank() }
        val hostOnly = params["p_host_only"]?.jsonPrimitive?.booleanOrNull ?: false
        val pid = sanitizeSegment(partyId)
        val room = rtdbGet("watch_party/$pid") as? JsonObject
            ?: return TvFirebaseHttpResult(200, partyErrorSnapshot("party_ended").toString())
        val members = (room["members"] as? JsonObject).orEmpty()
        val callerEntry = findPartyMemberEntry(members, deviceId, callerUserId)
            ?: return TvFirebaseHttpResult(200, partyErrorSnapshot("not_member").toString())
        val hostId = (room["party"] as? JsonObject)?.get("host_member_id")?.jsonPrimitive?.contentOrNull
        if (callerEntry.key != hostId) {
            return TvFirebaseHttpResult(200, partyErrorSnapshot("not_host").toString())
        }
        rtdbPatch("watch_party/$pid/party", buildJsonObject { put("host_only", hostOnly); put("updated_at", currentServerNowMs()) })
        val refreshed = rtdbGet("watch_party/$pid") as? JsonObject ?: return TvFirebaseHttpResult(200, partyErrorSnapshot("party_ended").toString())
        return TvFirebaseHttpResult(200, buildPartySnapshot(refreshed, callerEntry.key, currentServerNowMs()).toString())
    }

    private suspend fun handleWatchPartyRemoveMember(params: JsonObject, caller: CallerSession?): TvFirebaseHttpResult {
        val partyId = params["p_party_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val deviceId = params["p_device_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val callerUserId = caller?.userId?.takeIf { it.isNotBlank() }
        val targetMemberId = params["p_member_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val pid = sanitizeSegment(partyId)
        val room = rtdbGet("watch_party/$pid") as? JsonObject
            ?: return TvFirebaseHttpResult(200, partyErrorSnapshot("party_ended").toString())
        val members = (room["members"] as? JsonObject).orEmpty()
        val callerEntry = findPartyMemberEntry(members, deviceId, callerUserId)
            ?: return TvFirebaseHttpResult(200, partyErrorSnapshot("not_member").toString())
        val hostId = (room["party"] as? JsonObject)?.get("host_member_id")?.jsonPrimitive?.contentOrNull
        if (callerEntry.key != hostId) {
            return TvFirebaseHttpResult(200, partyErrorSnapshot("not_host").toString())
        }
        if (targetMemberId.isNotBlank() && targetMemberId != hostId) {
            rtdbDelete("watch_party/$pid/members/${sanitizeSegment(targetMemberId)}")
        }
        val refreshed = rtdbGet("watch_party/$pid") as? JsonObject ?: return TvFirebaseHttpResult(200, partyErrorSnapshot("party_ended").toString())
        return TvFirebaseHttpResult(200, buildPartySnapshot(refreshed, callerEntry.key, currentServerNowMs()).toString())
    }

    private suspend fun handleWatchPartySendMessage(params: JsonObject, caller: CallerSession?): TvFirebaseHttpResult {
        val partyId = params["p_party_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val deviceId = params["p_device_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val callerUserId = caller?.userId?.takeIf { it.isNotBlank() }
        val body = params["p_body"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val clientId = params["p_client_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val pid = sanitizeSegment(partyId)
        val room = rtdbGet("watch_party/$pid") as? JsonObject
            ?: return TvFirebaseHttpResult(200, buildJsonObject { put("error", "party_ended") }.toString())
        val members = (room["members"] as? JsonObject).orEmpty()
        val memberEntry = findPartyMemberEntry(members, deviceId, callerUserId, allowCompanionDevice = true)
            ?: return TvFirebaseHttpResult(200, buildJsonObject { put("error", "not_member") }.toString())
        val memberObj = memberEntry.value as? JsonObject ?: JsonObject(emptyMap())
        val nowMs = currentServerNowMs()
        val msgId = nowMs * 100L + random.nextInt(90) + 10
        val messageObj = buildJsonObject {
            put("id", msgId)
            put("member_id", memberEntry.key)
            put("name", memberObj["display_name"]?.jsonPrimitive?.contentOrNull ?: "Guest")
            put("avatar_url", memberObj["avatar_url"] ?: JsonNull)
            put("avatar_color", memberObj["avatar_color"] ?: JsonNull)
            put("body", body)
            put("client_id", clientId)
            put("sent_at", nowMs)
            put("mine", false)
        }
        rtdbPut("watch_party/$pid/messages/$msgId", messageObj)
        return TvFirebaseHttpResult(
            200,
            buildJsonObject {
                put("message", buildJsonObject { messageObj.forEach { (k, v) -> put(k, v) }; put("mine", true) })
            }.toString()
        )
    }

    private suspend fun handleWatchPartyListMessages(params: JsonObject, caller: CallerSession?): TvFirebaseHttpResult {
        val partyId = params["p_party_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val deviceId = params["p_device_id"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val callerUserId = caller?.userId?.takeIf { it.isNotBlank() }
        val after = params["p_after"]?.jsonPrimitive?.longOrNull ?: 0L
        val pid = sanitizeSegment(partyId)
        val room = rtdbGet("watch_party/$pid") as? JsonObject
            ?: return TvFirebaseHttpResult(200, buildJsonObject { put("messages", JsonArray(emptyList())) }.toString())
        val members = (room["members"] as? JsonObject).orEmpty()
        val selfMemberId = findPartyMemberEntry(members, deviceId, callerUserId, allowCompanionDevice = true)?.key
        val messagesMap = (room["messages"] as? JsonObject).orEmpty()
        val items = messagesMap.values
            .mapNotNull { it as? JsonObject }
            .filter { (it["id"]?.jsonPrimitive?.longOrNull ?: 0L) > after }
            .sortedBy { it["id"]?.jsonPrimitive?.longOrNull ?: 0L }
            .map { msg ->
                val mine = selfMemberId != null && msg["member_id"]?.jsonPrimitive?.contentOrNull == selfMemberId
                buildJsonObject { msg.forEach { (k, v) -> put(k, v) }; put("mine", mine) }
            }
        return TvFirebaseHttpResult(200, buildJsonObject { put("messages", JsonArray(items)) }.toString())
    }

    private fun buildMemberObject(
        memberId: String,
        params: JsonObject,
        nowMs: Long,
        userId: String,
        existingPresence: JsonElement? = null
    ): JsonObject =
        buildJsonObject {
            put("id", memberId)
            put("user_id", userId)
            put("device_id", params["p_device_id"]?.jsonPrimitive?.contentOrNull.orEmpty())
            put("display_name", params["p_display_name"]?.jsonPrimitive?.contentOrNull ?: "User")
            put("avatar_url", params["p_avatar_url"] ?: JsonNull)
            put("avatar_color", params["p_avatar_color"] ?: JsonNull)
            params["p_profile_index"]?.let { put("profile_index", it) }
            if (existingPresence != null && existingPresence !is JsonNull) {
                put("presence", existingPresence)
            }
            put("last_seen", nowMs)
        }

    private fun sanitizePartyMember(memberObj: JsonObject): JsonObject =
        buildJsonObject {
            put("id", memberObj["id"] ?: JsonPrimitive(""))
            put("display_name", memberObj["display_name"] ?: JsonPrimitive("User"))
            put("avatar_url", memberObj["avatar_url"] ?: JsonNull)
            put("avatar_color", memberObj["avatar_color"] ?: JsonNull)
        }

    private fun buildPartySnapshot(room: JsonObject, memberId: String?, nowMs: Long): JsonObject {
        val party = room["party"] as? JsonObject
        val membersMap = room["members"] as? JsonObject ?: JsonObject(emptyMap())
        val membersList = buildJsonArray {
            membersMap.values.mapNotNull { it as? JsonObject }.forEach { add(sanitizePartyMember(it)) }
        }
        return buildJsonObject {
            put("party", party ?: JsonNull)
            put("members", membersList)
            if (memberId != null) put("member_id", memberId)
            put("server_time_ms", nowMs)
            put("ok", true)
        }
    }

    private fun partyErrorSnapshot(errorCode: String): JsonObject = buildJsonObject { put("error", errorCode) }

    private data class CallerSession(val userId: String, val email: String, val idToken: String? = null)

    private fun resolveCallerSession(headers: Map<String, String>): CallerSession? {
        val authHeader = headers.entries.firstOrNull { it.key.equals("authorization", ignoreCase = true) }?.value.orEmpty()
        val token = authHeader.removePrefix("Bearer ").removePrefix("bearer ").trim()
        if (token.count { it == '.' } == 2) {
            val payloadSeg = token.substringAfter('.').substringBefore('.')
            val claimsText = runCatching {
                String(Base64.decode(payloadSeg, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
            }.getOrNull()
            val claims = claimsText?.let { runCatching { json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
            val sub = claims?.get("sub")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            val email = claims?.get("email")?.jsonPrimitive?.contentOrNull.orEmpty()
            if (sub != null) return CallerSession(userId = sub, email = email, idToken = token)
        }
        val uid = activeSessionUserId
        if (!uid.isNullOrBlank()) return CallerSession(userId = uid, email = activeSessionEmail.orEmpty())
        return null
    }

    private fun buildUserJson(userId: String, email: String): JsonObject {
        val iso = currentIsoTimestamp()
        return buildJsonObject {
            put("id", userId)
            put("aud", "authenticated")
            put("role", "authenticated")
            put("email", email)
            put("email_confirmed_at", iso)
            put("confirmed_at", iso)
            put("created_at", iso)
            put("updated_at", iso)
            put("app_metadata", buildJsonObject {
                put("provider", "email")
                put("providers", buildJsonArray { add(JsonPrimitive("email")) })
            })
            put("user_metadata", buildJsonObject { put("email", email) })
            put("identities", JsonArray(emptyList()))
        }
    }

    private fun buildSessionResponse(
        userId: String,
        email: String,
        refreshToken: String,
        nowMs: Long,
        accessToken: String? = null,
        expiresInSeconds: Long = 3600L
    ): JsonObject {
        val iat = (nowMs / 1000L).coerceAtLeast(1L)
        val expiresIn = expiresInSeconds.coerceAtLeast(60L)
        val jwt = accessToken?.takeIf { it.isNotBlank() } ?: buildSupabaseJwt(userId, email, iat, iat + expiresIn)
        return buildJsonObject {
            put("access_token", jwt)
            put("token_type", "bearer")
            put("expires_in", expiresIn)
            put("expires_at", iat + expiresIn)
            put("refresh_token", refreshToken)
            put("user", buildUserJson(userId, email))
        }
    }

    private fun buildSupabaseJwt(userId: String, email: String, iat: Long, exp: Long): String {
        val header = base64UrlEncode("""{"alg":"HS256","typ":"JWT"}""".encodeToByteArray())
        val claims = buildJsonObject {
            put("sub", userId)
            put("email", email)
            put("aud", "authenticated")
            put("role", "authenticated")
            put("iat", iat)
            put("exp", exp)
        }.toString()
        val payload = base64UrlEncode(claims.encodeToByteArray())
        val sig = sha256Hex("$header.$payload").take(32)
        return "$header.$payload.${base64UrlEncode(sig.encodeToByteArray())}"
    }

    private fun defaultProfileJson(userId: String, isoNow: String): JsonObject =
        buildJsonObject {
            put("id", "${sanitizeSegment(userId)}_1")
            put("user_id", userId)
            put("profile_index", 1)
            put("name", "Default")
            put("avatar_color_hex", "#1E88E5")
            put("uses_primary_addons", false)
            put("uses_primary_plugins", false)
            put("pin_enabled", false)
            put("created_at", isoNow)
            put("updated_at", isoNow)
        }

    private fun authError(message: String, code: String): String =
        buildJsonObject {
            put("error", code); put("error_code", code); put("error_description", message); put("msg", message); put("message", message)
        }.toString()

    private fun jsonError(message: String, code: String = "P0001"): String =
        buildJsonObject { put("code", code); put("message", message); put("details", message) }.toString()

    private fun parsePathAndQuery(fullUrl: String): Pair<String, Map<String, String>> {
        val qIdx = fullUrl.indexOf('?')
        val withoutQuery = if (qIdx >= 0) fullUrl.substring(0, qIdx) else fullUrl
        val queryString = if (qIdx >= 0) fullUrl.substring(qIdx + 1) else ""
        val pathOnly = withoutQuery.substringAfter("://", withoutQuery).let { afterProto ->
            val slash = afterProto.indexOf('/')
            if (slash >= 0) afterProto.substring(slash) else "/"
        }
        val params = linkedMapOf<String, String>()
        if (queryString.isNotEmpty()) {
            queryString.split('&').forEach { part ->
                val eq = part.indexOf('=')
                if (eq > 0) {
                    val k = part.substring(0, eq)
                    val v = runCatching { URLDecoder.decode(part.substring(eq + 1), "UTF-8") }.getOrDefault(part.substring(eq + 1))
                    params[k] = v
                }
            }
        }
        return pathOnly to params
    }

    private fun extractEqParam(raw: String?): String? = raw?.removePrefix("eq.")?.trim()?.takeIf { it.isNotEmpty() }
    private fun profileKey(el: JsonElement?): String = (el?.jsonPrimitive?.intOrNull ?: 1).coerceAtLeast(1).toString()
    private fun watchedKey(contentId: String, season: Int?, episode: Int?): String = sha256Hex("$contentId:${season ?: ""}:${episode ?: ""}")
    private fun sanitizeSegment(raw: String): String = raw.trim().replace(Regex("[^A-Za-z0-9_-]"), "_").ifEmpty { "default" }

    private fun currentIsoTimestamp(ms: Long = currentServerNowMs()): String {
        val sdf = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        sdf.timeZone = TimeZone.getTimeZone("UTC")
        return sdf.format(Date(ms))
    }

    private fun generatePartyCode(): String {
        val alphabet = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
        return buildString(6) { repeat(6) { append(alphabet[random.nextInt(alphabet.length)]) } }
    }

    private fun generateRandomHex(bytes: Int): String {
        val buf = ByteArray(bytes)
        random.nextBytes(buf)
        return buf.joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) }
    }

    fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { b -> ((b.toInt() and 0xff) + 0x100).toString(16).substring(1) }
    }

    private fun base64UrlEncode(data: ByteArray): String =
        Base64.encodeToString(data, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
}

internal object TvSupportPopupController {
    private const val PREFS_NAME = "ayushflix_support_popup"
    private const val KEY_LAUNCH_COUNT = "launch_count"
    private const val KEY_DONOR_SUPPRESSED = "donor_suppressed"

    private val _visible = MutableStateFlow(false)
    val visible: StateFlow<Boolean> = _visible.asStateFlow()

    @Volatile
    private var checkedThisProcess = false

    suspend fun evaluateOnAppLaunch(
        context: Context,
        deviceId: String?,
        userId: String?,
        email: String?
    ) {
        if (checkedThisProcess) return
        checkedThisProcess = true

        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val launchCount = prefs.getInt(KEY_LAUNCH_COUNT, 0) + 1
        prefs.edit().putInt(KEY_LAUNCH_COUNT, launchCount).apply()

        if (launchCount < 4 || launchCount % 4 != 0) return

        val suppressedRemote = TvFirebaseBackend.isSupporterSuppressed(
            listOfNotNull(deviceId, userId, email)
        )
        if (suppressedRemote) {
            prefs.edit().putBoolean(KEY_DONOR_SUPPRESSED, true).apply()
            return
        }
        if (prefs.getBoolean(KEY_DONOR_SUPPRESSED, false)) return

        _visible.value = true
    }

    fun dismiss() {
        _visible.value = false
    }
}
