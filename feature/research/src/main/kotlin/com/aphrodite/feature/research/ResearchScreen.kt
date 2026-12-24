package com.aphrodite.feature.research

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.aphrodite.designsystem.components.AphroditeButton
import com.aphrodite.designsystem.components.AphroditeButtonSize
import com.aphrodite.designsystem.components.AphroditeButtonStyle
import com.aphrodite.designsystem.components.AphroditeCard
import com.aphrodite.designsystem.components.AphroditeDivider
import com.aphrodite.designsystem.components.AphroditeEmptyState
import com.aphrodite.designsystem.components.AphroditeIconButton
import com.aphrodite.designsystem.components.AphroditeSectionHeader
import com.aphrodite.designsystem.components.AphroditeSpinner
import com.aphrodite.designsystem.components.AphroditeTextField
import com.aphrodite.designsystem.icons.AphroditeIcons
import com.aphrodite.designsystem.theme.AphroditeSpacing
import com.aphrodite.designsystem.theme.aphroditeColors

/** Dedicated deep-research surface backed by [ResearchTool] and streaming synthesis. */
@Composable
fun ResearchScreen(
    state: ResearchUiState,
    onQueryChange: (String) -> Unit,
    onSourceCountChange: (Int) -> Unit,
    onSelectModel: (String) -> Unit,
    onRun: () -> Unit,
    onStop: () -> Unit,
    onSaveToDocuments: () -> Unit,
    onSaveToNotes: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = aphroditeColors
    var showRawSources by remember { mutableStateOf(false) }

    Column(modifier = modifier.fillMaxSize()) {
        if (state.error != null || state.notice != null) {
            val tint = if (state.error != null) colors.colorError else colors.colorSuccess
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
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f),
                )
                AphroditeIconButton(
                    icon = AphroditeIcons.Close,
                    contentDescription = "Dismiss",
                    onClick = onDismiss,
                    size = 22.dp,
                    tint = tint,
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(AphroditeSpacing.lg),
            verticalArrangement = Arrangement.spacedBy(AphroditeSpacing.md),
        ) {
            AphroditeSectionHeader(title = "Deep Research", icon = AphroditeIcons.Research)

            AphroditeTextField(
                value = state.query,
                onValueChange = onQueryChange,
                placeholder = "What do you want to research across multiple web sources?",
                leadingIcon = AphroditeIcons.Search,
                singleLine = false,
                minHeight = 84.dp,
            )

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm),
                modifier = Modifier.horizontalScroll(rememberScrollState()),
            ) {
                Text(
                    text = "Sources:",
                    color = colors.colorMuted,
                    style = MaterialTheme.typography.labelSmall,
                )
                listOf(3, 5, 8).forEach { count ->
                    AphroditeButton(
                        text = "$count",
                        onClick = { onSourceCountChange(count) },
                        style = if (state.sourceCount == count) AphroditeButtonStyle.Primary else AphroditeButtonStyle.Secondary,
                        size = AphroditeButtonSize.Small,
                    )
                }
            }

            if (state.models.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.xs),
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                ) {
                    Text(
                        text = "Model:",
                        color = colors.colorMuted,
                        style = MaterialTheme.typography.labelSmall,
                    )
                    state.models.take(8).forEach { model ->
                        val active = model.id == state.selectedModelId
                        AphroditeButton(
                            text = model.displayName ?: model.modelId,
                            onClick = { onSelectModel(model.id) },
                            style = if (active) AphroditeButtonStyle.Primary else AphroditeButtonStyle.Secondary,
                            size = AphroditeButtonSize.Small,
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm)) {
                if (state.isBusy) {
                    AphroditeButton(
                        text = "Stop",
                        onClick = onStop,
                        icon = AphroditeIcons.Stop,
                        style = AphroditeButtonStyle.Danger,
                    )
                } else {
                    AphroditeButton(
                        text = "Research",
                        onClick = onRun,
                        icon = AphroditeIcons.Research,
                        enabled = state.canRun,
                    )
                }
                if (state.hasOutput && !state.isBusy) {
                    AphroditeButton(
                        text = "Save to Documents",
                        onClick = onSaveToDocuments,
                        icon = AphroditeIcons.Library,
                        style = AphroditeButtonStyle.Secondary,
                        size = AphroditeButtonSize.Small,
                    )
                    AphroditeButton(
                        text = "Save to Notes",
                        onClick = onSaveToNotes,
                        icon = AphroditeIcons.Notes,
                        style = AphroditeButtonStyle.Secondary,
                        size = AphroditeButtonSize.Small,
                    )
                }
            }

            if (state.isBusy) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm),
                ) {
                    AphroditeSpinner(size = 16.dp)
                    Text(
                        text = when (state.phase) {
                            ResearchPhase.GatheringSources -> "Searching and reading up to ${state.sourceCount} sources…"
                            ResearchPhase.Synthesizing -> "Synthesizing cited report…"
                            else -> ""
                        },
                        color = colors.accentPrimary,
                        style = MaterialTheme.typography.bodySmall,
                        fontWeight = FontWeight.Medium,
                    )
                }
            }

            AphroditeDivider()

            when {
                !state.hasOutput && !state.isBusy -> {
                    AphroditeEmptyState(
                        title = "Multi-source web research",
                        description = "Reads full pages concurrently instead of snippets, synthesizes a cited report, and lets you file it into Documents or Notes.",
                        icon = AphroditeIcons.Research,
                    )
                }

                else -> {
                    if (state.report.isNotBlank()) {
                        AphroditeCard(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = state.report,
                                color = colors.fg,
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }

                    if (state.rawSources.isNotBlank() && state.rawSources != state.report) {
                        AphroditeButton(
                            text = if (showRawSources) "Hide source extracts" else "Show source extracts",
                            onClick = { showRawSources = !showRawSources },
                            style = AphroditeButtonStyle.Secondary,
                            size = AphroditeButtonSize.Small,
                        )
                        if (showRawSources) {
                            AphroditeCard(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = state.rawSources,
                                    color = colors.colorSubheader,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
