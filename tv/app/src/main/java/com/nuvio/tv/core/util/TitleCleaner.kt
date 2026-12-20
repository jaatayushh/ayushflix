package com.nuvio.tv.core.util

private val SQUARE_BRACKET_REGEX = Regex("\\[[^\\]]*\\]")
private val CURLY_BRACE_REGEX = Regex("\\{[^\\}]*\\}")
private val PAREN_RELEASE_REGEX = Regex(
    "\\(\\s*(?:(?:Season|Series|Part)\\s*\\d+|S\\d{1,2}(?:E\\d{1,3})?|Ep(?:isode)?s?\\s*[\\d\\-–,\\s]+(?:\\s*Added)?|[\\d\\-–]+\\s*Added|(?:19\\d{2}|20[0-3]\\d)(?:\\s*-\\s*(?:19\\d{2}|20[0-3]\\d))?|(?:Hindi|English|Eng|Tamil|Telugu|Malayalam|Kannada|Punjabi|Marathi|Bengali|Dual\\s*Audio|Multi\\s*Audio|Dubbed|Subbed|WEB-?DLP?|WEBRip|Blu-?Ray|HDRip|480p|540p|720p|1080p|2160p|4K|5\\.1|7\\.1|DD\\+?5\\.1|x26[45]|HEVC|ESubs?|Studio-?Dub)[^)]*)\\s*\\)",
    RegexOption.IGNORE_CASE
)
private val RELEASE_SIGNAL_REGEX = Regex(
    "\\b(?:Dual[\\s.\\-]*Audio|Multi[\\s.\\-]*Audio|WEB-?DLP?|WEBRip|Blu-?Ray|BRRip|BDRip|HDRip|HDTC|PreDVD|DVDRip|CAMRip|HDCAM|HDTS|480p|540p|720p|1080p|2160p|4K|UHD|DDP?\\s*5\\.1|5\\.1|7\\.1|AAC|AC3|EAC3|Atmos|TrueHD|x26[45]|H\\.?26[45]|HEVC|10[\\s.\\-]*bit|NF[\\s.\\-]*Series|NF[\\s.\\-]*Movie|Prime[\\s.\\-]*Video|PrimeVideo|Jio[\\s.\\-]*Hotstar|Hotstar|Disney\\+?\\s*Hotstar|Sony[\\s.\\-]*LIV|Zee5|MX[\\s.\\-]*Player|Studio[\\s.\\-]*Dub|ESubs?|MSubs?|Episode\\s*\\d+|VegaMovies|HDHub4U|4kHDHub|Movies4u|MovieBox|CNCVerse|CNCStreams?)\\b",
    RegexOption.IGNORE_CASE
)
private val CUT_BOUNDARY_REGEX = Regex(
    "(?:^|\\s|[:|\\-/–—])(?:Dual[\\s.\\-]*Audio|Multi[\\s.\\-]*Audio|Hindi[\\s.\\-]+(?:Dubbed|ORG)|WEB-?DLP?|WEB-?Rip|Blu-?Ray|BRRip|BDRip|HDRip|HDTC|PreDVD|DVDRip|CAMRip|HDCAM|HDTS|NF[\\s.\\-]*Series|NF[\\s.\\-]*Movie|Prime[\\s.\\-]*Video|PrimeVideo|Jio[\\s.\\-]*Hotstar|Hotstar|Disney\\+?\\s*Hotstar|Sony[\\s.\\-]*LIV|Zee5|MX[\\s.\\-]*Player|Apple[\\s.\\-]*TV\\+?)\\b.*",
    RegexOption.IGNORE_CASE
)
private val HARD_TOKEN_REGEX = Regex(
    "\\b(?:480p|540p|720p|1080p|2160p|4K|8K|UHD|FHD|Full[\\s.\\-]*HD|WEB-?DLP?|WEBRip|WEB[\\s.\\-]*Rip|Blu-?Ray|BRRip|BDRip|HDRip|HDTC|PreDVD|DVDRip|CAMRip|HDCAM|HDTS|DDP?\\s*5\\.1|DD\\s*5\\.1|5\\.1|7\\.1|2\\.0|AAC(?:\\s*[25]\\.[01])?|AC3|EAC3|Atmos|TrueHD|DTS(?:-HD)?|FLAC|x264|x265|H\\.?264|H\\.?265|HEVC|AVC|10[\\s.\\-]*bit|8[\\s.\\-]*bit|ESubs?|E-?Sub|MSubs?|Subbed|Dubbed|Dual[\\s.\\-]*Audio|Multi[\\s.\\-]*Audio|Studio[\\s.\\-]*Dub|Uncut|Unrated|NF[\\s.\\-]*Series|NF[\\s.\\-]*Movie|Netflix|Amazon[\\s.\\-]*Prime|Prime[\\s.\\-]*Video|PrimeVideo|Disney\\+?\\s*Hotstar|Jio[\\s.\\-]*Hotstar|Hotstar|JioCinema|Zee5|SonyLIV|MX[\\s.\\-]*Player|Apple[\\s.\\-]*TV\\+?|Hoichoi|SunNXT|VegaMovies|HDHub4U|4kHDHub|Movies4u|MovieBox|CNCVerse|CNCStreams?|SkymoviesHD|Filmyzilla|Filmywap)\\b",
    RegexOption.IGNORE_CASE
)
private val SOFT_TOKEN_REGEX = Regex(
    "\\b(?:Hindi|English|Eng|Tamil|Telugu|Malayalam|Kannada|Punjabi|Marathi|Gujarati|Bengali|Urdu|Korean|Japanese|Spanish|French|German|Chinese|ORG|HQ|HD|NF|Full\\s+Movie|Added|Complete\\s+Season\\s*\\d+|Season\\s*\\d+|S\\d{1,2}(?:E\\d{1,3})?|Ep(?:isode)?s?\\s*[\\d\\-–]+)\\b",
    RegexOption.IGNORE_CASE
)
private val TRAILING_YEAR_SEASON_REGEX = Regex(
    "(?:\\s*[:|\\-/–—]\\s*|\\s+)(?:(?:Season|Complete\\s+Season)\\s*\\d+|S\\d{1,2}|(?:Hindi|English|Dual|OTT)\\b|202\\d)$",
    RegexOption.IGNORE_CASE
)
private val YEAR_TOKEN_REGEX = Regex("\\b(?:19\\d{2}|20[0-3]\\d)\\b")
private val EMPTY_BRACKETS_REGEX = Regex("\\(\\s*\\)|\\[\\s*\\]|\\{\\s*\\}")
private val ORPHAN_AMP_REGEX = Regex("(?:\\s+&\\s+)(?=$|\\s)")
private val EDGE_PUNCT_REGEX = Regex("^[\\s\\-–—:|/,.&+]+|[\\s\\-–—:|/,.&+]+$")
private val MULTI_SPACE_REGEX = Regex("\\s{2,}")

