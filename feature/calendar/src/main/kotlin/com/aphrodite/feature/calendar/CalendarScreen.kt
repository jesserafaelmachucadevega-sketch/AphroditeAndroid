package com.aphrodite.feature.calendar

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aphrodite.core.adaptive.AphroditeTwoPane
import com.aphrodite.core.database.entity.CalendarAccountEntity
import com.aphrodite.designsystem.components.AphroditeButton
import com.aphrodite.designsystem.components.AphroditeButtonSize
import com.aphrodite.designsystem.components.AphroditeButtonStyle
import com.aphrodite.designsystem.components.AphroditeCard
import com.aphrodite.designsystem.components.AphroditeDivider
import com.aphrodite.designsystem.components.AphroditeEmptyState
import com.aphrodite.designsystem.components.AphroditeIconButton
import com.aphrodite.designsystem.components.AphroditePasswordField
import com.aphrodite.designsystem.components.AphroditeSectionHeader
import com.aphrodite.designsystem.components.AphroditeSpinner
import com.aphrodite.designsystem.components.AphroditeSwitchRow
import com.aphrodite.designsystem.components.AphroditeTextField
import com.aphrodite.designsystem.icons.AphroditeIcons
import com.aphrodite.designsystem.theme.AphroditeRadius
import com.aphrodite.designsystem.theme.AphroditeSpacing
import com.aphrodite.designsystem.theme.aphroditeColors
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val MONTH_FORMAT = DateTimeFormatter.ofPattern("MMMM yyyy")
private val TIME_FORMAT = DateTimeFormatter.ofPattern("HH:mm")

private val RECURRENCE_OPTIONS: List<Pair<String, String?>> = listOf(
    "Once" to null,
    "Daily" to "FREQ=DAILY",
    "Weekdays" to "FREQ=WEEKLY;BYDAY=MO,TU,WE,TH,FR",
    "Weekly" to "FREQ=WEEKLY",
    "Monthly" to "FREQ=MONTHLY",
    "Yearly" to "FREQ=YEARLY",
)

/**
 * Calendar with RRULE recurrence expansion and direct CalDAV account sync.
 */
@Composable
fun CalendarScreen(
    state: CalendarUiState,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onSelectDay: (LocalDate) -> Unit,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onDelete: (String) -> Unit,
    onDraftChange: (EventDraft) -> Unit,
    onCancelEdit: () -> Unit,
    onSave: () -> Unit,
    onToggleSyncPanel: () -> Unit,
    onSyncAll: () -> Unit,
    onAddAccount: () -> Unit,
    onAccountDraftChange: (CalDavAccountDraft) -> Unit,
    onCancelAccountDraft: () -> Unit,
    onSaveAccount: () -> Unit,
    onSyncAccount: (String) -> Unit,
    onDeleteAccount: (String) -> Unit,
    onImportIcs: () -> Unit = {},
    onExportIcs: () -> Unit = {},
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier,
) {
    AphroditeTwoPane(
        showDetail = true,
        modifier = modifier,
        listWidth = 420.dp,
        list = {
            Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                MonthHeader(
                    month = state.month,
                    syncing = state.syncing,
                    showSyncPanel = state.showSyncPanel,
                    hasAccounts = state.accounts.isNotEmpty(),
                    onPrevious = onPreviousMonth,
                    onNext = onNextMonth,
                    onSync = onSyncAll,
                    onToggleSyncPanel = onToggleSyncPanel,
                    onAdd = onAdd,
                )
                MonthGrid(
                    month = state.month,
                    selected = state.selectedDay,
                    marked = state.daysWithEvents,
                    onSelect = onSelectDay,
                )
            }
        },
        detail = {
            Column(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                if (state.error != null || state.notice != null) {
                    val tint = if (state.error != null) aphroditeColors.colorError else aphroditeColors.colorSuccess
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(tint.copy(alpha = 0.14f))
                            .padding(horizontal = AphroditeSpacing.md, vertical = AphroditeSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = state.error ?: state.notice.orEmpty(),
                            color = tint,
                            style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        AphroditeIconButton(
                            icon = AphroditeIcons.Close,
                            contentDescription = "Dismiss",
                            onClick = onDismissError,
                            size = 22.dp,
                            tint = tint,
                        )
                    }
                }
                when {
                    state.showSyncPanel -> CalDavPanel(
                        accounts = state.accounts,
                        draft = state.accountDraft,
                        syncing = state.syncing,
                        onAddAccount = onAddAccount,
                        onDraftChange = onAccountDraftChange,
                        onCancelDraft = onCancelAccountDraft,
                        onSaveAccount = onSaveAccount,
                        onSyncAccount = onSyncAccount,
                        onDeleteAccount = onDeleteAccount,
                        onImportIcs = onImportIcs,
                        onExportIcs = onExportIcs,
                        onClose = onToggleSyncPanel,
                    )

                    state.draft != null -> EventEditor(
                        draft = state.draft,
                        onChange = onDraftChange,
                        onCancel = onCancelEdit,
                        onSave = onSave,
                    )

                    else -> DayAgenda(
                        day = state.selectedDay,
                        occurrences = state.dayOccurrences,
                        onAdd = onAdd,
                        onEdit = onEdit,
                        onDelete = onDelete,
                    )
                }
            }
        },
    )
}

