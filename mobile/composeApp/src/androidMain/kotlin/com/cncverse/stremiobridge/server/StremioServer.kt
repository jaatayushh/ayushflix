package com.cncverse.stremiobridge.server

import com.cncverse.stremiobridge.model.*
import com.cncverse.stremiobridge.state.ServerState
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.cio.*
import io.ktor.server.engine.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.plugins.cors.routing.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.net.BindException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URLDecoder
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

private val serverJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    explicitNulls = false
}

private val httpClient by lazy {
    HttpClient(io.ktor.client.engine.cio.CIO) {
        install(io.ktor.client.plugins.contentnegotiation.ContentNegotiation) {
            json(serverJson)
        }
        try {
            install(io.ktor.client.plugins.HttpTimeout) {
                requestTimeoutMillis = 15_000
                connectTimeoutMillis = 8_000
                socketTimeoutMillis = 12_000
            }
        } catch (_: Throwable) {}
    }
}

/**
 * Manages the embedded Ktor HTTP server exposing the Stremio addon protocol for Nuvio Mobile.
 */
object StremioServer {

    private var engine: EmbeddedServer<*, *>? = null
    private var activePort: Int = 8085
    val isRunning: Boolean get() = engine != null

    val loadedApis: MutableList<MainApiWrapper> = CopyOnWriteArrayList()

    val disabledPlugins: MutableSet<String> = ConcurrentHashMap.newKeySet()
    private var disabledPluginsFile: File? = null

    private val sectionsCache = ConcurrentHashMap<String, List<String>>()

    private const val TMDB_API_KEY = "1865f43a0549ca50d341dd9ab8b29f49"
    private val TMDB_HOSTS = listOf(
        "https://api.tmdb.org/3",
        "https://api.themoviedb.org/3",
    )
    private const val TMDB_TIMEOUT_MS = 8_000L
    private const val PROVIDER_CATALOG_TIMEOUT_MS = 14_000L
    private const val PROVIDER_STREAM_TIMEOUT_MS = 18_000L

