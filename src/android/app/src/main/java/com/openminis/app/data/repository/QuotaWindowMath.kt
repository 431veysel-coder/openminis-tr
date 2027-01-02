package com.openminis.app.data.repository

import com.openminis.app.data.model.ModelGroup

/**
 * [T-routing-strategy-x-fix] Result of a quota-window edit, with the window
 * already re-armed: [remaining] refills to [total] and [resetAt] moves to the
 * edit time plus [periodMs].
 */
data class EditedQuotaWindow(
    val total: Int?,
    val periodMs: Long?,
    val resetAt: Long,
    val remaining: Int?,
)

/**
 * [FIX-quota-calendar] Takvim tabanlı kota sıfırlama: "her gün 00:00", "sonraki pazartesi",
 * "ayın 1'i". Sağlayıcı kotası genelde kayan pencere değil TAKVİM sınırında sıfırlanır;
 * kayan süre (now + period) yanlış ana denk gelir. Saf fonksiyon — JVM testinde koşar.
 */
fun calendarResetAt(nowMs: Long, calendar: String, zone: java.util.TimeZone = java.util.TimeZone.getDefault()): Long {
    val cal = java.util.Calendar.getInstance(zone).apply { timeInMillis = nowMs }
    when (calendar.lowercase()) {
        "day", "daily", "gunluk" -> {
            cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
            cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
            cal.set(java.util.Calendar.MINUTE, 0)
            cal.set(java.util.Calendar.SECOND, 0)
            cal.set(java.util.Calendar.MILLISECOND, 0)
        }
        "week", "weekly", "haftalik" -> {
            val dow = cal.get(java.util.Calendar.DAY_OF_WEEK)
            val add = ((java.util.Calendar.MONDAY - dow + 7) % 7).let { if (it == 0) 7 else it }
            cal.add(java.util.Calendar.DAY_OF_YEAR, add)
            cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
            cal.set(java.util.Calendar.MINUTE, 0)
            cal.set(java.util.Calendar.SECOND, 0)
            cal.set(java.util.Calendar.MILLISECOND, 0)
        }
        "month", "monthly", "aylik" -> {
            cal.add(java.util.Calendar.MONTH, 1)
            cal.set(java.util.Calendar.DAY_OF_MONTH, 1)
            cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
            cal.set(java.util.Calendar.MINUTE, 0)
            cal.set(java.util.Calendar.SECOND, 0)
            cal.set(java.util.Calendar.MILLISECOND, 0)
        }
        else -> return nowMs
    }
    return cal.timeInMillis
}

/**
 * [T-routing-strategy-x-fix] Quota-window editor math, pure and JVM-testable.
 * Parses the two editor buffers, merges them onto the group's current window
 * values, and returns the re-armed window only when something actually
 * changed — null means "nothing to persist". Editing either value re-arms
 * the whole window (remaining = total, resetAt = now + period).
 */
fun editedQuotaWindow(
    current: ModelGroup,
    totalText: String,
    periodHoursText: String,
    nowMs: Long,
): EditedQuotaWindow? {
    val parsedTotal = totalText.toIntOrNull()?.takeIf { it > 0 }
    val parsedHours = periodHoursText.toIntOrNull()?.takeIf { it > 0 }
    if (parsedTotal == null && parsedHours == null) return null
    val newTotal = parsedTotal ?: current.quotaWindowTotal
    val newPeriodMs = parsedHours?.times(3_600_000L)
        ?: (current.quotaWindowPeriodMs ?: 0L).takeIf { it > 0 }
    if (newTotal == current.quotaWindowTotal && newPeriodMs == current.quotaWindowPeriodMs) return null
    return EditedQuotaWindow(
        total = newTotal,
        periodMs = newPeriodMs,
        resetAt = nowMs + (newPeriodMs ?: 3_600_000L),
        remaining = newTotal,
    )
}
