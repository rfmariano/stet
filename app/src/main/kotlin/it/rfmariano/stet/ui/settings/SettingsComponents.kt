@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3Api::class,
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
)

package it.rfmariano.stet.ui.settings

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import it.rfmariano.stet.R
import it.rfmariano.stet.model.ThemeMode
import it.rfmariano.stet.ui.theme.StetIcons

internal val STET_READABLE_MAX_WIDTH = 640.dp

@Composable
internal fun isCompactHeight(): Boolean = LocalConfiguration.current.screenHeightDp < 480

internal fun Modifier.stetReadableWidth(maxWidth: Dp = STET_READABLE_MAX_WIDTH): Modifier =
    widthIn(max = maxWidth).fillMaxWidth()

@Composable
internal fun stetTopAppBarColors(): TopAppBarColors = TopAppBarDefaults.topAppBarColors(
    containerColor = MaterialTheme.colorScheme.surface,
    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer,
    titleContentColor = MaterialTheme.colorScheme.onSurface,
    navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
    actionIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
internal fun stetSegmentedItemColors(
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLow,
): ListItemColors = ListItemDefaults.segmentedColors(
    containerColor = containerColor,
    disabledContainerColor = containerColor,
)

@Composable
internal fun SettingsSectionHeader(
    @StringRes label: Int,
    isFirst: Boolean = false,
) {
    Text(
        text = stringResource(label),
        modifier = Modifier.padding(
            start = 12.dp,
            top = if (isFirst) 8.dp else 24.dp,
            end = 12.dp,
            bottom = 10.dp,
        ),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
internal fun SettingsIconBadge(
    icon: ImageVector,
    enabled: Boolean = true,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    size: Dp = 40.dp,
    iconSize: Dp = 20.dp,
) {
    Surface(
        modifier = Modifier.size(size),
        shape = MaterialTheme.shapes.large,
        color = if (enabled) {
            containerColor
        } else {
            MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f)
        },
        contentColor = if (enabled) {
            contentColor
        } else {
            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f)
        },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

@Composable
internal fun SettingsItem(
    icon: ImageVector,
    title: String,
    value: String,
    shapes: ListItemShapes,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    showChevron: Boolean = false,
    titleColor: Color = Color.Unspecified,
    iconContainerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    iconContentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val resolvedTrailing: (@Composable () -> Unit)? = trailingContent ?: if (showChevron) {
        {
            Icon(
                imageVector = StetIcons.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    } else {
        null
    }
    SegmentedListItem(
        onClick = onClick,
        enabled = enabled,
        shapes = shapes,
        colors = stetSegmentedItemColors(),
        leadingContent = {
            SettingsIconBadge(
                icon = icon,
                enabled = enabled,
                containerColor = iconContainerColor,
                contentColor = iconContentColor,
            )
        },
        supportingContent = { Text(value) },
        trailingContent = resolvedTrailing,
        modifier = modifier,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMediumEmphasized,
            color = titleColor,
        )
    }
}

@Composable
internal fun SwitchSettingsItem(
    icon: ImageVector,
    title: String,
    value: String,
    checked: Boolean,
    shapes: ListItemShapes,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    iconContainerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    iconContentColor: Color = MaterialTheme.colorScheme.onSecondaryContainer,
    onCheckedChange: (Boolean) -> Unit,
) {
    SegmentedListItem(
        onClick = { if (enabled) onCheckedChange(!checked) },
        enabled = enabled,
        shapes = shapes,
        colors = stetSegmentedItemColors(),
        leadingContent = {
            SettingsIconBadge(
                icon = icon,
                enabled = enabled,
                containerColor = iconContainerColor,
                contentColor = iconContentColor,
            )
        },
        supportingContent = { Text(value) },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = null,
                enabled = enabled,
                thumbContent = if (checked) {
                    {
                        Icon(
                            imageVector = StetIcons.Check,
                            contentDescription = null,
                            modifier = Modifier.size(SwitchDefaults.IconSize),
                        )
                    }
                } else {
                    null
                },
            )
        },
        modifier = modifier.semantics {
            role = Role.Switch
            toggleableState = ToggleableState(checked)
        },
    ) {
        Text(text = title, style = MaterialTheme.typography.titleMediumEmphasized)
    }
}

@Composable
internal fun SettingsProgressIndicator(tag: String) {
    CircularProgressIndicator(
        modifier = Modifier
            .size(22.dp)
            .testTag(tag),
        strokeWidth = 2.5.dp,
    )
}

@Composable
internal fun ThemePreviewSelector(
    selected: ThemeMode,
    lightScheme: ColorScheme,
    darkScheme: ColorScheme,
    onSelect: (ThemeMode) -> Unit,
) {
    val themeDescription = stringResource(R.string.settings_theme)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .selectableGroup()
            .semantics { contentDescription = themeDescription },
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        ThemeMode.entries.forEach { mode ->
            val isSelected = mode == selected
            Surface(
                onClick = { onSelect(mode) },
                modifier = Modifier
                    .weight(1f)
                    .semantics {
                        role = Role.RadioButton
                        this.selected = isSelected
                    },
                shape = MaterialTheme.shapes.largeIncreased,
                color = if (isSelected) {
                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.42f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
                border = BorderStroke(
                    width = if (isSelected) 2.dp else 1.dp,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                    },
                ),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(modifier = Modifier.fillMaxWidth()) {
                        ThemePreviewArt(
                            mode = mode,
                            lightScheme = lightScheme,
                            darkScheme = darkScheme,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(76.dp),
                        )
                        if (isSelected) {
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(5.dp)
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary),
                                contentAlignment = Alignment.Center,
                            ) {
                                Icon(
                                    imageVector = StetIcons.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(13.dp),
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(themeLabelRes(mode)),
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                        ),
                        color = if (isSelected) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                        textAlign = TextAlign.Center,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
private fun ThemePreviewArt(
    mode: ThemeMode,
    lightScheme: ColorScheme,
    darkScheme: ColorScheme,
    modifier: Modifier = Modifier,
) {
    val frameShape = RoundedCornerShape(12.dp)
    val frameBorder = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    when (mode) {
        ThemeMode.LIGHT -> MiniStetSurface(
            scheme = lightScheme,
            modifier = modifier
                .clip(frameShape)
                .border(1.dp, frameBorder, frameShape),
        )

        ThemeMode.DARK -> MiniStetSurface(
            scheme = darkScheme,
            modifier = modifier
                .clip(frameShape)
                .border(1.dp, frameBorder, frameShape),
        )

        ThemeMode.SYSTEM -> Row(
            modifier = modifier
                .clip(frameShape)
                .border(1.dp, frameBorder, frameShape),
        ) {
            MiniStetSurface(
                scheme = lightScheme,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                compact = true,
            )
            Box(
                modifier = Modifier
                    .width(1.dp)
                    .fillMaxHeight()
                    .background(frameBorder),
            )
            MiniStetSurface(
                scheme = darkScheme,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                compact = true,
            )
        }
    }
}

@Composable
private fun MiniStetSurface(
    scheme: ColorScheme,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
) {
    Column(
        modifier = modifier
            .background(scheme.surface)
            .padding(horizontal = if (compact) 5.dp else 8.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        // Editorial top shelf banner
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(28.dp)
                .clip(RoundedCornerShape(7.dp))
                .background(scheme.primaryContainer)
                .padding(horizontal = if (compact) 4.dp else 7.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(0.72f)
                    .clip(RoundedCornerShape(3.dp))
                    .background(scheme.primary.copy(alpha = 0.55f)),
            )
            Box(
                modifier = Modifier
                    .weight(1.1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(3.dp))
                    .background(scheme.primary),
            )
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(0.6f)
                    .clip(RoundedCornerShape(3.dp))
                    .background(scheme.tertiary.copy(alpha = 0.7f)),
            )
        }
        // Miniature segmented book rows
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            MiniBookRow(
                scheme = scheme,
                spineColor = scheme.secondaryContainer,
                shape = RoundedCornerShape(
                    topStart = 6.dp,
                    topEnd = 6.dp,
                    bottomStart = 2.dp,
                    bottomEnd = 2.dp,
                ),
                compact = compact,
            )
            MiniBookRow(
                scheme = scheme,
                spineColor = scheme.tertiaryContainer,
                shape = RoundedCornerShape(
                    topStart = 2.dp,
                    topEnd = 2.dp,
                    bottomStart = 6.dp,
                    bottomEnd = 6.dp,
                ),
                compact = compact,
            )
        }
    }
}

@Composable
private fun MiniBookRow(
    scheme: ColorScheme,
    spineColor: Color,
    shape: RoundedCornerShape,
    compact: Boolean,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(12.dp)
            .clip(shape)
            .background(scheme.surfaceContainerLow)
            .padding(horizontal = if (compact) 4.dp else 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(width = 5.dp, height = 7.dp)
                .clip(RoundedCornerShape(1.5.dp))
                .background(spineColor),
        )
        Box(
            modifier = Modifier
                .fillMaxWidth(0.68f)
                .height(3.5.dp)
                .clip(CircleShape)
                .background(scheme.onSurface.copy(alpha = 0.35f)),
        )
    }
}

@Composable
internal fun <T> ChoiceBottomSheet(
    title: String,
    choices: List<T>,
    selected: T,
    label: @Composable (T) -> String,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
    supportingLabel: (@Composable (T) -> String?)? = null,
    leadingIcon: ((T) -> ImageVector)? = null,
) {
    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded),
    )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .navigationBarsPadding()
                .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmallEmphasized,
                modifier = Modifier.padding(start = 8.dp, end = 8.dp, bottom = 16.dp),
            )
            Column(
                modifier = Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(ListItemDefaults.SegmentedGap),
            ) {
                choices.forEachIndexed { index, choice ->
                    val isSelected = choice == selected
                    val supporting = supportingLabel?.invoke(choice)
                    SegmentedListItem(
                        selected = isSelected,
                        onClick = { onSelect(choice) },
                        shapes = ListItemDefaults.segmentedShapes(index, choices.size),
                        colors = ListItemDefaults.segmentedColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                            selectedContainerColor = MaterialTheme.colorScheme.secondaryContainer,
                            selectedContentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                            selectedLeadingContentColor =
                                MaterialTheme.colorScheme.onSecondaryContainer,
                            selectedSupportingContentColor =
                                MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.82f),
                            selectedTrailingContentColor =
                                MaterialTheme.colorScheme.onSecondaryContainer,
                        ),
                        leadingContent = leadingIcon?.let { iconProvider ->
                            {
                                SettingsIconBadge(
                                    icon = iconProvider(choice),
                                    containerColor = if (isSelected) {
                                        MaterialTheme.colorScheme.primaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.surfaceContainerLow
                                    },
                                    contentColor = if (isSelected) {
                                        MaterialTheme.colorScheme.onPrimaryContainer
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    },
                                )
                            }
                        },
                        supportingContent = supporting?.let { text ->
                            { Text(text) }
                        },
                        trailingContent = if (isSelected) {
                            {
                                Icon(
                                    imageVector = StetIcons.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        } else {
                            null
                        },
                        modifier = Modifier.semantics {
                            role = Role.RadioButton
                        },
                    ) {
                        Text(
                            text = label(choice),
                            style = if (isSelected) {
                                MaterialTheme.typography.titleMediumEmphasized
                            } else {
                                MaterialTheme.typography.titleMedium
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun BackupProgressDialog(operation: BackupOperation) {
    val title = when (operation) {
        BackupOperation.EXPORT -> stringResource(R.string.settings_backup_creating)
        BackupOperation.CHECK_RESTORE -> stringResource(R.string.settings_backup_checking)
        BackupOperation.RESTORE -> stringResource(R.string.settings_backup_restoring)
        BackupOperation.ERASE -> return
    }

    BackHandler { }
    Dialog(
        onDismissRequest = {},
        properties = DialogProperties(
            dismissOnBackPress = false,
            dismissOnClickOutside = false,
        ),
    ) {
        Surface(
            modifier = Modifier
                .widthIn(max = 360.dp)
                .fillMaxWidth()
                .testTag("backup_progress_dialog"),
            shape = MaterialTheme.shapes.extraLarge,
            tonalElevation = 6.dp,
        ) {
            Row(
                modifier = Modifier.padding(24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ContainedLoadingIndicator(
                    modifier = Modifier
                        .size(44.dp)
                        .testTag("backup_dialog_progress"),
                )
                Column(modifier = Modifier.padding(start = 18.dp)) {
                    Text(title, style = MaterialTheme.typography.titleMediumEmphasized)
                    Text(
                        text = stringResource(R.string.settings_backup_progress_description),
                        modifier = Modifier.padding(top = 4.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@StringRes
internal fun themeLabelRes(mode: ThemeMode): Int = when (mode) {
    ThemeMode.SYSTEM -> R.string.settings_theme_system
    ThemeMode.LIGHT -> R.string.settings_theme_light
    ThemeMode.DARK -> R.string.settings_theme_dark
}
