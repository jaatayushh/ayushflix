package com.nuvio.app.core.util

private val squareBracketTagRegex = Regex("""\[[^\]]*\]""")
private val curlyBraceTagRegex = Regex("""\{[^\}]*\}""")
private val parenReleaseTagRegex = Regex(
    """\(\s*(?:(?:Season|Series|Part)\s*\d+|S\d{1,2}(?:E\d{1,3})?|Ep(?:isode)?s?\s*[\d\-–,\s]+(?:\s*Added)?|[\d\-–]+\s*Added|(?:19\d{2}|20[0-3]\d)(?:\s*-\s*(?:19\d{2}|20[0-3]\d))?|(?:Hindi|English|Eng|Tamil|Telugu|Malayalam|Kannada|Punjabi|Marathi|Bengali|Dual\s*Audio|Multi\s*Audio|Dubbed|Subbed|WEB-?DLP?|WEBRip|Blu-?Ray|HDRip|480p|540p|720p|1080p|2160p|4K|5\.1|7\.1|DD\+?5\.1|x26[45]|HEVC|ESubs?|Studio-?Dub)[^)]*)\s*\)""",
    RegexOption.IGNORE_CASE,
)
private val releaseSignalRegex = Regex(
    """(?i)\b(?:Dual[\s.\-]*Audio|Multi[\s.\-]*Audio|WEB-?DLP?|WEBRip|Blu-?Ray|BRRip|BDRip|HDRip|HDTC|PreDVD|DVDRip|CAMRip|HDCAM|HDTS|480p|540p|720p|1080p|2160p|4K|UHD|DDP?\s*5\.1|5\.1|7\.1|AAC|AC3|EAC3|Atmos|TrueHD|x26[45]|H\.?26[45]|HEVC|10[\s.\-]*bit|NF[\s.\-]*Series|NF[\s.\-]*Movie|Prime[\s.\-]*Video|PrimeVideo|Jio[\s.\-]*Hotstar|Hotstar|Disney\+?\s*Hotstar|Sony[\s.\-]*LIV|Zee5|MX[\s.\-]*Player|Studio[\s.\-]*Dub|ESubs?|MSubs?|Episode\s*\d+|VegaMovies|HDHub4U|4kHDHub|Movies4u|MovieBox|CNCVerse|CNCStreams?)\b""",
)
private val cutBoundaryRegex = Regex(
    """(?i)(?:^|\s|[:|\-/–—])(?:Dual[\s.\-]*Audio|Multi[\s.\-]*Audio|Hindi[\s.\-]+(?:Dubbed|ORG)|WEB-?DLP?|WEB-?Rip|Blu-?Ray|BRRip|BDRip|HDRip|HDTC|PreDVD|DVDRip|CAMRip|HDCAM|HDTS|NF[\s.\-]*Series|NF[\s.\-]*Movie|Prime[\s.\-]*Video|PrimeVideo|Jio[\s.\-]*Hotstar|Hotstar|Disney\+?\s*Hotstar|Sony[\s.\-]*LIV|Zee5|MX[\s.\-]*Player|Apple[\s.\-]*TV\+?)\b.*""",
)
private val hardReleaseTokenRegex = Regex(
    """(?i)\b(?:480p|540p|720p|1080p|2160p|4K|8K|UHD|FHD|Full[\s.\-]*HD|WEB-?DLP?|WEBRip|WEB[\s.\-]*Rip|Blu-?Ray|BRRip|BDRip|HDRip|HDTC|PreDVD|DVDRip|CAMRip|HDCAM|HDTS|DDP?\s*5\.1|DD\s*5\.1|5\.1|7\.1|2\.0|AAC(?:\s*[25]\.[01])?|AC3|EAC3|Atmos|TrueHD|DTS(?:-HD)?|FLAC|x264|x265|H\.?264|H\.?265|HEVC|AVC|10[\s.\-]*bit|8[\s.\-]*bit|ESubs?|E-?Sub|MSubs?|Subbed|Dubbed|Dual[\s.\-]*Audio|Multi[\s.\-]*Audio|Studio[\s.\-]*Dub|Uncut|Unrated|NF[\s.\-]*Series|NF[\s.\-]*Movie|Netflix|Amazon[\s.\-]*Prime|Prime[\s.\-]*Video|PrimeVideo|Disney\+?\s*Hotstar|Jio[\s.\-]*Hotstar|Hotstar|JioCinema|Zee5|SonyLIV|MX[\s.\-]*Player|Apple[\s.\-]*TV\+?|Hoichoi|SunNXT|VegaMovies|HDHub4U|4kHDHub|Movies4u|MovieBox|CNCVerse|CNCStreams?|SkymoviesHD|Filmyzilla|Filmywap)\b""",
)
private val softNoiseTokenRegex = Regex(
    """(?i)\b(?:Hindi|English|Eng|Tamil|Telugu|Malayalam|Kannada|Punjabi|Marathi|Gujarati|Bengali|Urdu|Korean|Japanese|Spanish|French|German|Chinese|ORG|HQ|HD|NF|Full\s+Movie|Added|Complete\s+Season\s*\d+|Season\s*\d+|S\d{1,2}(?:E\d{1,3})?|Ep(?:isode)?s?\s*[\d\-–]+)\b""",
)
private val trailingYearOrSeasonRegex = Regex(
    """(?i)(?:\s*[:|\-/–—]\s*|\s+)(?:(?:Season|Complete\s+Season)\s*\d+|S\d{1,2}|(?:Hindi|English|Dual|OTT)\b|202\d)$""",
)
private val trailingReleaseYearRegex = Regex("""\b(?:19\d{2}|20[0-3]\d)\b""")
private val emptyBracketsRegex = Regex("""\(\s*\)|\[\s*\]|\{\s*\}""")
private val orphanedAmpersandRegex = Regex("""(?:\s+&\s+)(?=$|\s)""")
private val edgePunctuationRegex = Regex("""^[\s\-–—:|/,.&+]+|[\s\-–—:|/,.&+]+$""")
private val multiSpaceRegex = Regex("""\s{2,}""")

