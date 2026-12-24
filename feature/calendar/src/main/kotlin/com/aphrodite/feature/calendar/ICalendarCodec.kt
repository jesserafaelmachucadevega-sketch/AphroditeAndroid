package com.aphrodite.feature.calendar

import com.aphrodite.core.database.entity.CalendarEventEntity
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.UUID

/** Parsed VEVENT fields from an iCalendar (`.ics`) payload. */
data class ParsedVEvent(
    val uid: String,
    val summary: String,
    val description: String?,
    val location: String?,
    val startAt: Long,
    val endAt: Long,
    val isAllDay: Boolean,
    val isUtc: Boolean,
    val timezone: String?,
    val recurrenceRule: String?,
    val recurrenceExceptions: String?,
    val status: String?,
)

/**
 * Minimal RFC 5545 iCalendar (`VCALENDAR` / `VEVENT`) parser and serializer for CalDAV sync.
 *
 * Handles line unfolding (CRLF + space/tab), escaped characters (`\n`, `\,`, `\;`, `\\`),
 * `VALUE=DATE` all-day timestamps, UTC `Z` timestamps, and `TZID=` local timestamps.
 */
object ICalendarCodec {

    private val UTC_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'")
    private val LOCAL_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")

    fun parseEvents(ics: String, defaultZone: ZoneId = ZoneId.systemDefault()): List<ParsedVEvent> {
        val lines = unfoldLines(ics)
        val events = mutableListOf<ParsedVEvent>()
        var inEvent = false
        val props = mutableListOf<Pair<String, String>>()

        for (line in lines) {
            val trimmed = line.trim()
            when {
                trimmed.equals("BEGIN:VEVENT", ignoreCase = true) -> {
                    inEvent = true
                    props.clear()
                }
                trimmed.equals("END:VEVENT", ignoreCase = true) -> {
                    if (inEvent) {
                        buildEvent(props, defaultZone)?.let { events += it }
                    }
                    inEvent = false
                    props.clear()
                }
                inEvent -> {
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        val key = line.substring(0, colon).trim()
                        val value = line.substring(colon + 1)
                        props += key to value
                    }
                }
            }
        }
        return events
    }

    fun serialize(event: CalendarEventEntity): String {
        val sb = StringBuilder()
        sb.append("BEGIN:VCALENDAR\r\n")
        sb.append("VERSION:2.0\r\n")
        sb.append("PRODID:-//Aphrodite//Android CalDAV//EN\r\n")
        sb.append("BEGIN:VEVENT\r\n")
        sb.append("UID:").append(event.uid).append("\r\n")
        val stamp = UTC_FORMAT.format(LocalDateTime.ofInstant(Instant.ofEpochMilli(event.updatedAt), ZoneOffset.UTC))
        sb.append("DTSTAMP:").append(stamp).append("\r\n")
        if (event.isAllDay) {
            val zone = event.timezone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneId.systemDefault()
            val startDate = Instant.ofEpochMilli(event.startAt).atZone(zone).toLocalDate()
            val endDate = Instant.ofEpochMilli(event.endAt).atZone(zone).toLocalDate()
                .let { if (it.isAfter(startDate)) it else startDate.plusDays(1) }
            sb.append("DTSTART;VALUE=DATE:").append(DateTimeFormatter.BASIC_ISO_DATE.format(startDate)).append("\r\n")
            sb.append("DTEND;VALUE=DATE:").append(DateTimeFormatter.BASIC_ISO_DATE.format(endDate)).append("\r\n")
        } else {
            val startUtc = UTC_FORMAT.format(LocalDateTime.ofInstant(Instant.ofEpochMilli(event.startAt), ZoneOffset.UTC))
            val endUtc = UTC_FORMAT.format(LocalDateTime.ofInstant(Instant.ofEpochMilli(event.endAt), ZoneOffset.UTC))
            sb.append("DTSTART:").append(startUtc).append("\r\n")
            sb.append("DTEND:").append(endUtc).append("\r\n")
        }
        sb.append("SUMMARY:").append(escape(event.summary)).append("\r\n")
        event.description?.takeIf { it.isNotBlank() }?.let {
            sb.append("DESCRIPTION:").append(escape(it)).append("\r\n")
        }
        event.location?.takeIf { it.isNotBlank() }?.let {
            sb.append("LOCATION:").append(escape(it)).append("\r\n")
        }
        event.recurrenceRule?.takeIf { it.isNotBlank() }?.let { rule ->
            sb.append("RRULE:").append(rule.removePrefix("RRULE:")).append("\r\n")
        }
        event.recurrenceExceptions?.takeIf { it.isNotBlank() }?.let { ex ->
            sb.append("EXDATE;VALUE=DATE:").append(ex).append("\r\n")
        }
        event.status?.takeIf { it.isNotBlank() }?.let {
            sb.append("STATUS:").append(it).append("\r\n")
        }
        sb.append("END:VEVENT\r\n")
        sb.append("END:VCALENDAR\r\n")
        return sb.toString()
    }

    private fun buildEvent(props: List<Pair<String, String>>, defaultZone: ZoneId): ParsedVEvent? {
        var uid: String? = null
        var summary: String? = null
        var description: String? = null
        var location: String? = null
        var startPair: Pair<String, String>? = null
        var endPair: Pair<String, String>? = null
        var rrule: String? = null
        var status: String? = null
        val exDates = mutableListOf<String>()

        for ((rawKey, value) in props) {
            val name = rawKey.substringBefore(';').uppercase()
            when (name) {
                "UID" -> uid = value.trim()
                "SUMMARY" -> summary = unescape(value.trim())
                "DESCRIPTION" -> description = unescape(value.trim())
                "LOCATION" -> location = unescape(value.trim())
                "DTSTART" -> startPair = rawKey to value.trim()
                "DTEND" -> endPair = rawKey to value.trim()
                "RRULE" -> rrule = value.trim()
                "STATUS" -> status = value.trim()
                "EXDATE" -> value.split(',').map { it.trim() }.filter { it.isNotEmpty() }.forEach { exDates += it }
            }
        }

        val startParsed = startPair?.let { parseDateTime(it.first, it.second, defaultZone) } ?: return null
        val endParsed = endPair?.let { parseDateTime(it.first, it.second, defaultZone) }
            ?: startParsed.copy(
                millis = startParsed.millis + if (startParsed.allDay) 24 * 60 * 60_000L else 60 * 60_000L,
            )

        return ParsedVEvent(
            uid = uid?.ifBlank { null } ?: UUID.randomUUID().toString(),
            summary = summary?.ifBlank { null } ?: "(Untitled)",
            description = description?.ifBlank { null },
            location = location?.ifBlank { null },
            startAt = startParsed.millis,
            endAt = endParsed.millis.coerceAtLeast(startParsed.millis),
            isAllDay = startParsed.allDay,
            isUtc = startParsed.utc,
            timezone = startParsed.tzId,
            recurrenceRule = rrule?.ifBlank { null },
            recurrenceExceptions = exDates.takeIf { it.isNotEmpty() }?.joinToString(","),
            status = status?.ifBlank { null },
        )
    }

    private data class ParsedDateTime(
        val millis: Long,
        val allDay: Boolean,
        val utc: Boolean,
        val tzId: String?,
    )

    private fun parseDateTime(rawKey: String, value: String, defaultZone: ZoneId): ParsedDateTime? {
        val params = rawKey.substringAfter(';', "")
            .split(';')
            .mapNotNull { part ->
                val eq = part.indexOf('=')
                if (eq <= 0) null
                else part.substring(0, eq).uppercase() to part.substring(eq + 1).trim('"')
            }.toMap()

        val zone = params["TZID"]?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: defaultZone
        val isDateOnly = params["VALUE"].equals("DATE", ignoreCase = true) ||
            (value.length == 8 && value.all(Char::isDigit))

        return runCatching {
            when {
                isDateOnly -> {
                    val date = LocalDate.parse(value.take(8), DateTimeFormatter.BASIC_ISO_DATE)
                    ParsedDateTime(
                        millis = date.atStartOfDay(zone).toInstant().toEpochMilli(),
                        allDay = true,
                        utc = false,
                        tzId = zone.id,
                    )
                }
                value.endsWith("Z") -> {
                    val dt = LocalDateTime.parse(value, UTC_FORMAT)
                    ParsedDateTime(
                        millis = dt.toInstant(ZoneOffset.UTC).toEpochMilli(),
                        allDay = false,
                        utc = true,
                        tzId = "UTC",
                    )
                }
                else -> {
                    val dt = LocalDateTime.parse(value.take(15), LOCAL_FORMAT)
                    ParsedDateTime(
                        millis = dt.atZone(zone).toInstant().toEpochMilli(),
                        allDay = false,
                        utc = false,
                        tzId = zone.id,
                    )
                }
            }
        }.getOrNull()
    }

    internal fun unfoldLines(raw: String): List<String> {
        val lines = raw.replace("\r\n", "\n").replace('\r', '\n').split('\n')
        val out = mutableListOf<String>()
        for (line in lines) {
            if ((line.startsWith(" ") || line.startsWith("\t")) && out.isNotEmpty()) {
                out[out.lastIndex] = out.last() + line.substring(1)
            } else if (line.isNotEmpty()) {
                out += line
            }
        }
        return out
    }

    private fun escape(text: String): String = text
        .replace("\\", "\\\\")
        .replace("\r\n", "\\n")
        .replace("\n", "\\n")
        .replace(",", "\\,")
        .replace(";", "\\;")

    private fun unescape(text: String): String = text
        .replace("\\n", "\n")
        .replace("\\N", "\n")
        .replace("\\,", ",")
        .replace("\\;", ";")
        .replace("\\\\", "\\")
}
