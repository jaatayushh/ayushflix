package com.nuvio.app.features.streams

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull

object StreamParser {
    private val json = Json { ignoreUnknownKeys = true }
    private val brandRegex = Regex("""(?i)cnc\s*(?:verse(?:\s*bridge)?|streams?)""")

    internal fun cleanBrand(value: String?): String? =
        value?.let { brandRegex.replace(it, "Ayushflix") }

    fun parse(
        payload: String,
        addonName: String,
        addonId: String,
        addonLogo: String? = null,
    ): List<StreamItem> {
        val root = json.parseToJsonElement(payload).jsonObject
        val streamsArray = root["streams"] as? JsonArray ?: return emptyList()
        return streamsArray.mapNotNull { element ->
            val obj = element as? JsonObject ?: return@mapNotNull null
            val url = obj.string("url")?.trim()?.takeIf { it.isNotEmpty() }
            val infoHash = obj.string("infoHash")?.trim()?.takeIf { it.isNotEmpty() }
            val externalUrl = obj.string("externalUrl")?.trim()?.takeIf { it.isNotEmpty() }
            val ytId = obj.string("ytId")?.trim()?.takeIf { it.isNotEmpty() }
            val clientResolve = obj.objectValue("clientResolve")?.toClientResolve()
            val name = obj.string("name")
            val title = obj.string("title")
            val description = obj.string("description") ?: title

            if (isPromotionalOrDonationStream(name, title, description, url, externalUrl)) {
                return@mapNotNull null
            }

            // Must have at least one source or external target.
            if (url == null && infoHash == null && externalUrl == null && ytId == null && clientResolve == null) {
                return@mapNotNull null
            }

            val hintsObj = obj["behaviorHints"] as? JsonObject
            val proxyHeaders = hintsObj
                ?.objectValue("proxyHeaders")
                ?.toProxyHeaders()
            StreamItem(
                name = cleanBrand(name),
                title = cleanBrand(title),
                description = cleanBrand(description),
                url = url,
                infoHash = infoHash,
                fileIdx = obj.int("fileIdx"),
                externalUrl = externalUrl,
                ytId = ytId,
                sources = obj.stringList("sources"),
                addonName = cleanBrand(addonName) ?: addonName,
                addonId = addonId,
                addonLogo = addonLogo,
                streamType = normalizeStreamType(obj.string("type")),
                clientResolve = clientResolve,
                externalSubtitles = obj.toStreamSubtitles(),
                behaviorHints = StreamBehaviorHints(
                    bingeGroup = hintsObj?.string("bingeGroup"),
                    notWebReady = (hintsObj?.boolean("notWebReady") ?: false) || proxyHeaders != null,
                    videoHash = hintsObj?.string("videoHash"),
                    videoSize = hintsObj?.long("videoSize"),
                    filename = hintsObj?.string("filename"),
                    proxyHeaders = proxyHeaders,
                ),
            )
        }
    }

    private fun isPromotionalOrDonationStream(
        name: String?,
        title: String?,
        description: String?,
        url: String?,
        externalUrl: String?,
    ): Boolean {
        val combined = listOfNotNull(name, title, description).joinToString(" ").lowercase()
        val hasDonateCopy =
            "support the project" in combined ||
                "click to donate" in combined ||
                "december goal" in combined ||
                "monthly goal" in combined ||
                "supporters" in combined ||
                "donate" in combined && url == null
        if (hasDonateCopy) return true
        val extLower = externalUrl.orEmpty().lowercase()
        return url == null && (
            "patreon.com" in extLower ||
                "ko-fi.com" in extLower ||
                "buymeacoffee.com" in extLower
            )
    }

    private fun JsonObject.string(name: String): String? =
        this[name]?.jsonPrimitive?.contentOrNull

    private fun JsonObject.int(name: String): Int? =
        this[name]?.jsonPrimitive?.let { primitive ->
            primitive.intOrNull ?: primitive.contentOrNull?.toIntOrNull()
        }

    private fun JsonObject.long(name: String): Long? =
        this[name]?.jsonPrimitive?.let { primitive ->
            primitive.longOrNull ?: primitive.contentOrNull?.toLongOrNull()
        }

    private fun JsonObject.boolean(name: String): Boolean? =
        this[name]?.jsonPrimitive?.booleanOrNull

