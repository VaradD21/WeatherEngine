package com.weatherengine.backend.ai

import com.weatherengine.backend.alert.AlertTimeWindow
import java.time.*
import java.time.temporal.TemporalAdjusters
import java.util.Locale

data class ResolvedDateRange(
    val startAt: Instant,
    val endAt: Instant,
    val timeWindow: AlertTimeWindow,
    val label: String,
    val beyondHorizon: Boolean
)

sealed class DateResolutionResult {
    data class Resolved(val range: ResolvedDateRange) : DateResolutionResult()
    data class Ambiguous(val message: String) : DateResolutionResult()
}

object DateRangeResolver {
    const val FORECAST_HORIZON_DAYS = 16L

    private val MONTHS = mapOf(
        "january" to Month.JANUARY, "jan" to Month.JANUARY,
        "february" to Month.FEBRUARY, "feb" to Month.FEBRUARY,
        "march" to Month.MARCH, "mar" to Month.MARCH,
        "april" to Month.APRIL, "apr" to Month.APRIL,
        "may" to Month.MAY,
        "june" to Month.JUNE, "jun" to Month.JUNE,
        "july" to Month.JULY, "jul" to Month.JULY,
        "august" to Month.AUGUST, "aug" to Month.AUGUST,
        "september" to Month.SEPTEMBER, "sep" to Month.SEPTEMBER, "sept" to Month.SEPTEMBER,
        "october" to Month.OCTOBER, "oct" to Month.OCTOBER,
        "november" to Month.NOVEMBER, "nov" to Month.NOVEMBER,
        "december" to Month.DECEMBER, "dec" to Month.DECEMBER
    )

    private val DAYS_OF_WEEK = mapOf(
        "monday" to DayOfWeek.MONDAY,
        "tuesday" to DayOfWeek.TUESDAY,
        "wednesday" to DayOfWeek.WEDNESDAY,
        "thursday" to DayOfWeek.THURSDAY,
        "friday" to DayOfWeek.FRIDAY,
        "saturday" to DayOfWeek.SATURDAY,
        "sunday" to DayOfWeek.SUNDAY
    )

