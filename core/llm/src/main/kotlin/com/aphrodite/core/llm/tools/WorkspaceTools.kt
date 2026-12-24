package com.aphrodite.core.llm.tools

import com.aphrodite.core.database.dao.CalendarDao
import com.aphrodite.core.database.dao.ContactDao
import com.aphrodite.core.database.dao.NoteDao
import com.aphrodite.core.database.dao.TaskDao
import com.aphrodite.core.database.entity.CalendarEntity
import com.aphrodite.core.database.entity.CalendarEventEntity
import com.aphrodite.core.database.entity.ContactEntity
import com.aphrodite.core.database.entity.NoteEntity
import com.aphrodite.core.database.entity.NoteKind
import com.aphrodite.core.database.entity.TaskEntity
import com.aphrodite.core.database.entity.TaskTrigger
import com.aphrodite.core.llm.agent.Tool
import com.aphrodite.core.llm.agent.ToolOutcome
import com.aphrodite.core.llm.agent.bounded
import com.aphrodite.core.llm.agent.optionalInt
import com.aphrodite.core.llm.agent.optionalString
import com.aphrodite.core.llm.agent.requireString
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import javax.inject.Inject

/** Reads and filters the user's active notes. */
class ListNotesTool @Inject constructor(
    private val noteDao: NoteDao,
) : Tool {
    override val name = "list_notes"
    override val description = "List or search the user's notes."
    override val whenToUse = "When the user asks about their notes, checklists, or reminders."
    override val parameters: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("query") {
                put("type", "string")
                put("description", "Optional substring filter over note titles and bodies.")
            }
            putJsonObject("limit") {
                put("type", "integer")
                put("description", "Maximum notes to return (default 15).")
            }
        }
    }

    override suspend fun execute(arguments: JsonObject): ToolOutcome {
        val query = arguments.optionalString("query")?.trim().orEmpty()
        val limit = (arguments.optionalInt("limit") ?: 15).coerceIn(1, 50)
        val notes = noteDao.observeActive().first()
            .filter {
                query.isBlank() ||
                    it.title.contains(query, ignoreCase = true) ||
                    it.body.contains(query, ignoreCase = true)
            }
            .take(limit)

        if (notes.isEmpty()) {
            return ToolOutcome.Success(
                if (query.isBlank()) "There are no active notes." else "No notes matched \"$query\".",
            )
        }

        return ToolOutcome.Success(
            buildString {
                notes.forEachIndexed { idx, note ->
                    appendLine("${idx + 1}. ${note.title.ifBlank { "(untitled)" }}${if (note.pinned) " [pinned]" else ""}")
                    if (note.body.isNotBlank()) appendLine("   ${note.body.take(240).replace('\n', ' ')}")
                }
            }.trim().bounded(),
        )
    }
}

/** Creates a new note in the local workspace. */
class CreateNoteTool @Inject constructor(
    private val noteDao: NoteDao,
) : Tool {
    override val name = "create_note"
    override val description = "Create a new note in the user's Notes workspace."
    override val whenToUse = "When the user asks you to jot down, save, or create a note."
    override val parameters: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("title") { put("type", "string"); put("description", "Short note title.") }
            putJsonObject("body") { put("type", "string"); put("description", "Note text content.") }
        }
        put("required", buildJsonArray { add(JsonPrimitive("body")) })
    }

    override suspend fun execute(arguments: JsonObject): ToolOutcome {
        val body = arguments.requireString("body")?.trim()
            ?: return ToolOutcome.Failure("Missing note body.", "Pass a non-empty \"body\" string.")
        val title = arguments.optionalString("title")?.trim().orEmpty()
        val now = System.currentTimeMillis()
        val id = UUID.randomUUID().toString()
        noteDao.upsert(
            NoteEntity(
                id = id,
                title = title,
                body = body,
                kind = NoteKind.Text,
                createdAt = now,
                updatedAt = now,
            ),
        )
        return ToolOutcome.Success("Created note \"${title.ifBlank { body.take(40) }}\" (id: $id).")
    }
}

