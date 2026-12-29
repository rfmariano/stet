@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)

package it.rfmariano.stet.ui.settings

import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import it.rfmariano.stet.R
import it.rfmariano.stet.ui.theme.StetIcons

@Composable
internal fun DeveloperSettingsSection(
    isDemoMode: Boolean,
    enabled: Boolean,
    onDemoModeToggle: (Boolean) -> Unit,
) {
    SettingsSectionHeader(R.string.settings_developer_section)
    SwitchSettingsItem(
        icon = StetIcons.Build,
        title = stringResource(R.string.settings_demo_mode),
        value = stringResource(R.string.settings_demo_mode_description),
        checked = isDemoMode,
        enabled = enabled,
        shapes = ListItemDefaults.segmentedShapes(0, 1),
        iconContainerColor = MaterialTheme.colorScheme.tertiaryContainer,
        iconContentColor = MaterialTheme.colorScheme.onTertiaryContainer,
        modifier = Modifier.testTag("settings_demo_mode"),
        onCheckedChange = onDemoModeToggle,
    )
}