@Composable
private fun MonthHeader(
    month: YearMonth,
    syncing: Boolean,
    showSyncPanel: Boolean,
    hasAccounts: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
    onSync: () -> Unit,
    onToggleSyncPanel: () -> Unit,
    onAdd: () -> Unit,
) {
    val colors = aphroditeColors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = AphroditeSpacing.sm, vertical = AphroditeSpacing.sm),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AphroditeIconButton(
            icon = AphroditeIcons.ChevronLeft,
            contentDescription = "Previous month",
            onClick = onPrevious,
            size = 28.dp,
        )
        Text(
            text = month.format(MONTH_FORMAT),
            color = colors.fg,
            style = androidx.compose.material3.MaterialTheme.typography.titleMedium,
            modifier = Modifier
                .weight(1f)
                .padding(horizontal = AphroditeSpacing.sm),
        )
        AphroditeIconButton(
            icon = AphroditeIcons.ChevronRight,
            contentDescription = "Next month",
            onClick = onNext,
            size = 28.dp,
        )
        if (syncing) {
            AphroditeSpinner(size = 16.dp)
        } else if (hasAccounts) {
            AphroditeIconButton(
                icon = AphroditeIcons.Refresh,
                contentDescription = "Sync CalDAV",
                onClick = onSync,
                size = 28.dp,
            )
        }
        AphroditeIconButton(
            icon = AphroditeIcons.Cloud,
            contentDescription = "CalDAV accounts",
            onClick = onToggleSyncPanel,
            size = 28.dp,
            tint = if (showSyncPanel) colors.accentPrimary else colors.colorMuted,
        )
        AphroditeIconButton(
            icon = AphroditeIcons.Plus,
            contentDescription = "New event",
            onClick = onAdd,
            size = 28.dp,
            tint = colors.accentPrimary,
        )
    }
}