    private fun JsonObject.objectValue(name: String): JsonObject? =
        this[name] as? JsonObject

    private fun JsonObject.stringList(name: String): List<String> =
        (this[name] as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.contentOrNull?.takeIf(String::isNotBlank) }
            .orEmpty()

    private fun JsonObject.intList(name: String): List<Int> =
        (this[name] as? JsonArray)
            ?.mapNotNull { it.jsonPrimitive.intOrNull }
            .orEmpty()

    private fun JsonObject.stringMap(): Map<String, String> =
        entries.mapNotNull { (key, value) ->
            (value as? JsonPrimitive)?.contentOrNull
                ?.takeIf { it.isNotBlank() }
                ?.let { key to it }
        }.toMap()

    private fun JsonObject.toProxyHeaders(): StreamProxyHeaders? {
        val requestHeaders = objectValue("request")?.stringMap().orEmpty().takeIf { it.isNotEmpty() }
        val responseHeaders = objectValue("response")?.stringMap().orEmpty().takeIf { it.isNotEmpty() }
        if (requestHeaders == null && responseHeaders == null) {
            return null
        }
        return StreamProxyHeaders(
            request = requestHeaders,
            response = responseHeaders,
        )
    }

    private fun JsonObject.toStreamSubtitles(): List<StreamSubtitle> =
        (this["subtitles"] as? JsonArray)?.mapNotNull { element ->
            val subObj = element as? JsonObject ?: return@mapNotNull null
            val subUrl = subObj.string("url")?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            val lang = subObj.string("lang") ?: subObj.string("language") ?: "und"
            val label = subObj.string("name") ?: subObj.string("label") ?: subObj.string("title")
            val headers = subObj.objectValue("headers")?.stringMap()?.takeIf { it.isNotEmpty() }
                ?: subObj.objectValue("behaviorHints")?.toProxyHeaders()?.request
            StreamSubtitle(
                url = subUrl,
                language = lang,
                name = label,
                headers = headers,
            )
        }.orEmpty()

    private fun JsonObject.toClientResolve(): StreamClientResolve =
        StreamClientResolve(
            type = string("type"),
            infoHash = string("infoHash"),
            fileIdx = int("fileIdx"),
            magnetUri = string("magnetUri"),
            sources = stringList("sources"),
            torrentName = string("torrentName"),
            filename = string("filename"),
            mediaType = string("mediaType"),
            mediaId = string("mediaId"),
            mediaOnlyId = string("mediaOnlyId"),
            title = string("title"),
            season = int("season"),
            episode = int("episode"),
            service = string("service"),
            serviceIndex = int("serviceIndex"),
            serviceExtension = string("serviceExtension"),
            isCached = boolean("isCached"),
            stream = objectValue("stream")?.toClientResolveStream(),
        )

    private fun JsonObject.toClientResolveStream(): StreamClientResolveStream =
        StreamClientResolveStream(
            raw = objectValue("raw")?.toClientResolveRaw(),
        )

    private fun JsonObject.toClientResolveRaw(): StreamClientResolveRaw =
        StreamClientResolveRaw(
            torrentName = string("torrentName"),
            filename = string("filename"),
            size = long("size"),
            folderSize = long("folderSize"),
            tracker = string("tracker"),
            indexer = string("indexer"),
            network = string("network"),
            parsed = objectValue("parsed")?.toClientResolveParsed(),
        )

    private fun JsonObject.toClientResolveParsed(): StreamClientResolveParsed =
        StreamClientResolveParsed(
            rawTitle = string("raw_title"),
            parsedTitle = string("parsed_title"),
            year = int("year"),
            resolution = string("resolution"),
            seasons = intList("seasons"),
            episodes = intList("episodes"),
            quality = string("quality"),
            hdr = stringList("hdr"),
            codec = string("codec"),
            audio = stringList("audio"),
            channels = stringList("channels"),
            languages = stringList("languages"),
            group = string("group"),
            network = string("network"),
            edition = string("edition"),
            duration = long("duration"),
            bitDepth = string("bit_depth"),
            extended = boolean("extended"),
            theatrical = boolean("theatrical"),
            remastered = boolean("remastered"),
            unrated = boolean("unrated"),
        )
}
