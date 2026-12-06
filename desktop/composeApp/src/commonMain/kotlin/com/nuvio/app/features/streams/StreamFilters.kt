package com.nuvio.app.features.streams

private val dashTagRegex = Regex(
    """(?i)(?:^|[\s|•\-/\[\(])(?:mpeg-?dash|dash|mpd)(?:$|[\s|•\-/\]\)])""",
)

private val donationStreamRegex = Regex(
    """(?i)\b(?:donate|donation|patreon|ko-fi|kofi|buymeacoffee|buy me a coffee|paypal\.me|support(?:ers?|ing)?\s+(?:this|the|us)|subscribe\s+now|join\s+telegram|t\.me/)\b""",
)

internal fun isDashStream(
    name: String?,
    title: String?,
    description: String?,
    url: String?,
): Boolean {
    val normalizedUrl = url?.trim()?.lowercase().orEmpty()
    if (
        normalizedUrl.contains(".mpd") ||
        normalizedUrl.contains("/dash/") ||
        normalizedUrl.contains("format=dash") ||
        normalizedUrl.contains("type=dash")
    ) {
        return true
    }
    return listOfNotNull(name, title, description).any { dashTagRegex.containsMatchIn(it) }
}

internal fun isPromotionalOrDonationStream(
    name: String?,
    title: String?,
    description: String?,
    url: String?,
    externalUrl: String?,
): Boolean {
    val combined = listOfNotNull(name, title, description, url, externalUrl)
    return combined.any { donationStreamRegex.containsMatchIn(it) }
}