fun cleanMediaTitle(rawTitle: String): String {
    val trimmed = rawTitle.trim()
    if (trimmed.isEmpty()) return trimmed

    val hasReleaseNoise = releaseSignalRegex.containsMatchIn(trimmed)
    var cleaned = trimmed
        .replace(squareBracketTagRegex, " ")
        .replace(curlyBraceTagRegex, " ")

    repeat(3) {
        val next = cleaned.replace(parenReleaseTagRegex, " ")
        if (next == cleaned) return@repeat
        cleaned = next
    }

    cleaned = cleaned
        .replace(cutBoundaryRegex, " ")
        .replace(hardReleaseTokenRegex, " ")

    if (hasReleaseNoise) {
        cleaned = cleaned
            .replace(softNoiseTokenRegex, " ")
            .replace(trailingReleaseYearRegex, " ")
    }

    cleaned = cleaned.replace(emptyBracketsRegex, " ")
    cleaned = cleaned.replace(orphanedAmpersandRegex, " ")
    cleaned = cleaned.replace(multiSpaceRegex, " ").trim()
    cleaned = cleaned.replace(edgePunctuationRegex, "").trim()

    repeat(2) {
        val stripped = cleaned.replace(trailingYearOrSeasonRegex, "").trim()
            .replace(edgePunctuationRegex, "").trim()
        if (stripped.isBlank() || stripped == cleaned) return@repeat
        cleaned = stripped
    }

    return cleaned.ifBlank { trimmed }
}

fun isJunkHeroTag(raw: String): Boolean {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return true
    val lower = trimmed.lowercase()
    if (lower in setOf("home", "other", "all", "latest", "trending", "popular", "featured", "ayushflix")) {
        return true
    }
    return releaseSignalRegex.containsMatchIn(trimmed) ||
        hardReleaseTokenRegex.containsMatchIn(trimmed) ||
        Regex("""^(?:hindi|english|dual|ott|5\.1|7\.1|web-?dlp?|202\d)$""", RegexOption.IGNORE_CASE)
            .matches(trimmed)
}
