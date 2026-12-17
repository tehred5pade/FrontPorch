package io.tehred5pade.frontporch.data.util

data class ShortCandidate(
    val videoId: String,
    val title: String,
    val channelId: String,
    val viewCount: Long?,
    val durationSeconds: Int?
)

private val HASHTAG_REGEX = Regex("#\\w+")

/** Parses pivot/lockup view-count text ("1.8M views", "850K views", "12,345 views"). */
fun parseShortViewCount(text: String?): Long? {
    val match = Regex("""([\d,.]+)\s*([kmb])?""", RegexOption.IGNORE_CASE)
        .find(text?.trim()?.lowercase() ?: return null) ?: return null
    val number = match.groupValues[1].replace(",", "").toDoubleOrNull() ?: return null
    val multiplier = when (match.groupValues[2]) {
        "k" -> 1_000.0
        "m" -> 1_000_000.0
        "b" -> 1_000_000_000.0
        else -> 1.0
    }
    return (number * multiplier).toLong()
}

fun isLikelySpam(
    item: ShortCandidate,
    blockedChannels: Set<String>,
    recentChannelCounts: Map<String, Int>,
    isSubscribed: Boolean
): Boolean {
    if (item.channelId in blockedChannels) return true

    // Prevent one spam channel from flooding the swipe queue
    if ((recentChannelCounts[item.channelId] ?: 0) >= 2) return true

    // Filter out micro-loops (<7s) or misclassified long videos (>180s)
    val duration = item.durationSeconds
    if (duration != null && (duration < 7 || duration > 180)) return true

    // Minimum engagement gate (skip for subscribed channels)
    val views = item.viewCount
    if (!isSubscribed && views != null && views < 15_000L) return true

    // Hashtag-stuffing check (e.g., "#shorts #viral #fyp #trending #funny")
    val hashtagCount = HASHTAG_REGEX.findAll(item.title).count()
    if (hashtagCount >= 4) return true

    // Excessive ALL-CAPS bait titles
    val letters = item.title.filter { it.isLetter() }
    if (letters.length >= 12) {
        val upperRatio = letters.count { it.isUpperCase() }.toFloat() / letters.length
        if (upperRatio > 0.75f) return true
    }

    return false
}
