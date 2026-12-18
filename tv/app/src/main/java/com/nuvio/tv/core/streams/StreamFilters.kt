package com.nuvio.tv.core.streams

import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBadge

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

    private data class StickerBadgeSpec(
        val regex: Regex,
        val label: String,
        val tagColor: String,
        val borderColor: String,
        val textColor: String = "#FFFFFF"
    )

    private val HDR_BADGE_SPECS = listOf(
        StickerBadgeSpec(Regex("\\b(?:dolby[\\s._-]*vision|dovi|dv)\\b", RegexOption.IGNORE_CASE), "Dolby Vision", "#1E1B4B", "#818CF8", "#E0E7FF"),
        StickerBadgeSpec(Regex("\\bhdr10\\+\\b", RegexOption.IGNORE_CASE), "HDR10+", "#78350F", "#FBBF24", "#FEF3C7"),
        StickerBadgeSpec(Regex("\\bhdr10\\b", RegexOption.IGNORE_CASE), "HDR10", "#78350F", "#F59E0B", "#FEF3C7"),
        StickerBadgeSpec(Regex("\\bhdr\\b", RegexOption.IGNORE_CASE), "HDR", "#78350F", "#F59E0B", "#FEF3C7")
    )

    private val FORMAT_BADGE_SPECS = listOf(
        StickerBadgeSpec(Regex("\\b10[\\s._-]*bit\\b", RegexOption.IGNORE_CASE), "10-bit", "#1F2937", "#4B5563", "#F3F4F6"),
        StickerBadgeSpec(Regex("\\b(?:hevc|x265|h\\.?265)\\b", RegexOption.IGNORE_CASE), "HEVC", "#1E293B", "#475569", "#E2E8F0"),
        StickerBadgeSpec(Regex("\\bav1\\b", RegexOption.IGNORE_CASE), "AV1", "#1E293B", "#475569", "#E2E8F0"),
        StickerBadgeSpec(Regex("\\b(?:avc|x264|h\\.?264)\\b", RegexOption.IGNORE_CASE), "H.264", "#1E293B", "#475569", "#E2E8F0"),
        StickerBadgeSpec(Regex("\\bremux\\b", RegexOption.IGNORE_CASE), "REMUX", "#3B0764", "#A855F7", "#F3E8FF"),
        StickerBadgeSpec(Regex("\\b(?:blu[\\s._-]*ray|bdrip)\\b", RegexOption.IGNORE_CASE), "BluRay", "#172554", "#3B82F6", "#DBEAFE"),
        StickerBadgeSpec(Regex("\\bweb[\\s._-]*dl\\b", RegexOption.IGNORE_CASE), "WEB-DL", "#0F172A", "#38BDF8", "#E0F2FE"),
        StickerBadgeSpec(Regex("\\bweb[\\s._-]*rip\\b", RegexOption.IGNORE_CASE), "WEBRip", "#0F172A", "#38BDF8", "#E0F2FE"),
        StickerBadgeSpec(Regex("\\b(?:dolby[\\s._-]*atmos|atmos)\\b", RegexOption.IGNORE_CASE), "Atmos", "#064E3B", "#10B981", "#D1FAE5"),
        StickerBadgeSpec(Regex("\\btrue[\\s._-]*hd\\b", RegexOption.IGNORE_CASE), "TrueHD", "#064E3B", "#10B981", "#D1FAE5"),
        StickerBadgeSpec(Regex("\\b(?:ddp[\\s._+\\-]*5\\.?1|eac3|dd\\+)\\b", RegexOption.IGNORE_CASE), "DD+ 5.1", "#134E4A", "#14B8A6", "#CCFBF1")
    )

    private val NEGATIVE_SUB_PATTERN = Regex("\\bno\\s+(?:included\\s+)?subtitles?\\b|🙊", RegexOption.IGNORE_CASE)
    private val POSITIVE_SUB_PATTERN = Regex("\\b(?:included\\s+subtitles?|esubs?|softsubs?|multi[\\s._-]*subs?)\\b", RegexOption.IGNORE_CASE)
    private val MKV_CONTAINER_REGEX = Regex("\\.mkv(?:$|[/?#&])|\\bmkv\\b|matroska", RegexOption.IGNORE_CASE)
    private val MP4_CONTAINER_REGEX = Regex("\\.mp4(?:$|[/?#&])|\\bmp4\\b|video/mp4|mpeg4", RegexOption.IGNORE_CASE)

    private fun qualityStickerColors(quality: String): Pair<String, String> = when (quality) {
        "4K" -> "#6D28D9" to "#A78BFA"
        "1440p" -> "#4F46E5" to "#818CF8"
        "1080p" -> "#1D4ED8" to "#60A5FA"
        "720p" -> "#0E7490" to "#22D3EE"
        "HD" -> "#0F766E" to "#2DD4BF"
        else -> "#334155" to "#64748B"
    }

    fun extractBuiltInBadges(stream: Stream): List<StreamBadge> {
        val badges = mutableListOf<StreamBadge>()
        val quality = extractQuality(stream)
        val (qColor, qBorder) = qualityStickerColors(quality)
        badges += StreamBadge(
            name = quality,
            tagColor = qColor,
            tagStyle = StreamBadge.STYLE_LABEL,
            textColor = "#FFFFFF",
            borderColor = qBorder
        )
        val combined = listOfNotNull(
            stream.quality,
            stream.name,
            stream.title,
            stream.description,
            stream.behaviorHints?.filename
        ).joinToString(" ")

        HDR_BADGE_SPECS.firstOrNull { spec ->
            if (spec.label == "HDR" && badges.any { it.name.startsWith("HDR") }) false
            else spec.regex.containsMatchIn(combined)
        }?.let { spec ->
            badges += StreamBadge(
                name = spec.label,
                tagColor = spec.tagColor,
                tagStyle = StreamBadge.STYLE_LABEL,
                textColor = spec.textColor,
                borderColor = spec.borderColor
            )
        }

        FORMAT_BADGE_SPECS.forEach { spec ->
            if (spec.regex.containsMatchIn(combined)) {
                badges += StreamBadge(
                    name = spec.label,
                    tagColor = spec.tagColor,
                    tagStyle = StreamBadge.STYLE_LABEL,
                    textColor = spec.textColor,
                    borderColor = spec.borderColor
                )
            }
        }

        val containerSourceText = listOfNotNull(
            stream.url,
            stream.externalUrl,
            stream.behaviorHints?.filename,
            stream.behaviorHints?.bingeGroup,
            stream.name,
            stream.title,
            stream.description
        ).joinToString(" ")
        if (isDashStream(stream)) {
            badges += StreamBadge(
                name = "DASH",
                tagColor = "#7C2D12",
                tagStyle = StreamBadge.STYLE_LABEL,
                textColor = "#FFEDD5",
                borderColor = "#F97316"
            )
        }
        if (MKV_CONTAINER_REGEX.containsMatchIn(containerSourceText)) {
            badges += StreamBadge(
                name = "MKV",
                tagColor = "#4C1D95",
                tagStyle = StreamBadge.STYLE_LABEL,
                textColor = "#EDE9FE",
                borderColor = "#A78BFA"
            )
        }
        if (MP4_CONTAINER_REGEX.containsMatchIn(containerSourceText)) {
            badges += StreamBadge(
                name = "MP4",
                tagColor = "#0C4A6E",
                tagStyle = StreamBadge.STYLE_LABEL,
                textColor = "#E0F2FE",
                borderColor = "#38BDF8"
            )
        }

        val rawMeta = listOfNotNull(stream.title, stream.description, stream.name).joinToString("\n")
        if (!stream.subtitles.isNullOrEmpty() || (!NEGATIVE_SUB_PATTERN.containsMatchIn(rawMeta) && POSITIVE_SUB_PATTERN.containsMatchIn(rawMeta))) {
            badges += StreamBadge(
                name = "Subs",
                tagColor = "#312E81",
                tagStyle = StreamBadge.STYLE_LABEL,
                textColor = "#E0E7FF",
                borderColor = "#6366F1"
            )
        }

        return badges.distinctBy { it.name.lowercase() }
    }
}