/** Lists upcoming or date-bounded calendar events. */
class ListCalendarEventsTool @Inject constructor(
    private val calendarDao: CalendarDao,
) : Tool {
    override val name = "list_calendar_events"
    override val description = "List the user's calendar events in a date range."
    override val whenToUse = "When asked about schedule, meetings, appointments, or availability."
    override val parameters: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("start_date") {
                put("type", "string")
                put("description", "Start date in YYYY-MM-DD format (defaults to today).")
            }
            putJsonObject("days") {
                put("type", "integer")
                put("description", "Number of days to inspect (1 to 90, defaults to 14).")
            }
        }
    }

    override suspend fun execute(arguments: JsonObject): ToolOutcome {
        val zone = ZoneId.systemDefault()
        val startDate = arguments.optionalString("start_date")
            ?.let { runCatching { LocalDate.parse(it.trim()) }.getOrNull() }
            ?: LocalDate.now(zone)
        val days = (arguments.optionalInt("days") ?: 14).coerceIn(1, 90)
        val rangeStart = startDate.atStartOfDay(zone).toInstant().toEpochMilli()
        val rangeEnd = startDate.plusDays(days.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()

        val events = calendarDao.observeEventsInRange(rangeStart, rangeEnd).first()
        if (events.isEmpty()) {
            return ToolOutcome.Success("No calendar events found between $startDate and ${startDate.plusDays(days.toLong())}.")
        }

        val fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        return ToolOutcome.Success(
            buildString {
                events.forEach { ev ->
                    val s = LocalDateTime.ofInstant(Instant.ofEpochMilli(ev.startAt), zone)
                    val e = LocalDateTime.ofInstant(Instant.ofEpochMilli(ev.endAt), zone)
                    append("- ${ev.summary} | ")
                    if (ev.isAllDay) append("${s.toLocalDate()} (all day)")
                    else append("${s.format(fmt)} to ${e.format(fmt)}")
                    ev.recurrenceRule?.let { append(" [RRULE: $it]") }
                    ev.location?.let { append(" @ $it") }
                    appendLine()
                }
            }.trim().bounded(),
        )
    }
}