@Composable
private fun MonthGrid(
    month: YearMonth,
    selected: LocalDate,
    marked: Set<Int>,
    onSelect: (LocalDate) -> Unit,
) {
    val colors = aphroditeColors
    val firstOfMonth = month.atDay(1)
    val leading = (firstOfMonth.dayOfWeek.value - 1).coerceAtLeast(0)
    val daysInMonth = month.lengthOfMonth()
    val cells = leading + daysInMonth
    val rows = (cells + 6) / 7

    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = AphroditeSpacing.sm)) {
        Row(modifier = Modifier.fillMaxWidth()) {
            listOf("M", "T", "W", "T", "F", "S", "S").forEach { label ->
                Text(
                    text = label,
                    color = colors.colorMuted,
                    style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                    modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        }
        Box(Modifier.size(AphroditeSpacing.xs))

        repeat(rows) { row ->
            Row(modifier = Modifier.fillMaxWidth()) {
                repeat(7) { column ->
                    val cellIndex = row * 7 + column
                    val dayNumber = cellIndex - leading + 1
                    val inMonth = dayNumber in 1..daysInMonth
                    val date = if (inMonth) month.atDay(dayNumber) else null
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .aspectRatio(1.15f)
                            .padding(1.dp)
                            .clip(RoundedCornerShape(AphroditeRadius.xs))
                            .background(
                                when {
                                    date == null -> androidx.compose.ui.graphics.Color.Transparent
                                    date == selected -> colors.accentPrimary.copy(alpha = 0.22f)
                                    date == LocalDate.now() -> colors.toggleBg
                                    else -> androidx.compose.ui.graphics.Color.Transparent
                                },
                            )
                            .then(
                                if (date != null) {
                                    Modifier.clickable(role = Role.Button) { onSelect(date) }
                                } else {
                                    Modifier
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (date != null) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text(
                                    text = date.dayOfMonth.toString(),
                                    color = if (date == selected) colors.accentPrimary else colors.fg,
                                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                                    fontWeight = if (date == selected) FontWeight.SemiBold else FontWeight.Normal,
                                )
                                if (date.dayOfMonth in marked && YearMonth.from(date) == month) {
                                    Box(
                                        Modifier
                                            .size(4.dp)
                                            .clip(RoundedCornerShape(AphroditeRadius.pill))
                                            .background(
                                                if (date == selected) colors.accentPrimary else colors.colorAccent,
                                            ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayAgenda(
    day: LocalDate,
    occurrences: List<CalendarOccurrence>,
    onAdd: () -> Unit,
    onEdit: (String) -> Unit,
    onDelete: (String) -> Unit,
) {
    val colors = aphroditeColors
    val zone = ZoneId.systemDefault()

    Column(modifier = Modifier.fillMaxWidth().padding(AphroditeSpacing.lg)) {
        Text(
            text = day.format(DateTimeFormatter.ofPattern("EEEE d MMMM")),
            color = colors.fg,
            style = androidx.compose.material3.MaterialTheme.typography.titleLarge,
        )
        Box(Modifier.size(AphroditeSpacing.md))

        if (occurrences.isEmpty()) {
            AphroditeEmptyState(
                title = "Nothing scheduled",
                description = "Add an event for this day.",
                icon = AphroditeIcons.Calendar,
                action = { AphroditeButton(text = "New event", onClick = onAdd, icon = AphroditeIcons.Plus) },
            )
        } else {
            occurrences.forEach { occ ->
                val event = occ.event
                val start = LocalDateTime.ofInstant(Instant.ofEpochMilli(occ.startAt), zone)
                val end = LocalDateTime.ofInstant(Instant.ofEpochMilli(occ.endAt), zone)
                val repeatBadge = RruleExpander.describe(event.recurrenceRule)
                AphroditeCard(
                    modifier = Modifier.fillMaxWidth().padding(bottom = AphroditeSpacing.sm),
                    onClick = { onEdit(event.id) },
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .width(4.dp)
                                .height(28.dp)
                                .clip(RoundedCornerShape(AphroditeRadius.pill))
                                .background(colors.accentPrimary),
                        )
                        Box(Modifier.size(AphroditeSpacing.sm))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = event.summary,
                                color = colors.fg,
                                style = androidx.compose.material3.MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            val subtitle = buildString {
                                append(
                                    if (event.isAllDay) {
                                        "All day"
                                    } else {
                                        "${start.format(TIME_FORMAT)} – ${end.format(TIME_FORMAT)}"
                                    },
                                )
                                repeatBadge?.let { append(" · ").append(it) }
                                event.location?.takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
                            }
                            Text(
                                text = subtitle,
                                color = colors.colorMuted,
                                style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        AphroditeIconButton(
                            icon = AphroditeIcons.Trash,
                            contentDescription = "Delete",
                            onClick = { onDelete(event.id) },
                            size = 26.dp,
                            tint = colors.colorError,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EventEditor(
    draft: EventDraft,
    onChange: (EventDraft) -> Unit,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    val colors = aphroditeColors
    Column(
        modifier = Modifier.fillMaxWidth().padding(AphroditeSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(AphroditeSpacing.md),
    ) {
        AphroditeSectionHeader(
            title = if (draft.isNew) "New event" else "Edit event",
            icon = AphroditeIcons.Calendar,
        )
        Text(
            text = draft.day.format(DateTimeFormatter.ofPattern("EEEE d MMMM yyyy")),
            color = colors.colorMuted,
            style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
        )
        AphroditeTextField(
            value = draft.title,
            onValueChange = { onChange(draft.copy(title = it)) },
            placeholder = "Title",
            leadingIcon = AphroditeIcons.Type,
        )
        AphroditeTextField(
            value = draft.location,
            onValueChange = { onChange(draft.copy(location = it)) },
            placeholder = "Location (optional)",
            leadingIcon = AphroditeIcons.Globe,
        )
        AphroditeTextField(
            value = draft.description,
            onValueChange = { onChange(draft.copy(description = it)) },
            placeholder = "Notes (optional)",
            leadingIcon = AphroditeIcons.Notes,
        )
        AphroditeSwitchRow(
            label = "All day",
            checked = draft.allDay,
            onCheckedChange = { onChange(draft.copy(allDay = it)) },
        )

        if (!draft.allDay) {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm),
            ) {
                (7..21).forEach { hour ->
                    val selected = draft.startHour == hour
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(AphroditeRadius.xs))
                            .background(if (selected) colors.accentPrimary.copy(alpha = 0.2f) else colors.toggleBg)
                            .border(
                                1.dp,
                                if (selected) colors.accentPrimary else colors.border,
                                RoundedCornerShape(AphroditeRadius.xs),
                            )
                            .clickable(role = Role.Button) {
                                onChange(draft.copy(startHour = hour, startMinute = 0))
                            }
                            .padding(horizontal = AphroditeSpacing.md, vertical = AphroditeSpacing.sm),
                    ) {
                        Text(
                            text = "%02d:00".format(hour),
                            color = if (selected) colors.accentPrimary else colors.fg,
                            style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }

            Text(
                text = "Duration",
                color = colors.fg,
                style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm)) {
                listOf(30, 60, 90, 120, 240).forEach { minutes ->
                    val selected = draft.durationMinutes == minutes
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(AphroditeRadius.xs))
                            .background(if (selected) colors.accentPrimary.copy(alpha = 0.2f) else colors.toggleBg)
                            .border(
                                1.dp,
                                if (selected) colors.accentPrimary else colors.border,
                                RoundedCornerShape(AphroditeRadius.xs),
                            )
                            .clickable(role = Role.Button) {
                                onChange(draft.copy(durationMinutes = minutes))
                            }
                            .padding(horizontal = AphroditeSpacing.md, vertical = AphroditeSpacing.sm),
                    ) {
                        Text(
                            text = if (minutes < 60) "${minutes}m" else "${minutes / 60}h",
                            color = if (selected) colors.accentPrimary else colors.fg,
                            style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }

        Text(
            text = "Repeat",
            color = colors.fg,
            style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm),
        ) {
            RECURRENCE_OPTIONS.forEach { (label, rule) ->
                val selected = draft.recurrenceRule.equals(rule, ignoreCase = true) ||
                    (draft.recurrenceRule.isNullOrBlank() && rule == null)
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(AphroditeRadius.xs))
                        .background(if (selected) colors.accentPrimary.copy(alpha = 0.2f) else colors.toggleBg)
                        .border(
                            1.dp,
                            if (selected) colors.accentPrimary else colors.border,
                            RoundedCornerShape(AphroditeRadius.xs),
                        )
                        .clickable(role = Role.Button) {
                            onChange(draft.copy(recurrenceRule = rule))
                        }
                        .padding(horizontal = AphroditeSpacing.md, vertical = AphroditeSpacing.sm),
                ) {
                    Text(
                        text = label,
                        color = if (selected) colors.accentPrimary else colors.fg,
                        style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                    )
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm)) {
            AphroditeButton(
                text = if (draft.isNew) "Add" else "Save",
                onClick = onSave,
                icon = AphroditeIcons.Check,
                enabled = draft.title.isNotBlank(),
            )
            AphroditeButton(
                text = "Cancel",
                onClick = onCancel,
                style = AphroditeButtonStyle.Secondary,
            )
        }
        Box(Modifier.size(AphroditeSpacing.huge))
    }
}

@Composable
private fun CalDavPanel(
    accounts: List<CalendarAccountEntity>,
    draft: CalDavAccountDraft?,
    syncing: Boolean,
    onAddAccount: () -> Unit,
    onDraftChange: (CalDavAccountDraft) -> Unit,
    onCancelDraft: () -> Unit,
    onSaveAccount: () -> Unit,
    onSyncAccount: (String) -> Unit,
    onDeleteAccount: (String) -> Unit,
    onImportIcs: () -> Unit,
    onExportIcs: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = aphroditeColors
    Column(
        modifier = Modifier.fillMaxWidth().padding(AphroditeSpacing.lg),
        verticalArrangement = Arrangement.spacedBy(AphroditeSpacing.md),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AphroditeSectionHeader(
                title = "CalDAV Sync & iCalendar",
                icon = AphroditeIcons.Cloud,
                modifier = Modifier.weight(1f),
            )
            AphroditeIconButton(
                icon = AphroditeIcons.Close,
                contentDescription = "Close",
                onClick = onClose,
                size = 28.dp,
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm)) {
            AphroditeButton(
                text = "Import .ics",
                onClick = onImportIcs,
                icon = AphroditeIcons.Upload,
                style = AphroditeButtonStyle.Secondary,
                size = AphroditeButtonSize.Small,
            )
            AphroditeButton(
                text = "Export .ics",
                onClick = onExportIcs,
                icon = AphroditeIcons.Download,
                style = AphroditeButtonStyle.Secondary,
                size = AphroditeButtonSize.Small,
            )
        }
        AphroditeDivider()

        if (draft != null) {
            AphroditeTextField(
                value = draft.name,
                onValueChange = { onDraftChange(draft.copy(name = it)) },
                placeholder = "Account name (e.g. Nextcloud)",
                leadingIcon = AphroditeIcons.Type,
            )
            AphroditeTextField(
                value = draft.serverUrl,
                onValueChange = { onDraftChange(draft.copy(serverUrl = it)) },
                placeholder = "https://cloud.example.com/remote.php/dav/calendars/user/",
                leadingIcon = AphroditeIcons.Server,
            )
            AphroditeTextField(
                value = draft.username,
                onValueChange = { onDraftChange(draft.copy(username = it)) },
                placeholder = "Username",
                leadingIcon = AphroditeIcons.User,
            )
            AphroditePasswordField(
                value = draft.password,
                onValueChange = { onDraftChange(draft.copy(password = it)) },
                placeholder = "Password or app password (stored encrypted)",
                revealed = false,
                onToggleReveal = {},
            )
            Row(horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm)) {
                AphroditeButton(
                    text = "Save & sync",
                    onClick = onSaveAccount,
                    icon = AphroditeIcons.Check,
                    loading = syncing,
                )
                AphroditeButton(
                    text = "Cancel",
                    onClick = onCancelDraft,
                    style = AphroditeButtonStyle.Secondary,
                )
            }
        } else {
            AphroditeButton(
                text = "Add CalDAV account",
                onClick = onAddAccount,
                icon = AphroditeIcons.Plus,
                size = AphroditeButtonSize.Small,
            )
            AphroditeDivider()
            if (accounts.isEmpty()) {
                AphroditeEmptyState(
                    title = "No CalDAV accounts",
                    description = "Connect Nextcloud, Radicale, Fastmail, Baikal or any standard CalDAV server.",
                    icon = AphroditeIcons.Cloud,
                )
            } else {
                accounts.forEach { account ->
                    AphroditeCard(modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = account.name,
                                    color = colors.fg,
                                    style = androidx.compose.material3.MaterialTheme.typography.titleSmall,
                                )
                                Text(
                                    text = account.serverUrl,
                                    color = colors.colorMuted,
                                    style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                account.lastError?.let {
                                    Text(
                                        text = it,
                                        color = colors.colorError,
                                        style = androidx.compose.material3.MaterialTheme.typography.labelSmall,
                                    )
                                }
                            }
                            AphroditeIconButton(
                                icon = AphroditeIcons.Refresh,
                                contentDescription = "Sync",
                                onClick = { onSyncAccount(account.id) },
                                size = 26.dp,
                            )
                            AphroditeIconButton(
                                icon = AphroditeIcons.Trash,
                                contentDescription = "Delete",
                                onClick = { onDeleteAccount(account.id) },
                                size = 26.dp,
                                tint = colors.colorError,
                            )
                        }
                    }
                }
            }
        }
    }
}
