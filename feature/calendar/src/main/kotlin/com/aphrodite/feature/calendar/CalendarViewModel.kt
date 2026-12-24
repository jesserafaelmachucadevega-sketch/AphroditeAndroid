package com.aphrodite.feature.calendar

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.aphrodite.core.database.dao.CalendarDao
import com.aphrodite.core.database.entity.CalendarAccountEntity
import com.aphrodite.core.database.entity.CalendarEntity
import com.aphrodite.core.database.entity.CalendarEventEntity
import com.aphrodite.core.security.SecretStore
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID
import javax.inject.Inject

/** An event being edited. */
data class EventDraft(
    val id: String? = null,
    val title: String = "",
    val day: LocalDate,
    val allDay: Boolean = false,
    val startHour: Int = 9,
    val startMinute: Int = 0,
    val durationMinutes: Int = 60,
    val description: String = "",
    val location: String = "",
    /** RFC 5545 RRULE string (e.g. `FREQ=WEEKLY`) or null for one-off events. */
    val recurrenceRule: String? = null,
) {
    val isNew: Boolean get() = id == null
}

/** A CalDAV account being added or edited. */
data class CalDavAccountDraft(
    val id: String? = null,
    val name: String = "",
    val serverUrl: String = "",
    val username: String = "",
    val password: String = "",
    val hasStoredPassword: Boolean = false,
) {
    val isNew: Boolean get() = id == null
}

data class CalendarUiState(
    val month: YearMonth = YearMonth.now(),
    val selectedDay: LocalDate = LocalDate.now(),
    val events: List<CalendarEventEntity> = emptyList(),
    val occurrences: List<CalendarOccurrence> = emptyList(),
    val calendars: List<CalendarEntity> = emptyList(),
    val accounts: List<CalendarAccountEntity> = emptyList(),
    val draft: EventDraft? = null,
    val accountDraft: CalDavAccountDraft? = null,
    val showSyncPanel: Boolean = false,
    val syncing: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
) {
    /** Expanded occurrences falling on the selected day, sorted by start time. */
    val dayOccurrences: List<CalendarOccurrence>
        get() = occurrences.filter { it.occursOn(selectedDay) }.sortedBy { it.startAt }

    /** Days in the visible month that have at least one event occurrence. */
    val daysWithEvents: Set<Int>
        get() {
            val zone = ZoneId.systemDefault()
            val days = mutableSetOf<Int>()
            for (occ in occurrences) {
                var day = LocalDateTime.ofInstant(Instant.ofEpochMilli(occ.startAt), zone).toLocalDate()
                val endDay = LocalDateTime.ofInstant(Instant.ofEpochMilli((occ.endAt - 1L).coerceAtLeast(occ.startAt)), zone).toLocalDate()
                while (!day.isAfter(endDay)) {
                    if (YearMonth.from(day) == month) days += day.dayOfMonth
                    day = day.plusDays(1)
                }
            }
            return days
        }
}

private fun CalendarOccurrence.occursOn(day: LocalDate): Boolean {
    val zone = ZoneId.systemDefault()
    val dayStart = day.atStartOfDay(zone).toInstant().toEpochMilli()
    val dayEnd = day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    return startAt < dayEnd && endAt > dayStart
}

/**
 * Calendar with RFC 5545 RRULE recurrence expansion and direct CalDAV sync.
 */
