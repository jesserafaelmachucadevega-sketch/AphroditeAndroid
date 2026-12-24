package com.aphrodite.feature.calendar

import com.aphrodite.core.database.entity.CalendarEventEntity
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** One concrete occurrence of a (possibly recurring) calendar event. */
data class CalendarOccurrence(
    val event: CalendarEventEntity,
    val startAt: Long,
    val endAt: Long,
    val isRecurringInstance: Boolean = false,
)

/**
 * Expands RFC 5545 `RRULE` recurrence rules into concrete occurrences within a requested window.
 *
 * Supports `FREQ` (`DAILY`, `WEEKLY`, `MONTHLY`, `YEARLY`), `INTERVAL`, `COUNT`, `UNTIL`,
 * `BYDAY` (e.g. `MO,WE,FR`), `BYMONTHDAY`, and comma-separated exception dates (`EXDATE`).
 */
object RruleExpander {

    private const val MAX_OCCURRENCES = 2000

    private val DAY_CODES = mapOf(
        "MO" to DayOfWeek.MONDAY,
        "TU" to DayOfWeek.TUESDAY,
        "WE" to DayOfWeek.WEDNESDAY,
        "TH" to DayOfWeek.THURSDAY,
        "FR" to DayOfWeek.FRIDAY,
        "SA" to DayOfWeek.SATURDAY,
        "SU" to DayOfWeek.SUNDAY,
    )

