package com.nuvio.tv.core.streams

import com.nuvio.tv.domain.model.Stream

object StreamFilters {
    private val DASH_REGEX = Regex(
        "\\b(?:mpeg[\\s_-]?dash|dash\\s+stream)\\b|\\.mpd(?:$|[/?#&])|/dash/",
        RegexOption.IGNORE_CASE
    )
    private val PROMO_REGEX = Regex(
        "\\b(?:donate|donation|support\\s+us|patreon|ko-?fi|buymeacoffee|paypal|telegram\\.me|t\\.me/|join\\s+channel|subscribe\\s+now|promo|advertisement)\\b",
        RegexOption.IGNORE_CASE
    )
    private val QUALITY_PATTERNS = listOf(
        Regex("\\b(2160p|4k|uhd)\\b", RegexOption.IGNORE_CASE) to "4K",
        Regex("\\b1440p\\b", RegexOption.IGNORE_CASE) to "1440p",
        Regex("\\b(1080p|fhd|full\\s*hd)\\b", RegexOption.IGNORE_CASE) to "1080p",
        Regex("\\b(720p|hd)\\b", RegexOption.IGNORE_CASE) to "720p",
        Regex("\\b480p\\b", RegexOption.IGNORE_CASE) to "480p",
        Regex("\\b360p\\b", RegexOption.IGNORE_CASE) to "360p",
        Regex("\\b240p\\b", RegexOption.IGNORE_CASE) to "240p",
        Regex("\\bsd\\b", RegexOption.IGNORE_CASE) to "SD"
    )
    private val LANGUAGE_PATTERNS = listOf(
        Regex("\\b(multi[\\s._-]*audio|multi[\\s._-]*lang(?:uage)?)\\b", RegexOption.IGNORE_CASE) to "Multi Audio",
        Regex("\\bdual[\\s._-]*audio\\b", RegexOption.IGNORE_CASE) to "Dual Audio",
        Regex("\\bhindi\\b|\\bhin\\b", RegexOption.IGNORE_CASE) to "Hindi",
        Regex("\\benglish\\b|\\beng\\b", RegexOption.IGNORE_CASE) to "English",
        Regex("\\btamil\\b|\\btam\\b", RegexOption.IGNORE_CASE) to "Tamil",
        Regex("\\btelugu\\b|\\btel\\b", RegexOption.IGNORE_CASE) to "Telugu",
        Regex("\\bmalayalam\\b|\\bmal\\b", RegexOption.IGNORE_CASE) to "Malayalam",
        Regex("\\bkannada\\b|\\bkan\\b", RegexOption.IGNORE_CASE) to "Kannada",
        Regex("\\bbengali\\b|\\bbangla\\b", RegexOption.IGNORE_CASE) to "Bengali",
        Regex("\\bmarathi\\b", RegexOption.IGNORE_CASE) to "Marathi",
        Regex("\\bpunjabi\\b", RegexOption.IGNORE_CASE) to "Punjabi",
        Regex("\\bgujarati\\b", RegexOption.IGNORE_CASE) to "Gujarati",
        Regex("\\burdu\\b", RegexOption.IGNORE_CASE) to "Urdu",
        Regex("\\bjapanese\\b|\\bjpn\\b", RegexOption.IGNORE_CASE) to "Japanese",
        Regex("\\bkorean\\b|\\bkor\\b", RegexOption.IGNORE_CASE) to "Korean",
        Regex("\\bspanish\\b|\\bespa[nñ]ol\\b|\\bspa\\b|\\blatino\\b", RegexOption.IGNORE_CASE) to "Spanish",
        Regex("\\bfrench\\b|\\bfre\\b|\\bfra\\b", RegexOption.IGNORE_CASE) to "French",
        Regex("\\bgerman\\b|\\bger\\b|\\bdeu\\b", RegexOption.IGNORE_CASE) to "German",
        Regex("\\bitalian\\b|\\bita\\b", RegexOption.IGNORE_CASE) to "Italian",
        Regex("\\bportuguese\\b|\\bpor\\b|\\bdublado\\b", RegexOption.IGNORE_CASE) to "Portuguese",
        Regex("\\brussian\\b|\\brus\\b", RegexOption.IGNORE_CASE) to "Russian",
        Regex("\\barabic\\b|\\bara\\b", RegexOption.IGNORE_CASE) to "Arabic",
        Regex("\\bturkish\\b|\\btur\\b", RegexOption.IGNORE_CASE) to "Turkish",
        Regex("\\bchinese\\b|\\bchi\\b|\\bmandarin\\b|\\bcantonese\\b", RegexOption.IGNORE_CASE) to "Chinese",
        Regex("\\bindonesian\\b", RegexOption.IGNORE_CASE) to "Indonesian"
    )

    fun isDashStream(stream: Stream): Boolean {
        val u = listOfNotNull(stream.url, stream.externalUrl).joinToString(" ").lowercase()
        val mime = stream.behaviorHints?.bingeGroup.orEmpty().lowercase()
        val text = listOfNotNull(stream.name, stream.title, stream.description).joinToString(" ")
        if (u.contains(".mpd") || u.contains("/dash/") || u.contains("format=dash") || u.contains("type=dash")) return true
        if (mime.contains("dash") || DASH_REGEX.containsMatchIn(u) || DASH_REGEX.containsMatchIn(text)) return true
        return false
    }

    fun isPromotionalOrDonationStream(stream: Stream): Boolean {
        if (stream.url.isNullOrBlank() && stream.externalUrl.isNullOrBlank() &&
            stream.infoHash.isNullOrBlank() && stream.ytId.isNullOrBlank() &&
            stream.serverTarget == null
        ) {
            return true
        }
        val combined = listOfNotNull(stream.name, stream.title, stream.description, stream.url).joinToString(" ")
        return PROMO_REGEX.containsMatchIn(combined)
    }

    fun extractQuality(stream: Stream): String {
        val text = listOfNotNull(
            stream.quality,
            stream.name,
            stream.title,
            stream.description,
            stream.behaviorHints?.filename
        ).joinToString(" ")
        return QUALITY_PATTERNS.firstOrNull { (regex, _) -> regex.containsMatchIn(text) }?.second ?: "HD"
    }

    fun extractLanguage(stream: Stream): String? {
        val text = listOfNotNull(
            stream.name,
            stream.title,
            stream.description,
            stream.behaviorHints?.filename
        ).joinToString(" ")
        val found = LANGUAGE_PATTERNS.mapNotNull { (regex, label) ->
            if (regex.containsMatchIn(text)) label else null
        }.distinct()
        return found.takeIf { it.isNotEmpty() }?.joinToString(", ")
    }
}