/** Creates a local calendar event. */
class CreateCalendarEventTool @Inject constructor(
    private val calendarDao: CalendarDao,
) : Tool {
    override val name = "create_calendar_event"
    override val description = "Schedule a new event on the user's calendar."
    override val whenToUse = "When the user explicitly asks to add or schedule a calendar event."
    override val parameters: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("title") { put("type", "string"); put("description", "Event title.") }
            putJsonObject("date") { put("type", "string"); put("description", "Date in YYYY-MM-DD format.") }
            putJsonObject("start_time") { put("type", "string"); put("description", "Optional HH:MM 24h time; omit for all-day.") }
            putJsonObject("duration_minutes") { put("type", "integer"); put("description", "Duration in minutes (default 60).") }
            putJsonObject("location") { put("type", "string"); put("description", "Optional location.") }
            putJsonObject("description") { put("type", "string"); put("description", "Optional notes.") }
            putJsonObject("recurrence_rule") { put("type", "string"); put("description", "Optional RFC 5545 RRULE like FREQ=WEEKLY.") }
        }
        put("required", buildJsonArray { add(JsonPrimitive("title")); add(JsonPrimitive("date")) })
    }

    override suspend fun execute(arguments: JsonObject): ToolOutcome {
        val title = arguments.requireString("title")?.trim()
            ?: return ToolOutcome.Failure("Missing title.", "Provide \"title\".")
        val dateStr = arguments.requireString("date")?.trim()
            ?: return ToolOutcome.Failure("Missing date.", "Provide \"date\" as YYYY-MM-DD.")
        val date = runCatching { LocalDate.parse(dateStr) }.getOrElse {
            return ToolOutcome.Failure("Invalid date \"$dateStr\".", "Use YYYY-MM-DD format.")
        }

        val zone = ZoneId.systemDefault()
        val timeStr = arguments.optionalString("start_time")?.trim()
        val allDay = timeStr.isNullOrBlank()
        val start = if (allDay) {
            date.atStartOfDay(zone)
        } else {
            val parts = timeStr!!.split(':')
            val h = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 9
            val m = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 0
            date.atTime(h, m).atZone(zone)
        }
        val duration = if (allDay) 24 * 60L else (arguments.optionalInt("duration_minutes") ?: 60).coerceAtLeast(15).toLong()
        val end = start.plusMinutes(duration)

        val cal = calendarDao.calendarByLocalKey("local:personal") ?: run {
            val created = CalendarEntity(
                id = UUID.randomUUID().toString(),
                name = "Personal",
                color = "#E06C75",
                localKey = "local:personal",
                visible = true,
            )
            calendarDao.upsertCalendar(created)
            created
        }

        val now = System.currentTimeMillis()
        calendarDao.upsertEvent(
            CalendarEventEntity(
                id = UUID.randomUUID().toString(),
                calendarId = cal.id,
                uid = UUID.randomUUID().toString(),
                summary = title,
                description = arguments.optionalString("description")?.takeIf { it.isNotBlank() },
                location = arguments.optionalString("location")?.takeIf { it.isNotBlank() },
                startAt = start.toInstant().toEpochMilli(),
                endAt = end.toInstant().toEpochMilli(),
                isAllDay = allDay,
                timezone = zone.id,
                recurrenceRule = arguments.optionalString("recurrence_rule")?.takeIf { it.isNotBlank() },
                createdAt = now,
                updatedAt = now,
            ),
        )
        return ToolOutcome.Success("Scheduled \"$title\" on $dateStr${if (allDay) " (all day)" else " at $timeStr"}.")
    }
}

/** Searches local & synced contacts. */
class SearchContactsTool @Inject constructor(
    private val contactDao: ContactDao,
) : Tool {
    override val name = "search_contacts"
    override val description = "Search the user's address book by name, email, or organization."
    override val whenToUse = "When the user asks for someone's email address, phone number, or company."
    override val parameters: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("query") { put("type", "string"); put("description", "Name, email, or company to look up.") }
        }
        put("required", buildJsonArray { add(JsonPrimitive("query")) })
    }

    override suspend fun execute(arguments: JsonObject): ToolOutcome {
        val query = arguments.requireString("query")?.trim()
            ?: return ToolOutcome.Failure("Missing query.", "Provide a name or email in \"query\".")
        val matches = contactDao.observeAll().first().filter {
            it.displayName.contains(query, ignoreCase = true) ||
                it.email?.contains(query, ignoreCase = true) == true ||
                it.organization?.contains(query, ignoreCase = true) == true ||
                it.phone?.contains(query, ignoreCase = true) == true
        }.take(20)

        if (matches.isEmpty()) return ToolOutcome.Success("No contacts matched \"$query\".")

        return ToolOutcome.Success(
            matches.joinToString("\n") { c ->
                listOfNotNull(
                    c.displayName,
                    c.email?.let { "email: $it" },
                    c.phone?.let { "phone: $it" },
                    c.organization?.let { "org: $it" },
                ).joinToString(" · ")
            }.bounded(),
        )
    }
}