    fun resolve(text: String, zoneId: ZoneId, clock: Clock = Clock.systemUTC()): DateResolutionResult {
        val lower = text.lowercase(Locale.US)
        val nowInstant = clock.instant()
        val today = LocalDate.ofInstant(nowInstant, zoneId)
        val horizonEnd = nowInstant.plusSeconds(FORECAST_HORIZON_DAYS * 86400L)

        // 1. Specific date range: "between March 10 and March 13" or "March 10 to March 13"
        val rangeRegex = Regex("""(?:between\s+)?([a-z]+)\s+(\d{1,2})(?:st|nd|rd|th)?\s+(?:and|to|-)\s+(?:([a-z]+)\s+)?(\d{1,2})(?:st|nd|rd|th)?""")
        rangeRegex.find(lower)?.let { m ->
            val m1 = MONTHS[m.groupValues[1]]
            val d1 = m.groupValues[2].toIntOrNull()
            val m2 = MONTHS[m.groupValues[3].ifBlank { m.groupValues[1] }]
            val d2 = m.groupValues[4].toIntOrNull()
            if (m1 != null && d1 != null && m2 != null && d2 != null) {
                val startDate = resolveFutureDate(today, m1, d1)
                var endDate = resolveFutureDate(today, m2, d2)
                if (endDate.isBefore(startDate)) endDate = endDate.plusYears(1)
                val start = startDate.atStartOfDay(zoneId).toInstant()
                val end = endDate.plusDays(1).atStartOfDay(zoneId).toInstant().minusSeconds(1)
                return DateResolutionResult.Resolved(
                    ResolvedDateRange(start, end, AlertTimeWindow.CUSTOM_RANGE, "$startDate to $endDate", start.isAfter(horizonEnd))
                )
            }
        }

        // 2. Single specific date: "on March 10" / "March 10"
        val singleRegex = Regex("""\b([a-z]+)\s+(\d{1,2})(?:st|nd|rd|th)?\b""")
        singleRegex.find(lower)?.let { m ->
            val month = MONTHS[m.groupValues[1]]
            val day = m.groupValues[2].toIntOrNull()
            if (month != null && day != null) {
                val date = resolveFutureDate(today, month, day)
                val (start, end) = applyTimeOfDay(date, lower, zoneId)
                return DateResolutionResult.Resolved(
                    ResolvedDateRange(start, end, AlertTimeWindow.CUSTOM_RANGE, date.toString(), start.isAfter(horizonEnd))
                )
            }
        }

        // 3. Relative expressions
        return when {
            lower.contains("day after tomorrow") -> {
                val d = today.plusDays(2)
                val (start, end) = applyTimeOfDay(d, lower, zoneId)
                DateResolutionResult.Resolved(ResolvedDateRange(start, end, AlertTimeWindow.CUSTOM_RANGE, d.toString(), start.isAfter(horizonEnd)))
            }
            lower.contains("tomorrow") -> {
                val d = today.plusDays(1)
                val (start, end) = applyTimeOfDay(d, lower, zoneId)
                DateResolutionResult.Resolved(ResolvedDateRange(start, end, AlertTimeWindow.TOMORROW, d.toString(), start.isAfter(horizonEnd)))
            }
            lower.contains("today") || lower.contains("tonight") || lower.contains("now") -> {
                val (start, end) = applyTimeOfDay(today, lower, zoneId)
                DateResolutionResult.Resolved(ResolvedDateRange(start, end, AlertTimeWindow.TODAY, today.toString(), false))
            }
            lower.contains("next week") -> {
                val startDate = today.with(TemporalAdjusters.next(DayOfWeek.MONDAY))
                val endDate = startDate.plusDays(6)
                val start = startDate.atStartOfDay(zoneId).toInstant()
                val end = endDate.plusDays(1).atStartOfDay(zoneId).toInstant().minusSeconds(1)
                DateResolutionResult.Resolved(ResolvedDateRange(start, end, AlertTimeWindow.CUSTOM_RANGE, "$startDate to $endDate", start.isAfter(horizonEnd)))
            }
            lower.contains("this weekend") -> {
                val sat = if (today.dayOfWeek == DayOfWeek.SATURDAY || today.dayOfWeek == DayOfWeek.SUNDAY) today
                else today.with(TemporalAdjusters.next(DayOfWeek.SATURDAY))
                val sun = if (sat.dayOfWeek == DayOfWeek.SUNDAY) sat else sat.plusDays(1)
                val start = sat.atStartOfDay(zoneId).toInstant()
                val end = sun.plusDays(1).atStartOfDay(zoneId).toInstant().minusSeconds(1)
                DateResolutionResult.Resolved(ResolvedDateRange(start, end, AlertTimeWindow.CUSTOM_RANGE, "$sat to $sun", start.isAfter(horizonEnd)))
            }
            lower.contains("next weekend") -> {
                val thisSat = today.with(TemporalAdjusters.nextOrSame(DayOfWeek.SATURDAY))
                val nextSat = thisSat.plusWeeks(1)
                val nextSun = nextSat.plusDays(1)
                val start = nextSat.atStartOfDay(zoneId).toInstant()
                val end = nextSun.plusDays(1).atStartOfDay(zoneId).toInstant().minusSeconds(1)
                DateResolutionResult.Resolved(ResolvedDateRange(start, end, AlertTimeWindow.CUSTOM_RANGE, "$nextSat to $nextSun", start.isAfter(horizonEnd)))
            }
            lower.contains("next month") -> {
                val firstOfNextMonth = today.plusMonths(1).withDayOfMonth(1)
                val endOfNextMonth = firstOfNextMonth.plusMonths(1).minusDays(1)
                val start = firstOfNextMonth.atStartOfDay(zoneId).toInstant()
                val end = endOfNextMonth.plusDays(1).atStartOfDay(zoneId).toInstant().minusSeconds(1)
                DateResolutionResult.Resolved(ResolvedDateRange(start, end, AlertTimeWindow.CUSTOM_RANGE, "$firstOfNextMonth to $endOfNextMonth", start.isAfter(horizonEnd)))
            }
            DAYS_OF_WEEK.keys.any { lower.contains(it) } -> {
                val matchedDays = DAYS_OF_WEEK.entries.filter { lower.contains(it.key) }.map { it.value }
                val firstTarget = today.with(TemporalAdjusters.next(matchedDays.first()))
                val lastTarget = if (matchedDays.size > 1) {
                    var d = firstTarget
                    val second = matchedDays.last()
                    while (d.dayOfWeek != second) d = d.plusDays(1)
                    d
                } else firstTarget
                val start = firstTarget.atStartOfDay(zoneId).toInstant()
                val end = lastTarget.plusDays(1).atStartOfDay(zoneId).toInstant().minusSeconds(1)
                DateResolutionResult.Resolved(ResolvedDateRange(start, end, AlertTimeWindow.CUSTOM_RANGE, "$firstTarget to $lastTarget", start.isAfter(horizonEnd)))
            }
            else -> DateResolutionResult.Ambiguous("For which date or date range should I check or set this alert? (e.g., today, tomorrow, next week, or March 10–13)")
        }
    }

    private fun resolveFutureDate(today: LocalDate, month: Month, day: Int): LocalDate {
        val candidate = runCatching { LocalDate.of(today.year, month, day) }
            .getOrElse { LocalDate.of(today.year, month, 1).plusDays((day - 1).toLong()) }
        return if (candidate.isBefore(today)) candidate.plusYears(1) else candidate
    }

    private fun applyTimeOfDay(date: LocalDate, lower: String, zoneId: ZoneId): Pair<Instant, Instant> {
        return when {
            lower.contains("morning") -> date.atTime(6, 0).atZone(zoneId).toInstant() to date.atTime(12, 0).atZone(zoneId).toInstant()
            lower.contains("afternoon") -> date.atTime(12, 0).atZone(zoneId).toInstant() to date.atTime(17, 0).atZone(zoneId).toInstant()
            lower.contains("evening") -> date.atTime(17, 0).atZone(zoneId).toInstant() to date.atTime(21, 0).atZone(zoneId).toInstant()
            lower.contains("night") || lower.contains("tonight") -> date.atTime(21, 0).atZone(zoneId).toInstant() to date.plusDays(1).atTime(6, 0).atZone(zoneId).toInstant()
            else -> date.atStartOfDay(zoneId).toInstant() to date.plusDays(1).atStartOfDay(zoneId).toInstant().minusSeconds(1)
        }
    }
}