@HiltViewModel
class CalendarViewModel @Inject constructor(
    @dagger.hilt.android.qualifiers.ApplicationContext private val context: android.content.Context,
    private val dao: CalendarDao,
    private val calDav: CalDavClient,
    private val secretStore: SecretStore,
) : ViewModel() {

    fun importIcs(uri: android.net.Uri) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                ensureDefaultCalendar()
                val calId = defaultCalendarId ?: error("No local calendar available.")
                val raw = context.contentResolver.openInputStream(uri)?.use {
                    it.readBytes().toString(Charsets.UTF_8)
                } ?: error("Could not read .ics file.")
                val parsed = ICalendarCodec.parseEvents(raw)
                val now = System.currentTimeMillis()
                parsed.forEach { ev ->
                    dao.upsertEvent(
                        CalendarEventEntity(
                            id = UUID.randomUUID().toString(),
                            calendarId = calId,
                            uid = ev.uid,
                            summary = ev.summary,
                            description = ev.description,
                            location = ev.location,
                            startAt = ev.startAt,
                            endAt = ev.endAt,
                            isAllDay = ev.isAllDay,
                            isUtc = ev.isUtc,
                            timezone = ev.timezone,
                            recurrenceRule = ev.recurrenceRule,
                            recurrenceExceptions = ev.recurrenceExceptions,
                            status = ev.status,
                            createdAt = now,
                            updatedAt = now,
                        ),
                    )
                }
                parsed.size
            }.onSuccess { count ->
                _state.update { it.copy(notice = "Imported $count event(s) from .ics.", error = null) }
            }.onFailure { err ->
                _state.update { it.copy(error = err.message ?: "ICS import failed.") }
            }
        }
    }

    fun exportIcs(uri: android.net.Uri) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val allEvents = _state.value.events
                val body = buildString {
                    append("BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//Aphrodite//Android//EN\r\n")
                    allEvents.forEach { ev ->
                        val single = ICalendarCodec.serialize(ev)
                        val start = single.indexOf("BEGIN:VEVENT")
                        val end = single.indexOf("END:VEVENT")
                        if (start >= 0 && end > start) {
                            append(single.substring(start, end + "END:VEVENT".length)).append("\r\n")
                        }
                    }
                    append("END:VCALENDAR\r\n")
                }
                context.contentResolver.openOutputStream(uri)?.use {
                    it.write(body.toByteArray(Charsets.UTF_8))
                } ?: error("Could not write .ics file.")
                allEvents.size
            }.onSuccess { count ->
                _state.update { it.copy(notice = "Exported $count event(s) to .ics.", error = null) }
            }.onFailure { err ->
                _state.update { it.copy(error = err.message ?: "ICS export failed.") }
            }
        }
    }

    private val _state = MutableStateFlow(CalendarUiState())
    val state: StateFlow<CalendarUiState> = _state.asStateFlow()

    private var defaultCalendarId: String? = null
    private var eventsJob: Job? = null

    init {
        viewModelScope.launch {
            dao.observeCalendars().collect { calendars ->
                _state.update { it.copy(calendars = calendars) }
            }
        }
        viewModelScope.launch {
            dao.observeAccounts().collect { accounts ->
                _state.update { it.copy(accounts = accounts) }
            }
        }
        viewModelScope.launch {
            ensureDefaultCalendar()
            observeMonthEvents()
        }
    }

    /** Creates a local calendar if the user has none, so events have somewhere to live. */
    private suspend fun ensureDefaultCalendar() {
        val existing = dao.calendarByLocalKey(DEFAULT_KEY)
        val id = existing?.id ?: run {
            val id = UUID.randomUUID().toString()
            dao.upsertCalendar(
                CalendarEntity(
                    id = id,
                    accountId = null,
                    name = "Personal",
                    color = "#E06C75",
                    localKey = DEFAULT_KEY,
                    visible = true,
                ),
            )
            id
        }
        defaultCalendarId = id
    }

    private fun observeMonthEvents() {
        eventsJob?.cancel()
        val month = _state.value.month
        val zone = ZoneId.systemDefault()
        val rangeStart = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val rangeEnd = month.atEndOfMonth().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        eventsJob = viewModelScope.launch {
            dao.observeEventsInRange(rangeStart, rangeEnd).collect { events ->
                val expanded = events.flatMap { event ->
                    RruleExpander.expand(event, rangeStart, rangeEnd, zone)
                }.sortedBy { it.startAt }
                _state.update { it.copy(events = events, occurrences = expanded) }
            }
        }
    }

    fun previousMonth() = changeMonth(-1)

    fun nextMonth() = changeMonth(1)

    private fun changeMonth(delta: Long) {
        val month = _state.value.month.plusMonths(delta)
        _state.update { it.copy(month = month) }
        observeMonthEvents()
    }

    fun selectDay(day: LocalDate) {
        val targetMonth = YearMonth.from(day)
        val monthChanged = targetMonth != _state.value.month
        _state.update { it.copy(selectedDay = day, month = targetMonth) }
        if (monthChanged) observeMonthEvents()
    }

    fun startAdd() = _state.update {
        it.copy(draft = EventDraft(day = it.selectedDay), showSyncPanel = false, error = null)
    }

    fun startEdit(eventId: String) {
        viewModelScope.launch {
            val event = dao.event(eventId) ?: return@launch
            val zone = ZoneId.systemDefault()
            val start = LocalDateTime.ofInstant(Instant.ofEpochMilli(event.startAt), zone)
            _state.update {
                it.copy(
                    draft = EventDraft(
                        id = event.id,
                        title = event.summary,
                        day = start.toLocalDate(),
                        allDay = event.isAllDay,
                        startHour = start.hour,
                        startMinute = start.minute,
                        durationMinutes = ((event.endAt - event.startAt) / 60_000L).toInt()
                            .coerceAtLeast(15),
                        description = event.description.orEmpty(),
                        location = event.location.orEmpty(),
                        recurrenceRule = event.recurrenceRule,
                    ),
                    showSyncPanel = false,
                    error = null,
                )
            }
        }
    }

    fun onDraftChange(draft: EventDraft) = _state.update { it.copy(draft = draft) }

    fun cancelEdit() = _state.update { it.copy(draft = null) }

    fun save() {
        val draft = _state.value.draft ?: return
        if (draft.title.isBlank()) {
            _state.update { it.copy(error = "Give the event a title.") }
            return
        }
        val calendarId = defaultCalendarId ?: run {
            _state.update { it.copy(error = "No calendar available.") }
            return
        }
        viewModelScope.launch {
            val zone = ZoneId.systemDefault()
            val start = if (draft.allDay) {
                draft.day.atStartOfDay(zone)
            } else {
                LocalDateTime.of(draft.day, LocalTime.of(draft.startHour, draft.startMinute))
                    .atZone(zone)
            }
            val duration = if (draft.allDay) 24 * 60L else draft.durationMinutes.toLong()
            val end = start.plusMinutes(duration)

            val existing = draft.id?.let { dao.event(it) }
            val targetCalendarId = existing?.calendarId ?: calendarId
            val calendar = dao.calendar(targetCalendarId)
            val entity = CalendarEventEntity(
                id = existing?.id ?: UUID.randomUUID().toString(),
                calendarId = targetCalendarId,
                uid = existing?.uid ?: UUID.randomUUID().toString(),
                summary = draft.title.trim(),
                description = draft.description.takeIf { it.isNotBlank() },
                location = draft.location.takeIf { it.isNotBlank() },
                startAt = start.toInstant().toEpochMilli(),
                endAt = end.toInstant().toEpochMilli(),
                isAllDay = draft.allDay,
                isUtc = false,
                timezone = zone.id,
                recurrenceRule = draft.recurrenceRule?.takeIf { it.isNotBlank() },
                recurrenceExceptions = existing?.recurrenceExceptions,
                status = existing?.status,
                reminderMinutes = existing?.reminderMinutes,
                remoteHref = existing?.remoteHref,
                remoteEtag = existing?.remoteEtag,
                syncPending = existing?.remoteHref != null || calendar?.accountId != null,
                createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                updatedAt = System.currentTimeMillis(),
            )
            dao.upsertEvent(entity)
            _state.update { it.copy(draft = null) }
        }
    }

    fun delete(eventId: String) {
        viewModelScope.launch {
            val event = dao.event(eventId)
            dao.deleteEvent(eventId)
            // Best-effort remote deletion if this came from a synced CalDAV calendar.
            if (event?.remoteHref != null) {
                val cal = dao.calendar(event.calendarId)
                val acc = cal?.accountId?.let { dao.account(it) }
                val pw = acc?.passwordRef?.let { secretStore.get(it) }
                if (acc != null && pw != null) {
                    calDav.deleteEvent(event.remoteHref!!, acc.username, pw)
                }
            }
        }
    }

    // ── CalDAV account management & sync ─────────────────────────────────────

    fun toggleSyncPanel() = _state.update {
        it.copy(showSyncPanel = !it.showSyncPanel, draft = null, accountDraft = null)
    }

    fun startAddAccount() = _state.update {
        it.copy(accountDraft = CalDavAccountDraft(), error = null, notice = null)
    }

    fun onAccountDraftChange(draft: CalDavAccountDraft) = _state.update { it.copy(accountDraft = draft) }

    fun cancelAccountDraft() = _state.update { it.copy(accountDraft = null) }

    fun saveAccount() {
        val draft = _state.value.accountDraft ?: return
        if (draft.name.isBlank() || draft.serverUrl.isBlank() || draft.username.isBlank()) {
            _state.update { it.copy(error = "Name, server URL and username are required.") }
            return
        }
        if (draft.isNew && draft.password.isBlank()) {
            _state.update { it.copy(error = "Enter a password or app password.") }
            return
        }
        viewModelScope.launch {
            val id = draft.id ?: UUID.randomUUID().toString()
            val ref = "caldav:$id"
            if (draft.password.isNotBlank()) {
                secretStore.put(ref, draft.password)
            }
            val account = CalendarAccountEntity(
                id = id,
                name = draft.name.trim(),
                serverUrl = draft.serverUrl.trim(),
                username = draft.username.trim(),
                passwordRef = ref,
                createdAt = System.currentTimeMillis(),
            )
            dao.upsertAccount(account)
            _state.update { it.copy(accountDraft = null, notice = "CalDAV account saved. Syncing…", error = null) }
            syncAccount(id)
        }
    }

    fun deleteAccount(accountId: String) {
        viewModelScope.launch {
            dao.account(accountId)?.passwordRef?.let { secretStore.remove(it) }
            dao.deleteAccount(accountId)
            _state.update { it.copy(notice = "CalDAV account removed.") }
        }
    }

    fun syncAll() {
        val accounts = _state.value.accounts.filter { it.enabled }
        if (accounts.isEmpty()) {
            _state.update { it.copy(showSyncPanel = true, notice = "Add a CalDAV account to sync.") }
            return
        }
        viewModelScope.launch {
            accounts.forEach { syncAccountInternal(it.id) }
        }
    }

    fun syncAccount(accountId: String) {
        viewModelScope.launch { syncAccountInternal(accountId) }
    }

    private suspend fun syncAccountInternal(accountId: String) {
        val account = dao.account(accountId) ?: return
        val password = account.passwordRef?.let { secretStore.get(it) }
        if (password.isNullOrBlank()) {
            _state.update { it.copy(error = "No stored password for ${account.name}.") }
            return
        }

        _state.update { it.copy(syncing = true, error = null) }
        val discovered = calDav.discoverCalendars(account.serverUrl, account.username, password)
        if (discovered.isFailure) {
            val msg = discovered.exceptionOrNull()?.message ?: "CalDAV discovery failed."
            dao.upsertAccount(account.copy(lastError = msg))
            _state.update { it.copy(syncing = false, error = msg) }
            return
        }

        val remoteCalendars = discovered.getOrDefault(emptyList())
        var pulled = 0
        var pushed = 0
        val errors = mutableListOf<String>()

        for (remote in remoteCalendars) {
            val existingCal = dao.calendarByRemoteHref(account.id, remote.href)
            val calendarId = existingCal?.id ?: UUID.randomUUID().toString()
            dao.upsertCalendar(
                CalendarEntity(
                    id = calendarId,
                    accountId = account.id,
                    name = remote.displayName,
                    color = remote.color ?: existingCal?.color,
                    remoteHref = remote.href,
                    visible = existingCal?.visible ?: true,
                ),
            )

            // Push pending local edits for this calendar first.
            val pending = dao.pendingSync().filter { it.calendarId == calendarId }
            for (local in pending) {
                calDav.putEvent(remote.href, account.username, password, local)
                    .onSuccess { (href, etag) ->
                        dao.markSyncState(local.id, pending = false, href = href, etag = etag)
                        pushed++
                    }
                    .onFailure { errors += it.message ?: "Push failed" }
            }

            // Pull remote events.
            calDav.fetchEvents(remote.href, account.username, password)
                .onSuccess { remoteEvents ->
                    val now = System.currentTimeMillis()
                    for (remoteObj in remoteEvents) {
                        val parsedList = ICalendarCodec.parseEvents(remoteObj.icsData)
                        for (parsed in parsedList) {
                            val existingEvent = dao.eventByUid(parsed.uid)
                            dao.upsertEvent(
                                CalendarEventEntity(
                                    id = existingEvent?.id ?: UUID.randomUUID().toString(),
                                    calendarId = calendarId,
                                    uid = parsed.uid,
                                    summary = parsed.summary,
                                    description = parsed.description,
                                    location = parsed.location,
                                    startAt = parsed.startAt,
                                    endAt = parsed.endAt,
                                    isAllDay = parsed.isAllDay,
                                    isUtc = parsed.isUtc,
                                    timezone = parsed.timezone,
                                    recurrenceRule = parsed.recurrenceRule,
                                    recurrenceExceptions = parsed.recurrenceExceptions,
                                    status = parsed.status,
                                    reminderMinutes = existingEvent?.reminderMinutes,
                                    remoteHref = remoteObj.href,
                                    remoteEtag = remoteObj.etag,
                                    syncPending = false,
                                    createdAt = existingEvent?.createdAt ?: now,
                                    updatedAt = now,
                                ),
                            )
                            pulled++
                        }
                    }
                }
                .onFailure { errors += it.message ?: "Pull failed" }
        }

        val now = System.currentTimeMillis()
        dao.upsertAccount(
            account.copy(
                lastSyncAt = now,
                lastError = errors.firstOrNull(),
            ),
        )
        _state.update {
            it.copy(
                syncing = false,
                notice = "Synced ${account.name}: pulled $pulled, pushed $pushed.",
                error = errors.takeIf { e -> e.isNotEmpty() }?.joinToString("; "),
            )
        }
    }

    fun dismissError() = _state.update { it.copy(error = null, notice = null) }

    private companion object {
        const val DEFAULT_KEY = "local:personal"
    }
}
