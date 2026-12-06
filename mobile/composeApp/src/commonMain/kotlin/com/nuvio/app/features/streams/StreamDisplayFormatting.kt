package com.nuvio.app.features.streams

private val urlPattern = Regex("""https?://\S+""", RegexOption.IGNORE_CASE)
private val sourceLinePattern = Regex("""(?im)^.*?(?:source\s*:|🛰️).*$""")
private val leadingTitleLinePattern = Regex("""(?m)^\s*🍿.*$""")
private val subtitleStatusLinePattern = Regex("""(?im)^.*?(?:included subtitles|no subtitles|🙊).*$""")

private val qualityPatterns: List<Pair<Regex, String>> = listOf(
    Regex("""\b(?:2160p?|4k|uhd)\b""", RegexOption.IGNORE_CASE) to "4K",
    Regex("""\b(?:1440p?|2k)\b""", RegexOption.IGNORE_CASE) to "1440p",
    Regex("""\b(?:1080p?|fhd|full\s*hd)\b""", RegexOption.IGNORE_CASE) to "1080p",
    Regex("""\b720p?\b""", RegexOption.IGNORE_CASE) to "720p",
    Regex("""\b480p?\b""", RegexOption.IGNORE_CASE) to "480p",
    Regex("""\b360p?\b""", RegexOption.IGNORE_CASE) to "360p",
    Regex("""\b240p?\b""", RegexOption.IGNORE_CASE) to "240p",
    Regex("""\b(hdcam|hdc|cam|camrip)\b""", RegexOption.IGNORE_CASE) to "CAM",
    Regex("""\b(hdts|telesync|hdrip|hd-tc|telecine)\b""", RegexOption.IGNORE_CASE) to "HDRip",
    Regex("""\b(hdtv|hd)\b""", RegexOption.IGNORE_CASE) to "HD",
    Regex("""\bsd\b""", RegexOption.IGNORE_CASE) to "SD",
)

private val audioLinePattern = Regex(
    """(?im)^.*?\b(?:audio|language|lang|dubbed)\b\s*[:\-]\s*(.+)$""",
)

private val languageKeywords: List<Pair<Regex, String>> = listOf(
    Regex("""\bhindi\b|\bhin\b""", RegexOption.IGNORE_CASE) to "Hindi",
    Regex("""\benglish\b|\beng\b""", RegexOption.IGNORE_CASE) to "English",
    Regex("""\btamil\b|\btam\b""", RegexOption.IGNORE_CASE) to "Tamil",
    Regex("""\btelugu\b|\btel\b""", RegexOption.IGNORE_CASE) to "Telugu",
    Regex("""\bmalayalam\b|\bmal\b""", RegexOption.IGNORE_CASE) to "Malayalam",
    Regex("""\bkannada\b|\bkan\b""", RegexOption.IGNORE_CASE) to "Kannada",
    Regex("""\bbengali\b|\bbangla\b|\bben\b""", RegexOption.IGNORE_CASE) to "Bengali",
    Regex("""\bpunjabi\b|\bpun\b|\bpanjabi\b""", RegexOption.IGNORE_CASE) to "Punjabi",
    Regex("""\bmarathi\b|\bmar\b""", RegexOption.IGNORE_CASE) to "Marathi",
    Regex("""\bgujarati\b|\bguj\b""", RegexOption.IGNORE_CASE) to "Gujarati",
    Regex("""\burdu\b""", RegexOption.IGNORE_CASE) to "Urdu",
    Regex("""\bbhojpuri\b""", RegexOption.IGNORE_CASE) to "Bhojpuri",
    Regex("""\bodiy?a\b""", RegexOption.IGNORE_CASE) to "Odia",
    Regex("""\bkorean\b|\bkor\b""", RegexOption.IGNORE_CASE) to "Korean",
    Regex("""\bjapanese\b|\bjap\b|\bjpn\b""", RegexOption.IGNORE_CASE) to "Japanese",
    Regex("""\bchinese\b|\bmandarin\b|\bcantonese\b|\bchi\b""", RegexOption.IGNORE_CASE) to "Chinese",
    Regex("""\bspanish\b|\bespa[nñ]ol\b|\bspa\b|\besp\b""", RegexOption.IGNORE_CASE) to "Spanish",
    Regex("""\bfrench\b|\bfran[cç]ais\b|\bfre\b|\bfra\b""", RegexOption.IGNORE_CASE) to "French",
    Regex("""\bgerman\b|\bdeutsch\b|\bger\b|\bdeu\b""", RegexOption.IGNORE_CASE) to "German",
    Regex("""\bitalian\b|\bitaliano\b|\bita\b""", RegexOption.IGNORE_CASE) to "Italian",
    Regex("""\bportuguese\b|\bportugu[eê]s\b|\bpor\b""", RegexOption.IGNORE_CASE) to "Portuguese",
    Regex("""\brussian\b|\brus\b""", RegexOption.IGNORE_CASE) to "Russian",
    Regex("""\barabic\b|\bara\b""", RegexOption.IGNORE_CASE) to "Arabic",
    Regex("""\bturkish\b|\btur\b""", RegexOption.IGNORE_CASE) to "Turkish",
    Regex("""\bthai\b|\btha\b""", RegexOption.IGNORE_CASE) to "Thai",
    Regex("""\bindonesian\b|\bind\b""", RegexOption.IGNORE_CASE) to "Indonesian",
    Regex("""\bvietnamese\b|\bvie\b""", RegexOption.IGNORE_CASE) to "Vietnamese",
)

