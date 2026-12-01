package com.bernaferrari.wordkeep.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bernaferrari.wordkeep.ui.components.rememberHapticHelper
import com.bernaferrari.wordkeep.ui.components.storesNotesInBrowser
import com.bernaferrari.wordkeep.ui.icons.MaterialSymbols
import markor.shared.generated.resources.Res
import markor.shared.generated.resources.close
import markor.shared.generated.resources.private
import markor.shared.generated.resources.private_storage
import markor.shared.generated.resources.shared
import markor.shared.generated.resources.storage_internal_description
import markor.shared.generated.resources.storage_mode
import markor.shared.generated.resources.storage_private_browser_note
import markor.shared.generated.resources.storage_shared_android_only
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun StorageModeSettingItem(
    isExternalStorageEnabled: Boolean,
    onSwitchMode: (Boolean) -> Unit,
    enabled: Boolean,
    index: Int,
    itemCount: Int
) {
    val hapticHelper = rememberHapticHelper()

    SegmentedSettingSurface(index = index, itemCount = itemCount) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Text(
                text = stringResource(Res.string.storage_mode),
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface
            )
            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                verticalArrangement = Arrangement.spacedBy(0.dp),
            ) {
                ToggleButton(
                    enabled = enabled,
                    checked = !isExternalStorageEnabled,
                    onCheckedChange = { isChecked ->
                        if (isChecked && isExternalStorageEnabled) {
                            hapticHelper.performLightClick()
                            onSwitchMode(false)
                        }
                    },
                    shapes = ButtonGroupDefaults.connectedLeadingButtonShapes(),
                    colors = ToggleButtonDefaults.colors(
                        checkedContainerColor = MaterialTheme.colorScheme.primary,
                        checkedContentColor = MaterialTheme.colorScheme.onPrimary,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                ) {
                    Icon(
                        imageVector = if (isExternalStorageEnabled) MaterialSymbols.Outlined.Lock else MaterialSymbols.Filled.Lock,
                        contentDescription = null,
                        modifier = Modifier.size(ToggleButtonDefaults.IconSize),
                    )
                    Spacer(modifier = Modifier.size(ToggleButtonDefaults.IconSpacing))
                    Text(
                        text = stringResource(Res.string.private),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }

                ToggleButton(
                    enabled = enabled,
                    checked = isExternalStorageEnabled,
                    onCheckedChange = { isChecked ->
                        if (isChecked && !isExternalStorageEnabled) {
                            hapticHelper.performLightClick()
                            onSwitchMode(true)
                        }
                    },
                    shapes = ButtonGroupDefaults.connectedTrailingButtonShapes(),
                    colors = ToggleButtonDefaults.colors(
                        checkedContainerColor = MaterialTheme.colorScheme.primary,
                        checkedContentColor = MaterialTheme.colorScheme.onPrimary,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                ) {
                    Icon(
                        imageVector = if (!isExternalStorageEnabled) MaterialSymbols.Outlined.Folder else MaterialSymbols.Filled.Folder,
                        contentDescription = null,
                        modifier = Modifier.size(ToggleButtonDefaults.IconSize),
                    )
                    Spacer(modifier = Modifier.size(ToggleButtonDefaults.IconSpacing))
                    Text(
                        text = stringResource(Res.string.shared),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
internal fun PrivateStorageInfoDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(MaterialSymbols.Filled.Lock, contentDescription = null) },
        title = { Text(stringResource(Res.string.private_storage)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(Res.string.storage_internal_description))
                if (storesNotesInBrowser()) {
                    Text(stringResource(Res.string.storage_private_browser_note))
                }
                Text(stringResource(Res.string.storage_shared_android_only))
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(Res.string.close))
            }
        }
    )
}
