package com.nuvio.app.features.streams

private val dashTagRegex = Regex(
    """(?i)(?:^|[\s|•\-/\[\(])(?:mpeg-?dash|dash|mpd)(?:$|[\s|•\-/\]\)])""",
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