private val dualAudioPattern = Regex("""\bdual[\s.\-_]*audio\b|\bdual\b""", RegexOption.IGNORE_CASE)
private val multiAudioPattern = Regex("""\bmulti[\s.\-_]*audio\b|\bmulti[\s.\-_]*lang(?:uage)?\b|\bmulti\b""", RegexOption.IGNORE_CASE)
private val nonContentWords = setOf("unknown", "none", "n/a", "na", "orig", "original", "sub", "subs", "esub")

internal fun StreamItem.displayQualityOnly(): String {
    val parsedRes = clientResolve?.stream?.raw?.parsed?.resolution
        ?.trim()
        ?.takeIf { it.isNotEmpty() }
    if (parsedRes != null) {
        extractQualityFromText(parsedRes)?.let { return it }
    }

    val namePart = name
        ?.substringBefore("•")
        ?.let(::stripNoiseForMatching)
    if (!namePart.isNullOrBlank()) {
        extractQualityFromText(namePart)?.let { return it }
    }

    val bodyText = listOfNotNull(
        description,
        title,
        behaviorHints.filename,
        clientResolve?.stream?.raw?.parsed?.quality,
    ).joinToString(" ").let(::stripNoiseForMatching)

    extractQualityFromText(bodyText)?.let { return it }

    val urlPart = url?.substringAfterLast('/')?.substringBefore('?').orEmpty()
    extractQualityFromText(urlPart)?.let { return it }

    if (streamType.equals("tv", ignoreCase = true)) {
        return "Live"
    }
    return "HD"
}

internal fun StreamItem.displayLanguageOnly(): String? {
    val parsedLanguages = clientResolve?.stream?.raw?.parsed?.languages
        .orEmpty()
        .map { normalizeLanguageToken(it) }
        .filter { it.isNotBlank() }
        .distinct()
    if (parsedLanguages.isNotEmpty()) {
        return parsedLanguages.joinToString(", ")
    }

    val rawMeta = listOfNotNull(description, title, name).joinToString("\n")
    val cleanedForLineMatch = rawMeta
        .let { urlPattern.replace(it, " ") }
        .let { sourceLinePattern.replace(it, "") }
        .let { subtitleStatusLinePattern.replace(it, "") }

    val explicitAudioMatch = audioLinePattern.find(cleanedForLineMatch)
    if (explicitAudioMatch != null) {
        val rawValue = explicitAudioMatch.groupValues[1]
            .replace("(", "")
            .replace(")", "")
            .replace("[", "")
            .replace("]", "")
            .trim()
        val tokens = rawValue
            .split(',', '/', '+', '|', '&')
            .map { normalizeLanguageToken(it) }
            .filter { it.isNotBlank() && it.lowercase() !in nonContentWords }
            .distinct()
        if (tokens.isNotEmpty()) {
            return tokens.joinToString(", ")
        }
    }

    val scanText = cleanedForLineMatch
        .let { leadingTitleLinePattern.replace(it, "") }
        .let { buildString { append(it); behaviorHints.filename?.let { fn -> append(' ').append(fn) } } }

    val detected = linkedSetOf<String>()
    for ((regex, label) in languageKeywords) {
        if (regex.containsMatchIn(scanText)) {
            detected += label
        }
    }
    if (detected.isNotEmpty()) {
        return detected.joinToString(", ")
    }

    if (multiAudioPattern.containsMatchIn(scanText)) return "Multi Audio"
    if (dualAudioPattern.containsMatchIn(scanText)) return "Dual Audio"

    return null
}

private fun stripNoiseForMatching(raw: String): String =
    raw
        .let { urlPattern.replace(it, " ") }
        .let { sourceLinePattern.replace(it, " ") }
        .let { leadingTitleLinePattern.replace(it, " ") }
        .let { subtitleStatusLinePattern.replace(it, " ") }

private fun extractQualityFromText(text: String): String? {
    if (text.isBlank()) return null
    for ((regex, label) in qualityPatterns) {
        if (regex.containsMatchIn(text)) {
            return label
        }
    }
    return null
}

private fun normalizeLanguageToken(raw: String): String {
    val cleaned = raw
        .replace(Regex("""[^\p{L}\p{N}\s\-]"""), "")
        .trim()
    if (cleaned.isEmpty()) return ""
    val lower = cleaned.lowercase()
    for ((regex, label) in languageKeywords) {
        if (regex.containsMatchIn(lower)) return label
    }
    if (multiAudioPattern.containsMatchIn(lower)) return "Multi Audio"
    if (dualAudioPattern.containsMatchIn(lower)) return "Dual Audio"
    if (lower in nonContentWords || lower.length < 2) return ""
    return cleaned.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
}