    private val genericMediaCache: MutableMap<String, Pair<String, Int?>> = Collections.synchronizedMap(
        object : LinkedHashMap<String, Pair<String, Int?>>(512, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<String, Int?>>?): Boolean =
                size > 2_000
        }
    )

    private val metaTitles: MutableMap<String, String> = Collections.synchronizedMap(
        object : LinkedHashMap<String, String>(512, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?): Boolean =
                size > 5_000
        }
    )

    fun clearCaches() {
        sectionsCache.clear()
    }

    private fun loadDisabledPlugins() {
        val file = disabledPluginsFile ?: return
        if (file.exists()) {
            try {
                val json = file.readText()
                disabledPlugins.clear()
                disabledPlugins.addAll(serverJson.decodeFromString<Set<String>>(json))
            } catch (e: Exception) {
                ServerState.warn("Failed to load disabled plugins: ${e.message}")
            }
        }
    }

    private fun saveDisabledPlugins() {
        val file = disabledPluginsFile ?: return
        try {
            val snapshot = disabledPlugins.toSet()
            file.writeText(serverJson.encodeToString(snapshot))
        } catch (e: Exception) {
            ServerState.warn("Failed to save disabled plugins: ${e.message}")
        }
    }

    fun isApiEnabled(api: MainApiWrapper): Boolean {
        if (disabledPlugins.contains(api.internalName)) return false
        if (disabledPlugins.contains(api.pluginInternalName)) return false
        return true
    }

    fun isPluginEnabled(id: String): Boolean {
        val api = loadedApis.firstOrNull { it.internalName == id }
        return if (api != null) isApiEnabled(api) else !disabledPlugins.contains(id)
    }

    fun togglePlugin(id: String, enable: Boolean? = null) {
        val api = loadedApis.firstOrNull { it.internalName == id }
        val shouldEnable = enable ?: !isPluginEnabled(id)

        if (api != null && api.pluginInternalName != api.internalName && shouldEnable && disabledPlugins.contains(api.pluginInternalName)) {
            // Expanding a parent plugin-level block so only other siblings remain disabled.
            disabledPlugins.remove(api.pluginInternalName)
            loadedApis
                .filter { it.pluginInternalName == api.pluginInternalName && it.internalName != api.internalName }
                .forEach { disabledPlugins.add(it.internalName) }
        }

        if (shouldEnable) {
            disabledPlugins.remove(id)
        } else {
            disabledPlugins.add(id)
        }
        saveDisabledPlugins()
    }

    private fun isPortAvailable(port: Int): Boolean {
        return try {
            ServerSocket().use { socket ->
                socket.reuseAddress = true
                socket.bind(InetSocketAddress("127.0.0.1", port))
                true
            }
        } catch (_: Throwable) {
            try {
                ServerSocket().use { socket ->
                    socket.reuseAddress = true
                    socket.bind(InetSocketAddress(port))
                    true
                }
            } catch (_: Throwable) {
                false
            }
        }
    }

    private suspend fun findAvailablePort(defaultPort: Int): Int {
        for (attempt in 1..3) {
            if (isPortAvailable(defaultPort)) return defaultPort
            if (attempt < 3) delay(250)
        }
        for (port in (defaultPort + 1)..(defaultPort + 50)) {
            if (isPortAvailable(port)) {
                ServerState.info("Port $defaultPort is in use, falling back to port $port")
                return port
            }
        }
        try {
            ServerSocket(0).use { socket ->
                return socket.localPort
            }
        } catch (_: Throwable) {}
        throw BindException("No available ports found between $defaultPort and ${defaultPort + 50}")
    }

    suspend fun start(port: Int = 8085, cacheDir: String? = null): Int {
        if (engine != null) return activePort
        if (cacheDir != null) {
            disabledPluginsFile = File(cacheDir, "disabled_plugins.json")
            loadDisabledPlugins()
        }
        val targetPort = findAvailablePort(port)
        activePort = targetPort
        engine = embeddedServer(CIO, port = targetPort, host = "0.0.0.0") {
            setupPlugins()
            setupRoutes()
        }.start(wait = false)
        ServerState.serverPort = targetPort
        ServerState.info("Stremio server started on port $targetPort")
        return targetPort
    }

    fun stop() {
        engine?.stop(0, 500)
        engine = null
        ServerState.info("Stremio server stopped")
    }

    private fun Application.setupPlugins() {
        install(ContentNegotiation) { json(serverJson) }
        intercept(ApplicationCallPipeline.Call) {
            call.response.header("Access-Control-Allow-Origin", "*")
            call.response.header("Access-Control-Allow-Headers", "*")
            call.response.header("Cache-Control", "no-store, no-cache, must-revalidate")
            if (call.request.httpMethod == HttpMethod.Options) {
                call.respond(HttpStatusCode.OK)
                return@intercept
            }
        }
    }

    private fun Application.setupRoutes() {
        setupMpdProxyRoutes()
        routing {
            get("/") {
                call.respondText(buildStatusHtml(), ContentType.Text.Html)
            }

            get("/api/toggle-plugin") {
                val id = call.request.queryParameters["id"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                togglePlugin(id)
                call.respondRedirect("/")
            }

            get("/manifest.json") {
                call.respond(buildManifest())
            }

            get("/catalog/{path...}") {
                val pathSegments = call.parameters.getAll("path") ?: emptyList()
                if (pathSegments.size < 2) return@get call.respond(HttpStatusCode.BadRequest)

                val type = pathSegments[0]
                if (pathSegments.size == 2) {
                    val idWithExt = pathSegments[1]
                    if (!idWithExt.endsWith(".json")) return@get call.respond(HttpStatusCode.NotFound)
                    val id = idWithExt.removeSuffix(".json")
                    val search = call.request.queryParameters["search"]?.let(::safeUrlDecode)
                    val skip = call.request.queryParameters["skip"]?.toIntOrNull() ?: 0
                    val metas = withContext(Dispatchers.IO) { buildCatalog(type, id, search, skip, null) }
                    call.respond(StremioCatalogResponse(metas))
                } else if (pathSegments.size == 3) {
                    val id = pathSegments[1]
                    val extraWithExt = pathSegments[2]
                    if (!extraWithExt.endsWith(".json")) return@get call.respond(HttpStatusCode.NotFound)
                    val extraStr = extraWithExt.removeSuffix(".json")
                    val parsedExtra = parseQueryString(extraStr)
                    val search = (parsedExtra["search"] ?: call.request.queryParameters["search"])?.let(::safeUrlDecode)
                    val skip = (parsedExtra["skip"] ?: call.request.queryParameters["skip"])?.toIntOrNull() ?: 0
                    val genre = parsedExtra["genre"]?.let(::safeUrlDecode)
                    val metas = withContext(Dispatchers.IO) { buildCatalog(type, id, search, skip, genre) }
                    call.respond(StremioCatalogResponse(metas))
                } else {
                    call.respond(HttpStatusCode.BadRequest)
                }
            }

            get("/meta/{type}/{id}.json") {
                val type = call.parameters["type"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                val id = call.parameters["id"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                val meta = withContext(Dispatchers.IO) { buildMeta(type, id) }
                if (meta != null) call.respond(StremioMetaResponse(meta))
                else call.respond(HttpStatusCode.NotFound)
            }

            get("/stream/{type}/{id}.json") {
                val type = call.parameters["type"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                val id = call.parameters["id"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                val streams = withContext(Dispatchers.IO) { buildStreams(type, id) }
                call.respond(StremioStreamResponse(streams))
            }

            get("/subtitles/{type}/{id}.json") {
                val type = call.parameters["type"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                val id = call.parameters["id"] ?: return@get call.respond(HttpStatusCode.BadRequest)
                val streams = withContext(Dispatchers.IO) { buildStreams(type, id) }
                val subtitles = streams.flatMap { it.subtitles ?: emptyList() }.distinctBy { it.id }
                call.respond(StremioSubtitleResponse(subtitles))
            }
        }
    }

    private fun safeUrlDecode(raw: String): String =
        runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)

    private fun catalogIdSlug(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9_-]"), "_")

    // ── Manifest Builder ─────────────────────────────────────────────────────

    private suspend fun buildManifest(): StremioManifest {
        val activeApis = loadedApis.filter { isApiEnabled(it) }
        val types = listOf("movie", "series", "other", "tv")

        val unifiedCatalogs = if (activeApis.isEmpty()) {
            emptyList()
        } else {
            listOf(
                StremioCatalogDef(
                    type = "movie",
                    id = "cnc_verse_unified_movie",
                    name = "CNCVerse Search & Movies",
                    extra = listOf(ExtraEntry("search"), ExtraEntry("skip")),
                ),
                StremioCatalogDef(
                    type = "series",
                    id = "cnc_verse_unified_series",
                    name = "CNCVerse Search & Series",
                    extra = listOf(ExtraEntry("search"), ExtraEntry("skip")),
                ),
            )
        }

        // Pre-resolve sections in parallel cleanly with short cap so /manifest.json stays snappy
        val sectionsMap: Map<String, List<String>> = coroutineScope {
            activeApis.map { api ->
                async(Dispatchers.IO) {
                    val cached = sectionsCache[api.internalName]
                    if (cached != null) {
                        api.internalName to cached
                    } else {
                        val fetched = withTimeoutOrNull(3_500L) {
                            runCatching { api.getMainPageSections() }.getOrDefault(emptyList())
                        } ?: emptyList()
                        if (fetched.isNotEmpty()) {
                            sectionsCache[api.internalName] = fetched
                        }
                        api.internalName to fetched
                    }
                }
            }.awaitAll().toMap()
        }

        val providerCatalogs = activeApis.flatMap { api ->
            val displayName = api.name
            val slug = catalogIdSlug(api.internalName)
            val sections = sectionsMap[api.internalName].orEmpty()
            api.supportedTypes
                .map { cs3TvTypeToStremio(it) }
                .distinct()
                .map { stremioType ->
                    val extra = mutableListOf<ExtraEntry>()
                    if (sections.isNotEmpty() && (sections.size > 1 || sections.first().isNotBlank())) {
                        extra.add(ExtraEntry(name = "genre", options = sections))
                    }
                    extra.add(ExtraEntry("search"))
                    extra.add(ExtraEntry("skip"))
                    StremioCatalogDef(
                        type = stremioType,
                        id = "cnc_${slug}_$stremioType",
                        name = "$displayName ($stremioType)",
                        extra = extra,
                    )
                }
        }.distinctBy { it.id }

        val allCatalogs = (unifiedCatalogs + providerCatalogs).distinctBy { it.id }
        val configHash = abs(
            activeApis.joinToString(",") { it.internalName }.hashCode() * 31 + allCatalogs.size
        ) % 100_000

        return StremioManifest(
            id = "com.cncverse.stremiobridge.nuvio",
            version = "2.0.$configHash",
            name = "CNCVerse Bridge",
            description = "Embedded CloudStream bridge running ${activeApis.size} enabled provider(s)",
            logo = "https://raw.githubusercontent.com/NivinCNC/CNCVerse-Bridge/main/logo.png",
            types = types,
            resources = if (allCatalogs.isNotEmpty()) {
                listOf("catalog", "meta", "stream", "subtitles")
            } else {
                listOf("meta", "stream", "subtitles")
            },
            catalogs = allCatalogs,
            behaviorHints = BehaviorHints(configurable = true),
        )
    }

    // ── Catalog Builder ──────────────────────────────────────────────────────

    private suspend fun buildCatalog(
        type: String,
        id: String,
        search: String?,
        skip: Int,
        genre: String?,
    ): List<StremioMeta> {
        val activeApis = loadedApis.filter { isApiEnabled(it) }
        if (activeApis.isEmpty()) return emptyList()

        val prefix = "cnc_"
        if (!id.startsWith(prefix)) return emptyList()
        val rest = id.removePrefix(prefix)

        if (id == "cnc_verse_unified_movie" || id == "cnc_verse_unified_series" ||
            id == "cnc_verse_unified_other" || rest.contains("unified")
        ) {
            if (!search.isNullOrBlank()) {
                return coroutineScope {
                    activeApis.map { api ->
                        async(Dispatchers.IO) {
                            withTimeoutOrNull(PROVIDER_CATALOG_TIMEOUT_MS) {
                                runCatching {
                                    val results = api.search(search)
                                    val filtered = when (type) {
                                        "movie" -> results.filter { cs3TvTypeToStremio(it.type) == "movie" }.ifEmpty { results }
                                        "series" -> results.filter { cs3TvTypeToStremio(it.type) == "series" }.ifEmpty { results }
                                        else -> results
                                    }
                                    filtered.map { it.toStremiMeta(api.internalName, type) }
                                }.getOrDefault(emptyList())
                            } ?: emptyList()
                        }
                    }.awaitAll().flatten().distinctBy { it.id }.also(::rememberTitles)
                }
            } else {
                val primaryApi = activeApis.firstOrNull { api ->
                    api.supportedTypes.any { cs3TvTypeToStremio(it) == type }
                } ?: activeApis.firstOrNull() ?: return emptyList()

                val results = withTimeoutOrNull(PROVIDER_CATALOG_TIMEOUT_MS) {
                    runCatching {
                        primaryApi.getMainPage(page = (skip / 20) + 1, type = type, sectionName = genre)
                    }.getOrDefault(emptyList())
                } ?: emptyList()

                val filtered = when (type) {
                    "movie" -> results.filter { cs3TvTypeToStremio(it.type) == "movie" }.ifEmpty { results }
                    "series" -> results.filter { cs3TvTypeToStremio(it.type) == "series" }.ifEmpty { results }
                    else -> results
                }
                return filtered.map { it.toStremiMeta(primaryApi.internalName, type) }.also(::rememberTitles)
            }
        }

        val slugWithoutType = rest.removeSuffix("_$type")
        val api = activeApis.firstOrNull { catalogIdSlug(it.internalName) == slugWithoutType }
            ?: activeApis.firstOrNull { it.internalName == slugWithoutType }
            ?: activeApis.firstOrNull { rest.startsWith(catalogIdSlug(it.internalName) + "_") }
            ?: activeApis.firstOrNull { rest.startsWith(it.internalName) }
            ?: return emptyList()

        return withTimeoutOrNull(PROVIDER_CATALOG_TIMEOUT_MS) {
            try {
                val results = if (!search.isNullOrBlank()) {
                    api.search(search)
                } else {
                    api.getMainPage(page = (skip / 20) + 1, type = type, sectionName = genre)
                }
                val filtered = if (api.supportedTypes.size > 1) {
                    results.filter { r -> cs3TvTypeToStremio(r.type) == type }.ifEmpty { results }
                } else {
                    results
                }
                filtered.map { it.toStremiMeta(api.internalName, type) }.also(::rememberTitles)
            } catch (e: Throwable) {
                ServerState.warn("Catalog error for ${api.name}: ${e.message}")
                emptyList()
            }
        } ?: emptyList()
    }

    private fun rememberTitles(metas: List<StremioMeta>) {
        metas.forEach { m ->
            if (m.name.isNotBlank()) metaTitles[m.id] = m.name
        }
    }

    // ── Meta Builder ─────────────────────────────────────────────────────────

    private suspend fun buildMeta(type: String, id: String): StremioMeta? {
        val (internalName, dataUrl) = StremioIds.decode(id) ?: return null
        val api = loadedApis.firstOrNull { it.internalName == internalName && isApiEnabled(it) }
            ?: loadedApis.firstOrNull { it.pluginInternalName == internalName && isApiEnabled(it) }
            ?: return null
        return try {
            withTimeoutOrNull(PROVIDER_CATALOG_TIMEOUT_MS) {
                api.load(dataUrl)?.toStremiMeta(api.internalName, type)
            }
        } catch (e: Throwable) {
            ServerState.warn("Meta error for $internalName: ${e.message}")
            null
        }
    }

    // ── TMDB / Stream Resolution ─────────────────────────────────────────────

    private suspend fun fetchTmdbJson(endpointPathAndQuery: String): JsonObject? {
        val cleanPath = endpointPathAndQuery.trimStart('/')
        val delimiter = if (cleanPath.contains("?")) "&" else "?"
        val answers = Channel<JsonObject?>(TMDB_HOSTS.size)
        return coroutineScope {
            val jobs = TMDB_HOSTS.map { host ->
                launch {
                    val url = "$host/$cleanPath${delimiter}api_key=$TMDB_API_KEY"
                    val jsonObj = try {
                        serverJson.parseToJsonElement(httpClient.get(url).bodyAsText()).jsonObject
                    } catch (_: Throwable) {
                        null
                    }
                    answers.send(jsonObj)
                }
            }
            val result = withTimeoutOrNull(TMDB_TIMEOUT_MS) {
                var found: JsonObject? = null
                repeat(TMDB_HOSTS.size) {
                    if (found == null) found = answers.receive()
                }
                found
            }
            jobs.forEach { it.cancel() }
            result
        }
    }

    private suspend fun resolveTitleAndYear(type: String, baseId: String): Pair<String, Int?>? {
        val cacheKey = "$type:$baseId"
        genericMediaCache[cacheKey]?.let { return it }

        val mediaType = if (type == "series") "tv" else "movie"
        val cleanId = baseId.removePrefix("tmdb:")
        val isImdb = cleanId.startsWith("tt")

        val jsonObject = if (isImdb) {
            fetchTmdbJson("find/$cleanId?external_source=imdb_id")
        } else {
            fetchTmdbJson("$mediaType/$cleanId")
        } ?: return null

        val mediaObj = if (isImdb) {
            val movies = jsonObject["movie_results"] as? JsonArray
            val tvs = jsonObject["tv_results"] as? JsonArray
            (if (type == "series") tvs?.firstOrNull() ?: movies?.firstOrNull()
            else movies?.firstOrNull() ?: tvs?.firstOrNull())?.jsonObject
        } else {
            jsonObject
        } ?: return null

        val title = mediaObj["title"]?.jsonPrimitive?.contentOrNull
            ?: mediaObj["name"]?.jsonPrimitive?.contentOrNull
            ?: return null

        val yearStr = mediaObj["release_date"]?.jsonPrimitive?.contentOrNull
            ?: mediaObj["first_air_date"]?.jsonPrimitive?.contentOrNull
        val year = yearStr?.substringBefore("-")?.toIntOrNull()

        return (title to year).also { genericMediaCache[cacheKey] = it }
    }

    private suspend fun buildStreams(type: String, id: String): List<StremioStream> {
        val decoded = StremioIds.decode(id)
        if (decoded != null) {
            val (internalName, dataUrl) = decoded
            val api = loadedApis.firstOrNull { it.internalName == internalName && isApiEnabled(it) }
                ?: loadedApis.firstOrNull { it.pluginInternalName == internalName && isApiEnabled(it) }
                ?: return emptyList()
            return try {
                withTimeoutOrNull(PROVIDER_STREAM_TIMEOUT_MS) {
                    api.loadLinks(dataUrl)
                } ?: emptyList()
            } catch (e: Throwable) {
                ServerState.warn("Stream error for $internalName: ${e.message}")
                emptyList()
            }
        }

        val activePlugins = loadedApis.filter { isApiEnabled(it) }
        if (activePlugins.isEmpty()) return emptyList()

        val baseId = id.substringBefore(":")
        val resolved = resolveTitleAndYear(type, baseId)
        if (resolved == null) {
            ServerState.warn("TMDB resolve failed for $id")
            return emptyList()
        }
        val (title, year) = resolved
        val requestedSeason = if (type == "series" && id.contains(":")) id.split(":").getOrNull(1)?.toIntOrNull() else null
        val requestedEpisode = if (type == "series" && id.contains(":")) id.split(":").getOrNull(2)?.toIntOrNull() else null

        ServerState.info("Searching streams for '$title' (${year ?: "?"}) across ${activePlugins.size} active provider(s)")

        val allStreams = mutableListOf<StremioStream>()
        coroutineScope {
            activePlugins.map { api ->
                async(Dispatchers.IO) {
                    withTimeoutOrNull(PROVIDER_STREAM_TIMEOUT_MS) {
                        try {
                            val searchResults = api.search(title)
                            val bestMatch = searchResults.find {
                                it.name.equals(title, ignoreCase = true) && (year == null || it.year == null || it.year == year)
                            } ?: searchResults.firstOrNull {
                                it.name.contains(title, ignoreCase = true)
                            } ?: searchResults.firstOrNull()

                            if (bestMatch == null) return@withTimeoutOrNull emptyList()

                            val mediaInfo = api.load(bestMatch.url) ?: return@withTimeoutOrNull emptyList()
                            var dataUrlToLoad = mediaInfo.dataUrl
                            if (requestedSeason != null && requestedEpisode != null) {
                                val ep = mediaInfo.episodes?.find {
                                    it.season == requestedSeason && it.episode == requestedEpisode
                                } ?: mediaInfo.episodes?.find {
                                    it.episode == requestedEpisode
                                }
                                if (ep == null) return@withTimeoutOrNull emptyList()
                                dataUrlToLoad = ep.dataUrl
                            }

                            val links = api.loadLinks(dataUrlToLoad)
                            links.map { stream ->
                                val prefix = bestMatch.name
                                val label = if (!stream.name.isNullOrBlank()) "$prefix\n${stream.name}" else prefix
                                stream.copy(name = label)
                            }
                        } catch (e: Throwable) {
                            ServerState.warn("Stream lookup failed for ${api.name}: ${e.message}")
                            emptyList()
                        }
                    } ?: emptyList()
                }
            }.awaitAll().forEach { allStreams.addAll(it) }
        }

        return allStreams.distinctBy { it.url ?: it.hashCode().toString() }
    }

    private fun buildStatusHtml(): String {
        val pluginRows = loadedApis.joinToString("") { api ->
            val enabled = isApiEnabled(api)
            val statusHtml = if (enabled) "<td style=\"color:#4ade80\">&#9679; Enabled</td>" else "<td style=\"color:#f87171\">&#9679; Disabled</td>"
            val actionText = if (enabled) "Disable" else "Enable"
            """<tr>
               <td>${api.name}</td>
               <td>${api.internalName}</td>
               <td>${api.supportedTypes.joinToString(", ")}</td>
               $statusHtml
               <td><a class="btn" style="padding:0.25rem 0.75rem;margin:0;font-size:0.9rem;" href="/api/toggle-plugin?id=${api.internalName}">$actionText</a></td>
             </tr>"""
        }
        return """<!DOCTYPE html>
<html lang="en"><head><meta charset="UTF-8"><title>CNCVerse Bridge</title>
<style>body{background:#0f0f1a;color:#e0e0f0;font-family:sans-serif;padding:2rem}h1{color:#a78bfa}table{border-collapse:collapse;width:100%;margin-top:1rem}th,td{padding:.5rem 1rem;border:1px solid #2a2a4a;text-align:left}th{background:#1a1a2e}.btn{display:inline-block;margin-top:1rem;padding:.75rem 1.5rem;background:#7c3aed;color:#fff;border-radius:.5rem;text-decoration:none;font-weight:bold}</style>
</head><body><h1>CNCVerse Bridge (Nuvio Embedded)</h1><p>Loaded providers: <strong>${loadedApis.size}</strong></p><table><thead><tr><th>Name</th><th>ID</th><th>Types</th><th>Status</th><th>Action</th></tr></thead><tbody>$pluginRows</tbody></table></body></html>"""
    }
}

interface MainApiWrapper {
    val name: String
    val internalName: String
    val pluginInternalName: String get() = internalName
    val supportedTypes: List<String>
    suspend fun getMainPageSections(): List<String>
    suspend fun search(query: String): List<SearchResult>
    suspend fun getMainPage(page: Int, type: String, sectionName: String? = null): List<SearchResult>
    suspend fun load(url: String): MediaInfo?
    suspend fun loadLinks(dataUrl: String): List<StremioStream>
}

data class SearchResult(
    val name: String,
    val url: String,
    val posterUrl: String?,
    val type: String,
    val year: Int?,
    val isHorizontal: Boolean = false,
    val sectionName: String? = null,
)

data class MediaInfoEpisode(
    val name: String?,
    val season: Int?,
    val episode: Int?,
    val dataUrl: String,
    val posterUrl: String?,
)

data class MediaInfo(
    val name: String,
    val url: String,
    val posterUrl: String?,
    val type: String,
    val description: String?,
    val year: Int?,
    val dataUrl: String,
    val episodes: List<MediaInfoEpisode>? = null,
)

fun SearchResult.toStremiMeta(pluginInternalName: String, stremioType: String): StremioMeta {
    val encodedId = StremioIds.encode(pluginInternalName, url)
    val resolvedType = cs3TvTypeToStremio(type)
    return StremioMeta(
        id = encodedId,
        type = resolvedType,
        name = name,
        poster = posterUrl,
        background = if (isHorizontal) posterUrl else null,
        posterShape = if (isHorizontal) "landscape" else "poster",
        genres = null,
        year = year,
        behaviorHints = if (resolvedType == "tv" || isHorizontal) {
            MetaBehaviorHints(defaultVideoId = encodedId)
        } else null,
    )
}

fun MediaInfo.toStremiMeta(pluginInternalName: String, stremioType: String) = StremioMeta(
    id = StremioIds.encode(pluginInternalName, dataUrl),
    type = cs3TvTypeToStremio(type),
    name = name,
    poster = posterUrl,
    description = description,
    year = year,
    videos = episodes?.map { ep ->
        StremioVideo(
            id = StremioIds.encode(pluginInternalName, ep.dataUrl),
            title = ep.name ?: "Episode ${ep.episode}",
            season = ep.season ?: 1,
            episode = ep.episode ?: 1,
            thumbnail = ep.posterUrl ?: posterUrl,
        )
    },
)