    /** Expands [event] over [[rangeStartMillis], [rangeEndMillis]) in [zone]. */
    fun expand(
        event: CalendarEventEntity,
        rangeStartMillis: Long,
        rangeEndMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<CalendarOccurrence> {
        val rule = event.recurrenceRule?.trim()?.removePrefix("RRULE:")?.takeIf { it.isNotBlank() }
        if (rule == null) {
            return if (event.startAt < rangeEndMillis && event.endAt >= rangeStartMillis) {
                listOf(CalendarOccurrence(event, event.startAt, event.endAt, isRecurringInstance = false))
            } else {
                emptyList()
            }
        }

        val parts = rule.split(';').mapNotNull { token ->
            val idx = token.indexOf('=')
            if (idx <= 0) null
            else token.substring(0, idx).uppercase() to token.substring(idx + 1).trim()
        }.toMap()

        val freq = parts["FREQ"]?.uppercase() ?: return singleIfInRange(event, rangeStartMillis, rangeEndMillis)
        val interval = parts["INTERVAL"]?.toIntOrNull()?.coerceAtLeast(1) ?: 1
        val maxCount = parts["COUNT"]?.toIntOrNull()?.coerceAtLeast(1)
        val untilMillis = parts["UNTIL"]?.let { parseUntilMillis(it, zone) }
        val byDay = parts["BYDAY"]
            ?.split(',')
            ?.mapNotNull { token -> DAY_CODES[token.trim().takeLast(2).uppercase()] }
            ?.toSet()
            ?.takeIf { it.isNotEmpty() }
        val byMonthDay = parts["BYMONTHDAY"]
            ?.split(',')
            ?.mapNotNull { it.trim().toIntOrNull() }
            ?.filter { it in 1..31 }
            ?.toSet()
            ?.takeIf { it.isNotEmpty() }

        val exceptions = parseExceptionDates(event.recurrenceExceptions, zone)
        val durationMs = (event.endAt - event.startAt).coerceAtLeast(0L)
        val eventStart = LocalDateTime.ofInstant(Instant.ofEpochMilli(event.startAt), zone)
        val startTime = eventStart.toLocalTime()
        val effectiveEndMillis = untilMillis?.let { minOf(it, rangeEndMillis) } ?: rangeEndMillis

        val results = mutableListOf<CalendarOccurrence>()
        var emittedTotal = 0

        fun consider(candidateDate: LocalDate): Boolean {
            if (candidateDate.isBefore(eventStart.toLocalDate())) return true
            val startMillis = LocalDateTime.of(candidateDate, startTime).atZone(zone).toInstant().toEpochMilli()
            if (untilMillis != null && startMillis > untilMillis) return false
            if (startMillis >= rangeEndMillis) return false
            if (maxCount != null && emittedTotal >= maxCount) return false
            emittedTotal++
            if (emittedTotal > MAX_OCCURRENCES) return false

            val endMillis = startMillis + durationMs
            if (candidateDate !in exceptions && startMillis < effectiveEndMillis + 1 && endMillis >= rangeStartMillis) {
                results += CalendarOccurrence(
                    event = event,
                    startAt = startMillis,
                    endAt = endMillis,
                    isRecurringInstance = startMillis != event.startAt,
                )
            }
            return true
        }

        when (freq) {
            "DAILY" -> {
                var day = eventStart.toLocalDate()
                while (true) {
                    if (byDay == null || day.dayOfWeek in byDay) {
                        if (!consider(day)) break
                    }
                    day = day.plusDays(interval.toLong())
                    if (day.atStartOfDay(zone).toInstant().toEpochMilli() >= rangeEndMillis) break
                }
            }

            "WEEKLY" -> {
                val targetDays = byDay ?: setOf(eventStart.dayOfWeek)
                // Anchor on Monday of the event's start week so multi-day BYDAY expands in order.
                var weekStart = eventStart.toLocalDate().with(DayOfWeek.MONDAY)
                while (true) {
                    var keepGoing = true
                    for (offset in 0L..6L) {
                        val day = weekStart.plusDays(offset)
                        if (day.dayOfWeek in targetDays && !day.isBefore(eventStart.toLocalDate())) {
                            if (!consider(day)) {
                                keepGoing = false
                                break
                            }
                        }
                    }
                    if (!keepGoing) break
                    weekStart = weekStart.plusWeeks(interval.toLong())
                    if (weekStart.atStartOfDay(zone).toInstant().toEpochMilli() >= rangeEndMillis) break
                }
            }

            "MONTHLY" -> {
                val targetDays = byMonthDay ?: setOf(eventStart.dayOfMonth)
                var ym = YearMonth.from(eventStart.toLocalDate())
                while (true) {
                    var keepGoing = true
                    for (dom in targetDays.sorted()) {
                        if (dom <= ym.lengthOfMonth()) {
                            val day = ym.atDay(dom)
                            if (!day.isBefore(eventStart.toLocalDate())) {
                                if (!consider(day)) {
                                    keepGoing = false
                                    break
                                }
                            }
                        }
                    }
                    if (!keepGoing) break
                    ym = ym.plusMonths(interval.toLong())
                    if (ym.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli() >= rangeEndMillis) break
                }
            }

            "YEARLY" -> {
                var year = eventStart.year
                while (true) {
                    val ym = YearMonth.of(year, eventStart.month)
                    val dom = eventStart.dayOfMonth.coerceAtMost(ym.lengthOfMonth())
                    val day = ym.atDay(dom)
                    if (!consider(day)) break
                    year += interval
                    if (LocalDate.of(year, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli() >= rangeEndMillis) break
                }
            }

            else -> return singleIfInRange(event, rangeStartMillis, rangeEndMillis)
        }

        return results
    }

    /** Formats an RRULE string into a short human-readable badge label. */
    fun describe(rrule: String?): String? {
        val raw = rrule?.trim()?.removePrefix("RRULE:")?.takeIf { it.isNotBlank() } ?: return null
        return when (raw.uppercase()) {
            "FREQ=DAILY" -> "Daily"
            "FREQ=WEEKLY" -> "Weekly"
            "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR" -> "Weekdays"
            "FREQ=MONTHLY" -> "Monthly"
            "FREQ=YEARLY" -> "Yearly"
            else -> {
                val freq = raw.split(';').firstOrNull { it.startsWith("FREQ=", ignoreCase = true) }
                    ?.substringAfter('=')?.lowercase()?.replaceFirstChar { it.uppercase() }
                freq ?: "Repeats"
            }
        }
    }

    private fun singleIfInRange(
        event: CalendarEventEntity,
        rangeStartMillis: Long,
        rangeEndMillis: Long,
    ): List<CalendarOccurrence> =
        if (event.startAt < rangeEndMillis && event.endAt >= rangeStartMillis) {
            listOf(CalendarOccurrence(event, event.startAt, event.endAt, isRecurringInstance = false))
        } else {
            emptyList()
        }

    private fun parseUntilMillis(value: String, zone: ZoneId): Long? {
        val trimmed = value.trim()
        return runCatching {
            when {
                trimmed.endsWith("Z") && trimmed.length >= 16 -> {
                    val fmt = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
                    LocalDateTime.parse(trimmed, fmt).toInstant(ZoneOffset.UTC).toEpochMilli()
                }
                trimmed.contains("T") && trimmed.length >= 15 -> {
                    val fmt = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")
                    LocalDateTime.parse(trimmed.take(15), fmt).atZone(zone).toInstant().toEpochMilli()
                }
                trimmed.length == 8 -> {
                    val date = LocalDate.parse(trimmed, DateTimeFormatter.BASIC_ISO_DATE)
                    date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
                }
                else -> null
            }
        }.getOrNull()
    }

    private fun parseExceptionDates(raw: String?, zone: ZoneId): Set<LocalDate> {
        if (raw.isNullOrBlank()) return emptySet()
        return raw.split(',').mapNotNull { token ->
            val t = token.trim()
            runCatching {
                when {
                    t.length == 10 && t[4] == '-' -> LocalDate.parse(t)
                    t.length >= 8 && t.take(8).all(Char::isDigit) ->
                        LocalDate.parse(t.take(8), DateTimeFormatter.BASIC_ISO_DATE)
                    else -> t.toLongOrNull()?.let { millis ->
                        Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
                    }
                }
            }.getOrNull()
        }.toSet()
    }
}
