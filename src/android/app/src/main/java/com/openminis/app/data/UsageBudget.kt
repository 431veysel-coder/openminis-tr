package com.openminis.app.data

/**
 * [T-usage-budget] Bütçe eşikleri, aralık sınırları, CSV kaçışı ve özet
 * parçaları — saf Kotlin, Android'siz, birim testte doğrudan koşar.
 */
enum class BudgetLevel { OK, WARN, EXCEEDED, UNSET }

data class UsageBudget(
    /** Aylık üst sınır (USD); 0 = tanımsız. */
    val monthlyUsd: Double = 0.0,
    /** Uyarı eşiği (0..100, yüzde); 0 = %80 varsayılanı. */
    val warnPercent: Double = 80.0,
) {
    fun isSet(): Boolean = monthlyUsd > 0.0
    fun warnAtUsd(): Double = monthlyUsd * (if (warnPercent <= 0.0) 80.0 else warnPercent) / 100.0
}

/** Harcanan tutar → bütçe düzeyi. Tanımsız bütçe OK değil UNSET döner. */
fun budgetLevel(spentUsd: Double, budget: UsageBudget): BudgetLevel {
    if (!budget.isSet()) return BudgetLevel.UNSET
    if (spentUsd >= budget.monthlyUsd) return BudgetLevel.EXCEEDED
    if (spentUsd >= budget.warnAtUsd()) return BudgetLevel.WARN
    return BudgetLevel.OK
}

/** Bütçe kullanım yüzdesi (0..∞); bütçe tanımsızsa null. */
fun budgetPercent(spentUsd: Double, budget: UsageBudget): Double? =
    if (!budget.isSet()) null else spentUsd / budget.monthlyUsd * 100.0

/**
 * Tarih aralığı → [startMs, endMs) sınırları; [nowMs] verilen "şimdi"dir ki
 * test edilebilsin. "Geçen ay" ve "Bu ay" takvim ayına hizalıdır.
 */
enum class UsageRangePreset(val label: String) {
    YESTERDAY("Dün"),
    THIS_WEEK("Bu hafta"),
    THIS_MONTH("Bu ay"),
    LAST_MONTH("Geçen ay"),
    CUSTOM("Özel"),
}

data class UsageBounds(val startMs: Long, val endMs: Long) {
    fun contains(ts: Long): Boolean = ts >= startMs && ts < endMs
    fun days(): Long = ((endMs - startMs) / 86_400_000L).coerceAtLeast(1)
}

object UsageRangeBounds {

    private const val DAY_MS = 86_400_000L

    /** Yerel gün başı (UTC'den bağımsız: gün sınırını [zoneOffsetMs] kaydırır). */
    private fun dayStart(ms: Long, zoneOffsetMs: Long): Long =
        Math.floorDiv(ms + zoneOffsetMs, DAY_MS) * DAY_MS - zoneOffsetMs

    /**
     * [preset] için [startMs, endMs). Bu hafta = pazartesi başından bugün sonu;
     * bu ay = ayın 1'i; geçen ay = önceki ayın 1'i → bu ayın 1'i.
     */
    fun bounds(
        preset: UsageRangePreset,
        nowMs: Long,
        zoneOffsetMs: Long = 0L,
        customStartMs: Long = 0L,
        customEndMs: Long = 0L,
    ): UsageBounds {
        val day = dayStart(nowMs, zoneOffsetMs)
        val end = day + DAY_MS
        return when (preset) {
            UsageRangePreset.YESTERDAY -> UsageBounds(day - DAY_MS, day)
            UsageRangePreset.THIS_WEEK -> {
                // Pazartesi = 0; 1970-01-01 penceresi (perşembe) için ofset 3.
                val dow = Math.floorMod((day + zoneOffsetMs) / DAY_MS + 3, 7L).toInt()
                UsageBounds(day - dow * DAY_MS, end)
            }
            UsageRangePreset.THIS_MONTH -> {
                val (y, m) = yearMonth(day + zoneOffsetMs)
                val start = monthStart(y, m, zoneOffsetMs)
                UsageBounds(start, monthStart(y, m + 1, zoneOffsetMs))
            }
            UsageRangePreset.LAST_MONTH -> {
                val (y, m) = yearMonth(day + zoneOffsetMs)
                UsageBounds(monthStart(y, m - 1, zoneOffsetMs), monthStart(y, m, zoneOffsetMs))
            }
            UsageRangePreset.CUSTOM -> {
                val s = if (customStartMs > 0) dayStart(customStartMs, zoneOffsetMs) else day
                val e = if (customEndMs > 0) dayStart(customEndMs, zoneOffsetMs) + DAY_MS else end
                UsageBounds(minOf(s, e - DAY_MS), maxOf(e, s + DAY_MS))
            }
        }
    }

    /** Gün eksenine göre (yıl, ay 1..12) — saf tamsayı aritmetiği. */
    private fun yearMonth(ms: Long): Pair<Int, Int> {
        // 1970-01-01'den gün sayısı; civil_from_days (Howard Hinnant) algoritması.
        var z = Math.floorDiv(ms, DAY_MS) + 719468L
        val era = (if (z >= 0) z else z - 146096) / 146097
        val doe = z - era * 146097
        val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
        val y = yoe + era * 400
        val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
        val mp = (5 * doy + 2) / 153
        val d = doy - (153 * mp + 2) / 5 + 1
        val m = if (mp < 10) mp + 3 else mp - 9
        val year = if (m <= 2) y + 1 else y
        return (year.toInt() to m.toInt())
    }

    private fun monthStart(year: Int, month: Int, zoneOffsetMs: Long): Long {
        var y = year
        var m = month
        while (m <= 0) { m += 12; y -= 1 }
        while (m > 12) { m -= 12; y += 1 }
        // days_from_civil
        val yy = (y - if (m <= 2) 1 else 0).toLong()
        val era = (if (yy >= 0) yy else yy - 399) / 400
        val yoe = yy - era * 400
        val mp = m + if (m > 2) -3 else 9
        val doy = (153L * mp + 2) / 5 + 1L - 1L
        val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
        val days = era * 146097 + doe - 719468L
        return days * DAY_MS - zoneOffsetMs
    }
}

/** CSV dışa aktarma: BOM + RFC 4180 kaçışı. */
object UsageCsv {

    private const val BOM = "\uFEFF"

    fun escape(value: String): String {
        val needsQuote = value.contains(',') || value.contains('"') || value.contains('\n') || value.contains('\r')
        return if (needsQuote) "\"" + value.replace("\"", "\"\"") + "\"" else value
    }

    fun row(vararg cells: String): String = cells.joinToString(",") { escape(it) }

    /** Başlık + satırlar; BOM UTF-8 Excel uyumu için. */
    fun build(header: List<String>, rows: List<List<String>>): String =
        BOM + (listOf(row(*header.toTypedArray())) + rows.map { row(*it.toTypedArray()) })
            .joinToString("\r\n")
}