/** Adds a contact to the address book. */
class CreateContactTool @Inject constructor(
    private val contactDao: ContactDao,
) : Tool {
    override val name = "create_contact"
    override val description = "Save a new contact in the user's Contacts."
    override val whenToUse = "When the user asks to save a person's contact details."
    override val parameters: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("name") { put("type", "string"); put("description", "Full name.") }
            putJsonObject("email") { put("type", "string"); put("description", "Email address.") }
            putJsonObject("phone") { put("type", "string"); put("description", "Phone number.") }
            putJsonObject("organization") { put("type", "string"); put("description", "Company or organisation.") }
        }
        put("required", buildJsonArray { add(JsonPrimitive("name")) })
    }

    override suspend fun execute(arguments: JsonObject): ToolOutcome {
        val name = arguments.requireString("name")?.trim()
            ?: return ToolOutcome.Failure("Missing name.", "Provide \"name\".")
        val now = System.currentTimeMillis()
        contactDao.upsert(
            ContactEntity(
                id = UUID.randomUUID().toString(),
                uid = UUID.randomUUID().toString(),
                displayName = name,
                email = arguments.optionalString("email")?.trim()?.ifBlank { null },
                phone = arguments.optionalString("phone")?.trim()?.ifBlank { null },
                organization = arguments.optionalString("organization")?.trim()?.ifBlank { null },
                syncPending = true,
                createdAt = now,
                updatedAt = now,
            ),
        )
        return ToolOutcome.Success("Saved contact \"$name\".")
    }
}

/** Lists configured scheduled agent tasks. */
class ListTasksTool @Inject constructor(
    private val taskDao: TaskDao,
) : Tool {
    override val name = "list_tasks"
    override val description = "List scheduled and manual agent tasks."
    override val whenToUse = "When the user asks what automations or recurring tasks are set up."
    override val parameters: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {}
    }

    override suspend fun execute(arguments: JsonObject): ToolOutcome {
        val tasks = taskDao.observeAll().first()
        if (tasks.isEmpty()) return ToolOutcome.Success("No scheduled tasks configured.")
        return ToolOutcome.Success(
            tasks.joinToString("\n") { t ->
                val state = if (t.enabled) "enabled" else "paused"
                val schedule = when (t.triggerKind) {
                    TaskTrigger.Interval -> "every ${t.triggerValue ?: "60"} min"
                    TaskTrigger.Manual -> "manual"
                    else -> t.triggerKind.name.lowercase()
                }
                "- ${t.name} [$state, $schedule, runs=${t.runCount}]: ${t.payload.take(120)}"
            }.bounded(),
        )
    }
}

/** Creates a manual or periodic agent task. */
class CreateTaskTool @Inject constructor(
    private val taskDao: TaskDao,
) : Tool {
    override val name = "create_task"
    override val description = "Create a manual or recurring scheduled AI task."
    override val whenToUse = "When the user asks to automate a recurring prompt or create a task."
    override val parameters: JsonObject = buildJsonObject {
        put("type", "object")
        putJsonObject("properties") {
            putJsonObject("name") { put("type", "string"); put("description", "Short task name.") }
            putJsonObject("prompt") { put("type", "string"); put("description", "Prompt the agent will run.") }
            putJsonObject("interval_minutes") {
                put("type", "integer")
                put("description", "Optional repeat interval in minutes (>= 15). Omit for a manual task.")
            }
        }
        put("required", buildJsonArray { add(JsonPrimitive("name")); add(JsonPrimitive("prompt")) })
    }

    override suspend fun execute(arguments: JsonObject): ToolOutcome {
        val name = arguments.requireString("name")?.trim()
            ?: return ToolOutcome.Failure("Missing name.", "Provide \"name\".")
        val prompt = arguments.requireString("prompt")?.trim()
            ?: return ToolOutcome.Failure("Missing prompt.", "Provide \"prompt\".")
        val interval = arguments.optionalInt("interval_minutes")
        val now = System.currentTimeMillis()
        val trigger = if (interval != null && interval >= 15) TaskTrigger.Interval else TaskTrigger.Manual
        taskDao.upsert(
            TaskEntity(
                id = UUID.randomUUID().toString(),
                name = name,
                triggerKind = trigger,
                triggerValue = if (trigger == TaskTrigger.Interval) interval.toString() else null,
                payload = prompt,
                enabled = true,
                createdAt = now,
                updatedAt = now,
            ),
        )
        return ToolOutcome.Success(
            "Created task \"$name\" (${if (trigger == TaskTrigger.Interval) "every $interval min" else "manual"}).",
        )
    }
}
