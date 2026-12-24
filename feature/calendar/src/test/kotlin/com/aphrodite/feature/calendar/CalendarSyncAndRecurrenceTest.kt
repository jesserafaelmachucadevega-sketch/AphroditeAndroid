package com.aphrodite.feature.calendar

import com.aphrodite.core.database.entity.CalendarEventEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

class CalendarSyncAndRecurrenceTest {

    private val utc = ZoneOffset.UTC

    private fun sampleEvent(
        date: LocalDate,
        rrule: String? = null,
        exceptions: String? = null,
    ): CalendarEventEntity {
        val start = date.atTime(9, 0).toInstant(utc).toEpochMilli()
        val end = date.atTime(10, 0).toInstant(utc).toEpochMilli()
        return CalendarEventEntity(
            id = "e1",
            calendarId = "c1",
            uid = "uid-1",
            summary = "Standup",
            startAt = start,
            endAt = end,
            recurrenceRule = rrule,
            recurrenceExceptions = exceptions,
            createdAt = start,
            updatedAt = start,
        )
    }

    @Test
    fun expandsWeeklyByDayWithExceptions() {
        val event = sampleEvent(
            date = LocalDate.of(2026, 1, 5), // Monday
            rrule = "FREQ=WEEKLY;BYDAY=MO,WE,FR;COUNT=5",
            exceptions = "2026-01-07", // Skip Wednesday
        )
        val rangeStart = LocalDate.of(2026, 1, 1).atStartOfDay().toInstant(utc).toEpochMilli()
        val rangeEnd = LocalDate.of(2026, 2, 1).atStartOfDay().toInstant(utc).toEpochMilli()

        val occurrences = RruleExpander.expand(event, rangeStart, rangeEnd, utc)
        val dates = occurrences.map { LocalDateTime.ofInstant(Instant.ofEpochMilli(it.startAt), utc).toLocalDate() }

        assertEquals(
            listOf(
                LocalDate.of(2026, 1, 5),
                LocalDate.of(2026, 1, 9),
                LocalDate.of(2026, 1, 12),
                LocalDate.of(2026, 1, 14),
            ),
            dates,
        )
    }

    @Test
    fun expandsMonthlyEventsAcrossMonths() {
        val event = sampleEvent(
            date = LocalDate.of(2026, 1, 15),
            rrule = "FREQ=MONTHLY",
        )
        val marchStart = LocalDate.of(2026, 3, 1).atStartOfDay().toInstant(utc).toEpochMilli()
        val aprilStart = LocalDate.of(2026, 4, 1).atStartOfDay().toInstant(utc).toEpochMilli()

        val occurrences = RruleExpander.expand(event, marchStart, aprilStart, utc)
        assertEquals(1, occurrences.size)
        val hitDate = LocalDateTime.ofInstant(Instant.ofEpochMilli(occurrences.first().startAt), utc).toLocalDate()
        assertEquals(LocalDate.of(2026, 3, 15), hitDate)
        assertTrue(occurrences.first().isRecurringInstance)
    }

    @Test
    fun roundTripsICalendarEvent() {
        val event = sampleEvent(
            date = LocalDate.of(2026, 4, 10),
            rrule = "FREQ=WEEKLY",
        ).copy(description = "Line 1\nLine 2, with comma", location = "Room 4A")

        val ics = ICalendarCodec.serialize(event)
        val parsed = ICalendarCodec.parseEvents(ics, utc)
        assertEquals(1, parsed.size)
        val p = parsed.first()
        assertEquals("uid-1", p.uid)
        assertEquals("Standup", p.summary)
        assertEquals("Line 1\nLine 2, with comma", p.description)
        assertEquals("Room 4A", p.location)
        assertEquals("FREQ=WEEKLY", p.recurrenceRule)
        assertEquals(event.startAt, p.startAt)
        assertEquals(event.endAt, p.endAt)
    }

    @Test
    fun parsesCalDavMultistatusResponses() {
        val propfindXml = """
            <d:multistatus xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav" xmlns:a="http://apple.com/ns/ical/">
              <d:response>
                <d:href>/dav/calendars/alice/work/</d:href>
                <d:propstat><d:prop>
                  <d:resourcetype><d:collection/><c:calendar/></d:resourcetype>
                  <d:displayname>Work</d:displayname>
                  <a:calendar-color>#3366FF</a:calendar-color>
                </d:prop></d:propstat>
              </d:response>
            </d:multistatus>
        """.trimIndent()

        val calendars = CalDavClient.parseCalendarsXml(propfindXml, "https://cloud.example.com/dav/calendars/alice/")
        assertEquals(1, calendars.size)
        assertEquals("Work", calendars[0].displayName)
        assertEquals("https://cloud.example.com/dav/calendars/alice/work/", calendars[0].href)
        assertEquals("#3366FF", calendars[0].color)
    }
}
