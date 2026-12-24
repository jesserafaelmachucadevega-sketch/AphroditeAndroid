package com.aphrodite.feature.calendar

import com.aphrodite.core.database.entity.CalendarEventEntity
import com.aphrodite.core.network.HttpClientFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import javax.inject.Inject
import javax.inject.Singleton

/** A remote calendar discovered on a CalDAV server. */
data class RemoteCalendar(
    val href: String,
    val displayName: String,
    val color: String?,
)

/** One remote VEVENT object returned from a CalDAV `calendar-query` REPORT. */
data class RemoteCalendarEvent(
    val href: String,
    val etag: String?,
    val icsData: String,
)

/**
 * Direct CalDAV client speaking WebDAV `PROPFIND`, `REPORT calendar-query`, `PUT`, and `DELETE`.
 *
 * Works with standard CalDAV servers (Nextcloud, Radicale, Baikal, Fastmail, iCloud app passwords)
 * directly from the device without an intermediate sync server.
 */
@Singleton
class CalDavClient @Inject constructor(
    private val httpFactory: HttpClientFactory,
) {
    /** Discovers calendars under [serverUrl] (either a calendar-home or a specific calendar URL). */
    suspend fun discoverCalendars(
        serverUrl: String,
        username: String,
        password: String,
    ): Result<List<RemoteCalendar>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = serverUrl.trim()
            require(base.startsWith("http://") || base.startsWith("https://")) {
                "Server URL must start with http:// or https://"
            }
            val xml = propfind(base, username, password, depth = "1", body = PROPFIND_CALENDARS)
            val found = parseCalendarsXml(xml, base)
            if (found.isNotEmpty()) {
                found
            } else {
                // If the user pointed directly at a calendar collection, Depth: 0 verifies it.
                val selfXml = propfind(base, username, password, depth = "0", body = PROPFIND_CALENDARS)
                parseCalendarsXml(selfXml, base).ifEmpty {
                    listOf(RemoteCalendar(href = base, displayName = "CalDAV Calendar", color = null))
                }
            }
        }
    }

    /** Pulls every VEVENT from [calendarUrl]. */
    suspend fun fetchEvents(
        calendarUrl: String,
        username: String,
        password: String,
    ): Result<List<RemoteCalendarEvent>> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(calendarUrl)
                .header("Authorization", Credentials.basic(username, password))
                .header("Depth", "1")
                .header("Content-Type", "application/xml; charset=utf-8")
                .method("REPORT", REPORT_EVENTS.toRequestBody(XML_MEDIA))
                .build()

            httpFactory.standard.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful && response.code != 207) {
                    error("CalDAV REPORT failed (HTTP ${response.code}): ${body.take(160)}")
                }
                parseEventsReportXml(body, calendarUrl)
            }
        }
    }

    /** Uploads a local event to [calendarUrl] (or its existing [CalendarEventEntity.remoteHref]). */
    suspend fun putEvent(
        calendarUrl: String,
        username: String,
        password: String,
        event: CalendarEventEntity,
    ): Result<Pair<String, String?>> = withContext(Dispatchers.IO) {
        runCatching {
            val targetUrl = event.remoteHref?.takeIf { it.isNotBlank() }
                ?: "${calendarUrl.trimEnd('/')}/${event.uid}.ics"
            val ics = ICalendarCodec.serialize(event)
            val request = Request.Builder()
                .url(targetUrl)
                .header("Authorization", Credentials.basic(username, password))
                .header("Content-Type", "text/calendar; charset=utf-8")
                .put(ics.toRequestBody(ICS_MEDIA))
                .build()

            httpFactory.standard.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    error("CalDAV PUT failed (HTTP ${response.code}).")
                }
                val etag = response.header("ETag")?.trim('"')
                targetUrl to etag
            }
        }
    }

    /** Deletes a remote event by its [remoteHref]. */
    suspend fun deleteEvent(
        remoteHref: String,
        username: String,
        password: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(remoteHref)
                .header("Authorization", Credentials.basic(username, password))
                .delete()
                .build()
            httpFactory.standard.newCall(request).execute().use { response ->
                if (!response.isSuccessful && response.code != 404) {
                    error("CalDAV DELETE failed (HTTP ${response.code}).")
                }
            }
        }
    }

    private fun propfind(
        url: String,
        username: String,
        password: String,
        depth: String,
        body: String,
    ): String {
        val request = Request.Builder()
            .url(url)
            .header("Authorization", Credentials.basic(username, password))
            .header("Depth", depth)
            .header("Content-Type", "application/xml; charset=utf-8")
            .method("PROPFIND", body.toRequestBody(XML_MEDIA))
            .build()
        return httpFactory.standard.newCall(request).execute().use { response ->
            val text = response.body?.string().orEmpty()
            if (!response.isSuccessful && response.code != 207) {
                error("CalDAV PROPFIND failed (HTTP ${response.code}): ${text.take(160)}")
            }
            text
        }
    }

    companion object {
        private val XML_MEDIA = "application/xml; charset=utf-8".toMediaType()
        private val ICS_MEDIA = "text/calendar; charset=utf-8".toMediaType()

        private const val PROPFIND_CALENDARS = """<?xml version="1.0" encoding="utf-8"?>
<d:propfind xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav" xmlns:a="http://apple.com/ns/ical/">
  <d:prop>
    <d:resourcetype/>
    <d:displayname/>
    <a:calendar-color/>
  </d:prop>
</d:propfind>"""

        private const val REPORT_EVENTS = """<?xml version="1.0" encoding="utf-8"?>
<c:calendar-query xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">
  <d:prop>
    <d:getetag/>
    <c:calendar-data/>
  </d:prop>
  <c:filter>
    <c:comp-filter name="VCALENDAR">
      <c:comp-filter name="VEVENT"/>
    </c:comp-filter>
  </c:filter>
</c:calendar-query>"""

        private val RESPONSE_REGEX = Regex("(?is)<(?:[a-z0-9_-]+:)?response\\b[^>]*>(.*?)</(?:[a-z0-9_-]+:)?response>")

        internal fun parseCalendarsXml(xml: String, baseUrl: String): List<RemoteCalendar> {
            return RESPONSE_REGEX.findAll(xml).mapNotNull { match ->
                val block = match.groupValues[1]
                val isCalendar = Regex("(?i)<(?:[a-z0-9_-]+:)?calendar\\b").containsMatchIn(block)
                if (!isCalendar) return@mapNotNull null
                val href = extractTag(block, "href") ?: return@mapNotNull null
                val name = extractTag(block, "displayname")?.ifBlank { null }
                    ?: href.trimEnd('/').substringAfterLast('/').ifBlank { "Calendar" }
                val color = extractTag(block, "calendar-color")?.takeIf { it.startsWith("#") }
                RemoteCalendar(
                    href = resolveHref(baseUrl, href),
                    displayName = decodeXml(name),
                    color = color,
                )
            }.toList()
        }

        internal fun parseEventsReportXml(xml: String, baseUrl: String): List<RemoteCalendarEvent> {
            return RESPONSE_REGEX.findAll(xml).mapNotNull { match ->
                val block = match.groupValues[1]
                val href = extractTag(block, "href") ?: return@mapNotNull null
                val data = extractTag(block, "calendar-data") ?: return@mapNotNull null
                val etag = extractTag(block, "getetag")?.let(::decodeXml)?.trim('"')
                RemoteCalendarEvent(
                    href = resolveHref(baseUrl, href),
                    etag = etag,
                    icsData = decodeXml(data),
                )
            }.toList()
        }

        private fun extractTag(block: String, localName: String): String? {
            val regex = Regex(
                "(?is)<(?:[a-z0-9_-]+:)?$localName\\b[^>]*>(.*?)</(?:[a-z0-9_-]+:)?$localName>",
            )
            return regex.find(block)?.groupValues?.get(1)?.trim()
        }

        private fun decodeXml(text: String): String = text
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&#13;", "\r")
            .replace("&#10;", "\n")
            .replace("&amp;", "&")

        internal fun resolveHref(baseUrl: String, href: String): String =
            runCatching { URI(baseUrl).resolve(href).toString() }.getOrDefault(href)
    }
}
