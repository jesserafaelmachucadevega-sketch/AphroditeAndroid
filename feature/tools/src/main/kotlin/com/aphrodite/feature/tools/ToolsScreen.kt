package com.aphrodite.feature.tools

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.aphrodite.core.adaptive.AphroditeTwoPane
import com.aphrodite.designsystem.components.AphroditeButton
import com.aphrodite.designsystem.components.AphroditeButtonSize
import com.aphrodite.designsystem.components.AphroditeButtonStyle
import com.aphrodite.designsystem.components.AphroditeCard
import com.aphrodite.designsystem.components.AphroditeDivider
import com.aphrodite.designsystem.components.AphroditeEmptyState
import com.aphrodite.designsystem.components.AphroditeIconButton
import com.aphrodite.designsystem.components.AphroditePasswordField
import com.aphrodite.designsystem.components.AphroditeSearchField
import com.aphrodite.designsystem.components.AphroditeSectionHeader
import com.aphrodite.designsystem.components.AphroditeTextField
import com.aphrodite.designsystem.icons.AphroditeIcons
import com.aphrodite.designsystem.theme.AphroditeSpacing
import com.aphrodite.designsystem.theme.aphroditeColors

/** Interactive registry and test runner for built-in and MCP agent tools. */
@Composable
fun ToolsScreen(
    state: ToolsUiState,
    onQueryChange: (String) -> Unit,
    onSelect: (String) -> Unit,
    onClearSelection: () -> Unit,
    onRefresh: () -> Unit,
    onArgumentsChange: (String) -> Unit,
    onRun: () -> Unit,
    onBraveKeyChange: (String) -> Unit,
    onSaveBraveKey: () -> Unit,
    onClearBraveKey: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = aphroditeColors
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

        AphroditeTwoPane(
            showDetail = state.selectedTool != null,
            modifier = Modifier.weight(1f),
            listWidth = 360.dp,
            list = {
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = AphroditeSpacing.sm, vertical = AphroditeSpacing.sm),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Tools (${state.tools.size})",
                            color = colors.colorSubheader,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        AphroditeIconButton(
                            icon = AphroditeIcons.Refresh,
                            contentDescription = "Refresh tools",
                            onClick = onRefresh,
                            size = 28.dp,
                        )
                    }
                    Box(Modifier.padding(horizontal = AphroditeSpacing.sm)) {
                        AphroditeSearchField(
                            value = state.query,
                            onValueChange = onQueryChange,
                            placeholder = "Filter tools",
                        )
                    }
                    Box(Modifier.size(AphroditeSpacing.sm))
                    AphroditeDivider()

                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(state.visible, key = { it.name }) { tool ->
                            val active = tool.name == state.selectedName
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable(role = Role.Button) { onSelect(tool.name) }
                                    .background(if (active) colors.accentPrimary.copy(alpha = 0.08f) else androidx.compose.ui.graphics.Color.Transparent)
                                    .padding(AphroditeSpacing.sm),
                            ) {
                                AphroditeCard(modifier = Modifier.fillMaxWidth()) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = tool.name,
                                            color = colors.fg,
                                            style = MaterialTheme.typography.titleSmall,
                                            fontFamily = FontFamily.Monospace,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Text(
                                            text = if (tool.isMcp) "MCP" else "BUILT-IN",
                                            color = if (tool.isMcp) colors.colorAccent else colors.accentPrimary,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontWeight = FontWeight.SemiBold,
                                        )
                                    }
                                    Text(
                                        text = tool.description,
                                        color = colors.colorSubheader,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }

                        item(key = "brave_config") {
                            Column(modifier = Modifier.fillMaxWidth().padding(AphroditeSpacing.sm)) {
                                AphroditeCard(modifier = Modifier.fillMaxWidth()) {
                                    AphroditeSectionHeader(title = "Brave Search API Key", icon = AphroditeIcons.Globe)
                                    Text(
                                        text = if (state.hasBraveKey) {
                                            "Key stored encrypted. Web search uses Brave Search API."
                                        } else {
                                            "Optional. Without a key, web_search and research fall back to DuckDuckGo."
                                        },
                                        color = colors.colorMuted,
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                    AphroditePasswordField(
                                        value = state.braveKeyInput,
                                        onValueChange = onBraveKeyChange,
                                        placeholder = if (state.hasBraveKey) "Enter new key to replace" else "BSA…",
                                        revealed = false,
                                        onToggleReveal = {},
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(AphroditeSpacing.sm)) {
                                        AphroditeButton(
                                            text = "Save key",
                                            onClick = onSaveBraveKey,
                                            enabled = state.braveKeyInput.isNotBlank(),
                                            size = AphroditeButtonSize.Small,
                                        )
                                        if (state.hasBraveKey) {
                                            AphroditeButton(
                                                text = "Remove",
                                                onClick = onClearBraveKey,
                                                style = AphroditeButtonStyle.Danger,
                                                size = AphroditeButtonSize.Small,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            },
            emptyDetail = {
                AphroditeEmptyState(
                    title = "Inspect & test tools",
                    description = "Select any built-in or MCP tool to inspect its schema and run it directly.",
                    icon = AphroditeIcons.Tools,
                )
            },
            detail = {
                state.selectedTool?.let { tool ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(AphroditeSpacing.lg),
                        verticalArrangement = Arrangement.spacedBy(AphroditeSpacing.md),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            AphroditeSectionHeader(
                                title = tool.name,
                                icon = AphroditeIcons.Terminal,
                                modifier = Modifier.weight(1f),
                            )
                            AphroditeIconButton(
                                icon = AphroditeIcons.Close,
                                contentDescription = "Close",
                                onClick = onClearSelection,
                                size = 28.dp,
                            )
                        }

                        Text(
                            text = tool.description,
                            color = colors.fg,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (tool.whenToUse.isNotBlank()) {
                            Text(
                                text = tool.whenToUse,
                                color = colors.colorMuted,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }

                        AphroditeSectionHeader(title = "Arguments (JSON)", icon = AphroditeIcons.Code)
                        AphroditeTextField(
                            value = state.argumentsJson,
                            onValueChange = onArgumentsChange,
                            placeholder = "{}",
                            singleLine = false,
                            minHeight = 110.dp,
                        )

                        AphroditeButton(
                            text = if (state.running) "Running…" else "Run tool",
                            onClick = onRun,
                            icon = AphroditeIcons.Play,
                            loading = state.running,
                            enabled = !state.running,
                        )

                        state.lastOutput?.let { output ->
                            val statusColor = if (state.lastFailed) colors.colorError else colors.colorSuccess
                            val label = buildString {
                                append(if (state.lastFailed) "Failed" else "Output")
                                state.lastDurationMs?.let { append(" (${it}ms)") }
                            }
                            Text(
                                text = label,
                                color = statusColor,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            AphroditeCard(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = output,
                                    color = colors.fg,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }

                        AphroditeSectionHeader(title = "Parameter schema", icon = AphroditeIcons.Info)
                        AphroditeCard(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = tool.schemaJson,
                                color = colors.colorSubheader,
                                style = MaterialTheme.typography.bodySmall,
                                fontFamily = FontFamily.Monospace,
                            )
                        }
                    }
                }
            },
        )
    }
}