private val JUNK_HERO_SET = setOf(
    "home", "other", "all", "latest", "trending", "popular",
    "new releases", "featured", "top", "movies", "series", "tv", "hindi",
    "english", "tamil", "telugu", "malayalam", "kannada", "punjabi",
    "bengali", "marathi", "dual audio", "multi audio", "4k", "1080p",
    "720p", "480p", "web-dl", "webdl", "webdlp", "webrip", "bluray",
    "hdrip", "nf series", "netflix", "prime video", "hotstar", "jiohotstar",
    "sonyliv", "zee5", "studio-dub", "5.1", "hevc", "esub", "esubs"
)

fun cleanMediaTitle(rawTitle: String?): String {
    val input = rawTitle?.trim().orEmpty()
    if (input.isEmpty()) return ""

    var cleaned = input
    cleaned = SQUARE_BRACKET_REGEX.replace(cleaned, " ")
    cleaned = CURLY_BRACE_REGEX.replace(cleaned, " ")
    cleaned = PAREN_RELEASE_REGEX.replace(cleaned, " ")
    val hadReleaseSignals = RELEASE_SIGNAL_REGEX.containsMatchIn(input) || input.contains('[')

    if (hadReleaseSignals) {
        cleaned = CUT_BOUNDARY_REGEX.replace(cleaned, "")
        cleaned = HARD_TOKEN_REGEX.replace(cleaned, " ")
        cleaned = SOFT_TOKEN_REGEX.replace(cleaned, " ")
        cleaned = YEAR_TOKEN_REGEX.replace(cleaned, " ")
        var prev: String
        do {
            prev = cleaned
            cleaned = TRAILING_YEAR_SEASON_REGEX.replace(cleaned, "")
            cleaned = EDGE_PUNCT_REGEX.replace(cleaned, "")
        } while (cleaned != prev)
    } else {
        cleaned = HARD_TOKEN_REGEX.replace(cleaned, " ")
    }

    cleaned = EMPTY_BRACKETS_REGEX.replace(cleaned, " ")
    cleaned = ORPHAN_AMP_REGEX.replace(cleaned, " ")
    cleaned = MULTI_SPACE_REGEX.replace(cleaned, " ").trim()
    cleaned = EDGE_PUNCT_REGEX.replace(cleaned, "")
    return cleaned.ifBlank { input }
}

fun isJunkHeroTag(tag: String?): Boolean {
    val t = tag?.trim()?.lowercase().orEmpty()
    if (t.isEmpty()) return true
    if (t in JUNK_HERO_SET) return true
    if (t.startsWith("202") && t.length <= 5) return true
    return HARD_TOKEN_REGEX.containsMatchIn(t)
}
