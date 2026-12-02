package com.bernaferrari.wordkeep.ui.screens.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ListItemColors
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.ListItemShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedListItem
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bernaferrari.wordkeep.ui.components.rememberHapticHelper
import com.bernaferrari.wordkeep.ui.theme.MarkorTheme
import markor.shared.generated.resources.Res
import markor.shared.generated.resources.font_size
import org.jetbrains.compose.resources.stringResource

/** Breathing room between a setting's title and its subtitle. */
internal val SettingSubtitleGap = 4.dp

internal typealias SegmentedSectionItem = @Composable (Int, Int) -> Unit

@Composable
internal fun SettingsSection(
    title: String,
    segmented: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    Column {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium.copy(
                fontWeight = FontWeight.Bold,
                letterSpacing = 0.5.sp
            ),
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(
                start = MarkorTheme.spacing.medium,
                bottom = MarkorTheme.spacing.medium
            )
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(
                if (segmented) ListItemDefaults.SegmentedGap else 0.dp
            )
        ) {
            content()
        }
    }
}

@Composable
internal fun SegmentedSettingsSection(
    title: String,
    items: List<SegmentedSectionItem>
) {
    SettingsSection(title = title, segmented = true) {
        items.forEachIndexed { index, item ->
            item(index, items.size)
        }
    }
}

@Composable
internal fun segmentedItemColors(): ListItemColors =
    ListItemDefaults.segmentedColors(
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        selectedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
    )

@Composable
internal fun segmentedShapes(index: Int, itemCount: Int): ListItemShapes =
    ListItemDefaults.segmentedShapes(index = index, count = itemCount)

@Composable
internal fun SegmentedSettingSurface(
    index: Int,
    itemCount: Int,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val shape = segmentedShapes(index = index, itemCount = itemCount).shape

    if (onClick != null) {
        Surface(
            onClick = onClick,
            shape = shape,
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            content()
        }
    } else {
        Surface(
            shape = shape,
            color = MaterialTheme.colorScheme.surfaceContainer,
            tonalElevation = 0.dp,
            shadowElevation = 0.dp,
            modifier = Modifier.fillMaxWidth()
        ) {
            content()
        }
    }
}

@Composable
internal fun SwitchSettingItem(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    index: Int,
    itemCount: Int
) {
    val hapticHelper = rememberHapticHelper()
    val onToggle: (Boolean) -> Unit = {
        hapticHelper.performLightClick()
        onCheckedChange(it)
    }

    SegmentedListItem(
        checked = checked,
        onCheckedChange = onToggle,
        shapes = segmentedShapes(index = index, itemCount = itemCount),
        colors = segmentedItemColors(),
        supportingContent = {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = SettingSubtitleGap)
            )
        },
        trailingContent = {
            Switch(
                checked = checked,
                onCheckedChange = null,
                colors = SwitchDefaults.colors(
                    checkedThumbColor = MaterialTheme.colorScheme.onPrimary,
                    checkedTrackColor = MaterialTheme.colorScheme.primary
                )
            )
        },
        content = {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium)
            )
        }
    )
}

@Composable
internal fun ClickableSettingItem(
    title: String,
    subtitle: String,
    onClick: () -> Unit,
    index: Int,
    itemCount: Int
) {
    SegmentedListItem(
        onClick = onClick,
        shapes = segmentedShapes(index = index, itemCount = itemCount),
        colors = segmentedItemColors(),
        supportingContent = {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = SettingSubtitleGap)
            )
        },
        content = {
            Text(
                title,
                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium)
            )
        }
    )
}

@Composable
internal fun FontSizeSettingItem(
    value: Int,
    onValueChange: (Float) -> Unit,
    index: Int,
    itemCount: Int
) {
    SegmentedSettingSurface(index = index, itemCount = itemCount) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(Res.string.font_size),
                    style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "${value}sp",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Slider(
                value = value.toFloat(),
                onValueChange = onValueChange,
                valueRange = 12f..24f,
                steps = 5,
                colors = SliderDefaults.colors(
                    thumbColor = MaterialTheme.colorScheme.primary,
                    activeTrackColor = MaterialTheme.colorScheme.primary
                )
            )
        }
    }
}
