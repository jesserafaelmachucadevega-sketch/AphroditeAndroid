package com.aphrodite.feature.admin

import android.content.Context
import android.net.Uri
import com.aphrodite.core.database.dao.CalendarDao
import com.aphrodite.core.database.dao.ContactDao
import com.aphrodite.core.database.dao.DocumentDao
import com.aphrodite.core.database.dao.MemoryDao
import com.aphrodite.core.database.dao.NoteDao
import com.aphrodite.core.database.dao.PresetDao
import com.aphrodite.core.database.dao.SkillDao
import com.aphrodite.core.database.dao.TaskDao
import com.aphrodite.core.database.entity.CalendarEntity
import com.aphrodite.core.database.entity.CalendarEventEntity
import com.aphrodite.core.database.entity.ContactEntity
import com.aphrodite.core.database.entity.DocumentEntity
import com.aphrodite.core.database.entity.MemoryCategory
import com.aphrodite.core.database.entity.MemoryEntity
import com.aphrodite.core.database.entity.NoteEntity
import com.aphrodite.core.database.entity.NoteKind
import com.aphrodite.core.database.entity.PresetEntity
import com.aphrodite.core.database.entity.SkillEntity
import com.aphrodite.core.database.entity.TaskAction
import com.aphrodite.core.database.entity.TaskEntity
import com.aphrodite.core.database.entity.TaskTrigger
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class BackupNote(
    val id: String,
    val title: String = "",
    val body: String = "",
    val kind: String = NoteKind.Text.name,
    val color: String? = null,
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val reminderAt: Long? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

@Serializable
data class BackupTask(
    val id: String,
    val name: String,
    val description: String? = null,
    val triggerKind: String = TaskTrigger.Manual.name,
    val triggerValue: String? = null,
    val actionKind: String = TaskAction.AgentPrompt.name,
    val payload: String,
    val enabled: Boolean = true,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

@Serializable
data class BackupContact(
    val id: String,
    val uid: String,
    val displayName: String,
    val email: String? = null,
    val phone: String? = null,
    val organization: String? = null,
    val title: String? = null,
    val notes: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

@Serializable
data class BackupCalendar(
    val id: String,
    val name: String,
    val color: String? = null,
    val localKey: String? = null,
    val visible: Boolean = true,
)

@Serializable
data class BackupCalendarEvent(
    val id: String,
    val calendarId: String,
    val uid: String,
    val summary: String,
    val description: String? = null,
    val location: String? = null,
    val startAt: Long,
    val endAt: Long,
    val isAllDay: Boolean = false,
    val timezone: String? = null,
    val recurrenceRule: String? = null,
    val recurrenceExceptions: String? = null,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

@Serializable
data class BackupDocument(
    val id: String,
    val title: String,
    val body: String,
    val mime: String = "text/plain",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

@Serializable
data class BackupMemory(
    val id: String,
    val text: String,
    val category: String = MemoryCategory.Fact.name,
    val pinned: Boolean = false,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

@Serializable
data class BackupSkill(
    val id: String,
    val name: String,
    val description: String,
    val instructions: String,
    val enabled: Boolean = true,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

@Serializable
data class BackupPreset(
    val id: String,
    val name: String,
    val description: String? = null,
    val systemPrompt: String? = null,
    val temperature: Double? = null,
    val topP: Double? = null,
    val maxOutputTokens: Int? = null,
    val isActive: Boolean = false,
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
)

/**
 * Portable JSON backup bundle of workspace data.
 *
 * Deliberately excludes Android Keystore secrets (API keys, mail/DAV passwords, TOTP secrets)
 * and user password hashes so backup files can be stored or moved safely without leaking
 * credentials.
 */
@Serializable
data class WorkspaceBackupBundle(
    val formatVersion: Int = 1,
    val exportedAt: Long = System.currentTimeMillis(),
    val notes: List<BackupNote> = emptyList(),
    val tasks: List<BackupTask> = emptyList(),
    val contacts: List<BackupContact> = emptyList(),
    val calendars: List<BackupCalendar> = emptyList(),
    val calendarEvents: List<BackupCalendarEvent> = emptyList(),
    val documents: List<BackupDocument> = emptyList(),
    val memories: List<BackupMemory> = emptyList(),
    val skills: List<BackupSkill> = emptyList(),
    val presets: List<BackupPreset> = emptyList(),
) {
    val totalRecords: Int
        get() = notes.size + tasks.size + contacts.size + calendars.size +
            calendarEvents.size + documents.size + memories.size + skills.size + presets.size
}

/** Exports and restores local workspace data as sanitized JSON via Storage Access Framework. */
@Singleton
class WorkspaceBackupManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val noteDao: NoteDao,
    private val taskDao: TaskDao,
    private val contactDao: ContactDao,
    private val calendarDao: CalendarDao,
    private val documentDao: DocumentDao,
    private val memoryDao: MemoryDao,
    private val skillDao: SkillDao,
    private val presetDao: PresetDao,
) {
    suspend fun exportToUri(uri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val activeNotes = noteDao.observeActive().first()
            val archivedNotes = noteDao.observeArchived().first()
            val calendars = calendarDao.observeCalendars().first()
            val events = calendars.flatMap { cal -> calendarDao.observeEventsForCalendar(cal.id).first() }
            val bundle = WorkspaceBackupBundle(
                notes = (activeNotes + archivedNotes).map {
                    BackupNote(it.id, it.title, it.body, it.kind.name, it.color, it.pinned, it.archived, it.reminderAt, it.createdAt, it.updatedAt)
                },
                tasks = taskDao.observeAll().first().map {
                    BackupTask(it.id, it.name, it.description, it.triggerKind.name, it.triggerValue, it.actionKind.name, it.payload, it.enabled, it.createdAt, it.updatedAt)
                },
                contacts = contactDao.observeAll().first().map {
                    BackupContact(it.id, it.uid, it.displayName, it.email, it.phone, it.organization, it.title, it.notes, it.createdAt, it.updatedAt)
                },
                calendars = calendars.map {
                    BackupCalendar(it.id, it.name, it.color, it.localKey, it.visible)
                },
                calendarEvents = events.map {
                    BackupCalendarEvent(it.id, it.calendarId, it.uid, it.summary, it.description, it.location, it.startAt, it.endAt, it.isAllDay, it.timezone, it.recurrenceRule, it.recurrenceExceptions, it.createdAt, it.updatedAt)
                },
                documents = documentDao.all().map {
                    BackupDocument(it.id, it.title, it.body, it.mime, it.createdAt, it.updatedAt)
                },
                memories = memoryDao.observeAll().first().map {
                    BackupMemory(it.id, it.text, it.category.name, it.pinned, it.createdAt, it.updatedAt)
                },
                skills = skillDao.observeAll().first().map {
                    BackupSkill(it.id, it.name, it.description, it.body, it.enabled, it.createdAt, it.updatedAt)
                },
                presets = presetDao.observeAll().first().map {
                    BackupPreset(it.id, it.name, it.description, it.systemPrompt, it.temperature, it.topP, it.maxOutputTokens, it.enabled, it.createdAt, it.updatedAt)
                },
            )
            val json = encodeBundle(bundle)
            context.contentResolver.openOutputStream(uri)?.use { stream ->
                stream.write(json.toByteArray(Charsets.UTF_8))
            } ?: error("Could not open destination file for writing.")
            bundle.totalRecords
        }
    }

    suspend fun importFromUri(uri: Uri): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = context.contentResolver.openInputStream(uri)?.use { stream ->
                stream.readBytes().toString(Charsets.UTF_8)
            } ?: error("Could not read backup file.")
            val bundle = decodeBundle(raw)
            val now = System.currentTimeMillis()

            bundle.calendars.forEach { c ->
                calendarDao.upsertCalendar(
                    CalendarEntity(id = c.id, accountId = null, name = c.name, color = c.color, localKey = c.localKey, visible = c.visible),
                )
            }
            val validCalendarIds = calendarDao.observeCalendars().first().mapTo(mutableSetOf()) { it.id }

            bundle.calendarEvents.filter { it.calendarId in validCalendarIds }.forEach { e ->
                calendarDao.upsertEvent(
                    CalendarEventEntity(
                        id = e.id, calendarId = e.calendarId, uid = e.uid, summary = e.summary,
                        description = e.description, location = e.location, startAt = e.startAt, endAt = e.endAt,
                        isAllDay = e.isAllDay, timezone = e.timezone, recurrenceRule = e.recurrenceRule,
                        recurrenceExceptions = e.recurrenceExceptions,
                        createdAt = e.createdAt.takeIf { it > 0 } ?: now,
                        updatedAt = e.updatedAt.takeIf { it > 0 } ?: now,
                    ),
                )
            }
            bundle.notes.forEach { n ->
                val kind = runCatching { NoteKind.valueOf(n.kind) }.getOrDefault(NoteKind.Text)
                noteDao.upsert(
                    NoteEntity(
                        id = n.id, title = n.title, body = n.body, kind = kind, color = n.color,
                        pinned = n.pinned, archived = n.archived, reminderAt = n.reminderAt,
                        createdAt = n.createdAt.takeIf { it > 0 } ?: now,
                        updatedAt = n.updatedAt.takeIf { it > 0 } ?: now,
                    ),
                )
            }
            bundle.tasks.forEach { t ->
                val trigger = runCatching { TaskTrigger.valueOf(t.triggerKind) }.getOrDefault(TaskTrigger.Manual)
                val action = runCatching { TaskAction.valueOf(t.actionKind) }.getOrDefault(TaskAction.AgentPrompt)
                taskDao.upsert(
                    TaskEntity(
                        id = t.id, name = t.name, description = t.description, triggerKind = trigger,
                        triggerValue = t.triggerValue, actionKind = action, payload = t.payload, enabled = t.enabled,
                        createdAt = t.createdAt.takeIf { it > 0 } ?: now,
                        updatedAt = t.updatedAt.takeIf { it > 0 } ?: now,
                    ),
                )
            }
            bundle.contacts.forEach { c ->
                contactDao.upsert(
                    ContactEntity(
                        id = c.id, uid = c.uid, displayName = c.displayName, email = c.email,
                        phone = c.phone, organization = c.organization, title = c.title, notes = c.notes,
                        createdAt = c.createdAt.takeIf { it > 0 } ?: now,
                        updatedAt = c.updatedAt.takeIf { it > 0 } ?: now,
                    ),
                )
            }
            bundle.documents.forEach { d ->
                documentDao.upsert(
                    DocumentEntity(
                        id = d.id, title = d.title, body = d.body, mime = d.mime,
                        createdAt = d.createdAt.takeIf { it > 0 } ?: now,
                        updatedAt = d.updatedAt.takeIf { it > 0 } ?: now,
                    ),
                )
            }
            bundle.memories.forEach { m ->
                val cat = runCatching { MemoryCategory.valueOf(m.category) }.getOrDefault(MemoryCategory.Fact)
                memoryDao.upsert(
                    MemoryEntity(
                        id = m.id, text = m.text, category = cat, pinned = m.pinned,
                        createdAt = m.createdAt.takeIf { it > 0 } ?: now,
                        updatedAt = m.updatedAt.takeIf { it > 0 } ?: now,
                    ),
                )
            }
            bundle.skills.forEach { s ->
                skillDao.upsert(
                    SkillEntity(
                        id = s.id, name = s.name, description = s.description, body = s.instructions,
                        enabled = s.enabled,
                        createdAt = s.createdAt.takeIf { it > 0 } ?: now,
                        updatedAt = s.updatedAt.takeIf { it > 0 } ?: now,
                    ),
                )
            }
            bundle.presets.forEach { p ->
                presetDao.upsert(
                    PresetEntity(
                        id = p.id, name = p.name, description = p.description, systemPrompt = p.systemPrompt.orEmpty(),
                        temperature = p.temperature, topP = p.topP, maxOutputTokens = p.maxOutputTokens,
                        enabled = p.isActive,
                        createdAt = p.createdAt.takeIf { it > 0 } ?: now,
                        updatedAt = p.updatedAt.takeIf { it > 0 } ?: now,
                    ),
                )
            }

            bundle.totalRecords
        }
    }

    companion object {
        private val JSON = Json {
            prettyPrint = true
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        internal fun encodeBundle(bundle: WorkspaceBackupBundle): String =
            JSON.encodeToString(WorkspaceBackupBundle.serializer(), bundle)

        internal fun decodeBundle(raw: String): WorkspaceBackupBundle =
            JSON.decodeFromString(WorkspaceBackupBundle.serializer(), raw)
    }
}
