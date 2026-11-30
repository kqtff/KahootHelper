package com.kqtff.kahoothelper

/**
 * Groq's usage limits, read from the x-ratelimit-* headers it sends with each response.
 * "Requests" is the daily request allowance; "tokens" is the per-minute token allowance.
 * Reset times are absolute (epoch ms). Any field can be null if Groq didn't send it.
 */
data class RateLimits(
    val requestsLimit: Long?,
    val requestsRemaining: Long?,
    val requestsResetAt: Long?,
    val tokensLimit: Long?,
    val tokensRemaining: Long?,
    val tokensResetAt: Long?,
    val updatedAt: Long,
) {
    companion object {
        fun fromHeaders(header: (String) -> String?): RateLimits? {
            val now = System.currentTimeMillis()
            val l = RateLimits(
                requestsLimit = header("x-ratelimit-limit-requests")?.trim()?.toLongOrNull(),
                requestsRemaining = header("x-ratelimit-remaining-requests")?.trim()?.toLongOrNull(),
                requestsResetAt = parseDurationMs(header("x-ratelimit-reset-requests"))?.let { now + it },
                tokensLimit = header("x-ratelimit-limit-tokens")?.trim()?.toLongOrNull(),
                tokensRemaining = header("x-ratelimit-remaining-tokens")?.trim()?.toLongOrNull(),
                tokensResetAt = parseDurationMs(header("x-ratelimit-reset-tokens"))?.let { now + it },
                updatedAt = now,
            )
            return if (l.requestsLimit == null && l.tokensLimit == null) null else l
        }

        private val DURATION_PART = Regex("""(\d+(?:\.\d+)?)(ms|h|m|s)""")

        /** Parses Groq's reset format, such as "2m59.56s", "7.66s" or "1h2m". */
        fun parseDurationMs(s: String?): Long? {
            if (s.isNullOrBlank()) return null
            var total = 0.0
            var found = false
            for (m in DURATION_PART.findAll(s)) {
                found = true
                val v = m.groupValues[1].toDouble()
                total += when (m.groupValues[2]) {
                    "h" -> v * 3_600_000
                    "m" -> v * 60_000
                    "s" -> v * 1_000
                    else -> v
                }
            }
            return if (found) total.toLong() else null
        }

        /** "3h 12m", "4m 05s", "9s", "now". */
        fun formatDuration(ms: Long): String {
            if (ms <= 0) return "now"
            val s = ms / 1000
            val h = s / 3600
            val m = (s % 3600) / 60
            val sec = s % 60
            return when {
                h > 0 -> "${h}h ${m}m"
                m > 0 -> "${m}m ${"%02d".format(sec)}s"
                else -> "${sec}s"
            }
        }

        /** "just now", "5 min ago", "2 h ago", "3 days ago". */
        fun formatAgo(ms: Long): String {
            val s = (System.currentTimeMillis() - ms) / 1000
            return when {
                s < 45 -> "just now"
                s < 3600 -> "${(s + 30) / 60} min ago"
                s < 86_400 -> "${s / 3600} h ago"
                else -> "${s / 86_400} days ago"
            }
        }
    }
}
