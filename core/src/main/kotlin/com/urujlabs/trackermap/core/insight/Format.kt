package com.urujlabs.trackermap.core.insight

import java.util.Locale

/** Short, human numbers for sentences and cards. */
object Format {
    fun bytes(b: Long): String = when {
        b < 1_000 -> "$b B"
        b < 1_000_000 -> String.format(Locale.US, "%.0f KB", b / 1_000.0)
        b < 10_000_000 -> String.format(Locale.US, "%.1f MB", b / 1_000_000.0)
        b < 1_000_000_000 -> String.format(Locale.US, "%.0f MB", b / 1_000_000.0)
        else -> String.format(Locale.US, "%.2f GB", b / 1_000_000_000.0)
    }

    /** 1,234,567: grouped in thousands, in full. */
    fun count(n: Long): String = String.format(Locale.US, "%,d", n)

    /**
     * Money in the person's currency symbol. ₹ uses Indian grouping (₹1,23,456); others group in
     * thousands (£1,234). Decimals only below 10.
     */
    fun money(amount: Double, symbol: String): String {
        if (symbol == "₹") return rupees(amount)
        if (amount < 10) return symbol + String.format(Locale.US, "%.2f", amount)
        return symbol + String.format(Locale.US, "%,d", Math.round(amount))
    }

    /** ₹ with Indian grouping: ₹1,23,456. Paise only below ₹10. */
    fun rupees(amount: Double): String {
        if (amount < 10) return "₹" + String.format(Locale.US, "%.2f", amount)
        val whole = Math.round(amount)
        val s = whole.toString()
        if (s.length <= 3) return "₹$s"
        val last3 = s.takeLast(3)
        val rest = s.dropLast(3).reversed().chunked(2).joinToString(",").reversed()
        return "₹$rest,$last3"
    }

    fun minutesAgo(nowMs: Long, thenMs: Long): String {
        val m = (nowMs - thenMs) / 60_000
        return when {
            m < 1 -> "just now"
            m < 60 -> "$m min ago"
            m < 60 * 24 -> "${m / 60} h ago"
            else -> { val d = m / (60 * 24); if (d == 1L) "1 day ago" else "$d days ago" }
        }
    }

    fun duration(ms: Long): String {
        val s = ms / 1000
        return when {
            s < 60 -> "$s seconds"
            s < 3600 -> "${s / 60} minutes"
            else -> "${s / 3600} h ${(s % 3600) / 60} min"
        }
    }

    fun plural(n: Int, one: String, many: String = one + "s") = "$n ${if (n == 1) one else many}"
}
