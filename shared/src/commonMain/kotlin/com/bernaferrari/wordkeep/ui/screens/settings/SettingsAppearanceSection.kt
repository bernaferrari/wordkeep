package com.bernaferrari.wordkeep.ui.screens.settings

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.bernaferrari.wordkeep.ui.components.rememberHapticHelper
import com.bernaferrari.wordkeep.ui.icons.MaterialSymbols
import com.bernaferrari.wordkeep.ui.theme.ThemePaletteOption
import com.bernaferrari.wordkeep.ui.theme.dynamicColorScheme
import com.bernaferrari.wordkeep.ui.theme.resolveThemePalette
import com.bernaferrari.wordkeep.ui.theme.themeSwatchOptions
import com.bernaferrari.wordkeep.ui.viewmodel.ThemeModeOption
import markor.shared.generated.resources.Res
import markor.shared.generated.resources.amber
import markor.shared.generated.resources.auto
import markor.shared.generated.resources.blue
import markor.shared.generated.resources.cyan
import markor.shared.generated.resources.dark
import markor.shared.generated.resources.dynamic
import markor.shared.generated.resources.green
import markor.shared.generated.resources.indigo
import markor.shared.generated.resources.light
import markor.shared.generated.resources.lime
import markor.shared.generated.resources.orange
import markor.shared.generated.resources.pink
import markor.shared.generated.resources.purple
import markor.shared.generated.resources.red
import markor.shared.generated.resources.teal
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

@Composable
internal fun ThemeModeSettingItem(
    selectedMode: ThemeModeOption,
    onSelectMode: (ThemeModeOption) -> Unit
) {
    val hapticHelper = rememberHapticHelper()

    val modeOptions = listOf(
        Triple(ThemeModeOption.AUTO, Res.string.auto, MaterialSymbols.Filled.BrightnessAuto),
        Triple(ThemeModeOption.LIGHT, Res.string.light, MaterialSymbols.Filled.LightMode),
        Triple(ThemeModeOption.DARK, Res.string.dark, MaterialSymbols.Filled.DarkMode)
    )

    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 0.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement =
                Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            modeOptions.forEachIndexed { modeIndex, (mode, label, icon) ->
                ToggleButton(
                    checked = mode == selectedMode,
                    onCheckedChange = { isChecked ->
                        if (isChecked && mode != selectedMode) {
                            hapticHelper.performLightClick()
                            onSelectMode(mode)
                        }
                    },
                    shapes = when (modeIndex) {
                        0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                        modeOptions.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                    },
                    // The family standard: the chosen mode solid in primary with a check, the others raised off the card.
                    colors = ToggleButtonDefaults.colors(
                        checkedContainerColor = MaterialTheme.colorScheme.primary,
                        checkedContentColor = MaterialTheme.colorScheme.onPrimary,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                        contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Icon(
                        imageVector = if (mode == selectedMode) MaterialSymbols.Filled.Check else icon,
                        contentDescription = null,
                        modifier = Modifier.size(ToggleButtonDefaults.IconSize),
                    )
                    Spacer(modifier = Modifier.size(ToggleButtonDefaults.IconSpacing))
                    Text(
                        text = stringResource(label),
                        style = MaterialTheme.typography.labelLarge,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ThemeColorSettingItem(
    selectedPalette: ThemePaletteOption,
    onSelectPalette: (ThemePaletteOption) -> Unit,
) {
    val hapticHelper = rememberHapticHelper()

    val displayPalette = resolveThemePalette(selectedPalette)
    val dynamicColor = dynamicColorScheme(isSystemInDarkTheme())?.primary
        ?: MaterialTheme.colorScheme.primary

    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 0.dp)) {
        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(0.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(0.dp)
        ) {
            themeSwatchOptions().forEach { choice ->
                ThemeSwatch(
                    theme = choice.token,
                    seedColor = choice.seedColor,
                    isDynamic = choice == ThemePaletteOption.DYNAMIC,
                    isSelected = displayPalette == choice,
                    isEnabled = true,
                    dynamicColor = if (choice == ThemePaletteOption.DYNAMIC) dynamicColor else MaterialTheme.colorScheme.primary,
                    onClick = {
                        if (selectedPalette != choice) {
                            hapticHelper.performLightClick()
                            onSelectPalette(choice)
                        }
                    },
                    contentDescription = stringResource(
                        when (choice) {
                            ThemePaletteOption.DYNAMIC -> Res.string.dynamic
                            ThemePaletteOption.BLUE -> Res.string.blue
                            ThemePaletteOption.RED -> Res.string.red
                            ThemePaletteOption.ORANGE -> Res.string.orange
                            ThemePaletteOption.PURPLE -> Res.string.purple
                            ThemePaletteOption.AMBER -> Res.string.amber
                            ThemePaletteOption.GREEN -> Res.string.green
                            ThemePaletteOption.TEAL -> Res.string.teal
                            ThemePaletteOption.CYAN -> Res.string.cyan
                            ThemePaletteOption.PINK -> Res.string.pink
                            ThemePaletteOption.INDIGO -> Res.string.indigo
                            ThemePaletteOption.LIME -> Res.string.lime
                        }
                    )
                )
            }
        }
    }
}

@Composable
private fun ThemeSwatch(
    theme: String,
    seedColor: Color?,
    isDynamic: Boolean,
    isSelected: Boolean,
    isEnabled: Boolean,
    dynamicColor: Color,
    contentDescription: String,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val baseColor = seedColor ?: dynamicColor
    val displayColor = if (isEnabled) baseColor else baseColor.copy(alpha = 0.42f)
    val tokenSize = 50.dp
    val glowSize = 56.dp
    val orbSize = 40.dp

    val orbCornerFraction by animateFloatAsState(
        targetValue = if (isSelected) 0.5f else 0.26f,
        animationSpec = spring(dampingRatio = 0.7f, stiffness = 520f),
        label = "orbCorner_$theme"
    )
    val orbShape = RoundedCornerShape(percent = (orbCornerFraction * 100).roundToInt())

    val orbScale by animateFloatAsState(
        targetValue = if (isSelected) 1.02f else 0.86f,
        animationSpec = spring(dampingRatio = 0.56f, stiffness = 600f),
        label = "orbScale_$theme"
    )
    val orbRotation by animateFloatAsState(
        targetValue = if (isSelected) 8f else 0f,
        animationSpec = spring(dampingRatio = 0.66f, stiffness = 420f),
        label = "orbRotation_$theme"
    )
    val glowAlpha by animateFloatAsState(
        targetValue = if (isSelected) 1f else 0f,
        animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing),
        label = "glow_$theme"
    )
    val iconAlpha by animateFloatAsState(
        targetValue = if (isSelected || isDynamic) 1f else 0f,
        animationSpec = tween(durationMillis = 180, easing = FastOutSlowInEasing),
        label = "icon_$theme"
    )
    val overallAlpha = if (isEnabled) 1f else 0.52f

    Box(
        modifier = Modifier
            .size(tokenSize)
            .graphicsLayer { alpha = overallAlpha }
            .clickable(
                enabled = isEnabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
            .semantics {
                role = Role.RadioButton
                this.contentDescription = contentDescription
            },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(glowSize)
                .graphicsLayer {
                    alpha = glowAlpha
                }
                .drawBehind {
                    drawCircle(
                        color = displayColor.copy(alpha = 0.44f),
                        radius = size.minDimension * 0.5f
                    )
                }
        )

        Box(
            modifier = Modifier
                .size(orbSize)
                .graphicsLayer {
                    scaleX = orbScale
                    scaleY = orbScale
                    rotationZ = orbRotation
                }
                .clip(orbShape)
                .background(displayColor),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        brush = Brush.linearGradient(
                            colors = listOf(Color.White.copy(alpha = 0.28f), Color.Transparent),
                            start = Offset.Zero,
                            end = Offset(60f, 60f),
                        ),
                    ),
            )

            if (isSelected || isDynamic) {
                Icon(
                    contentDescription = null,
                    modifier = Modifier
                        .size(if (isSelected) 18.dp else 16.dp)
                        .graphicsLayer {
                            alpha = iconAlpha
                            rotationZ = -orbRotation
                        },
                    imageVector = when {
                        isSelected -> MaterialSymbols.Filled.Check
                        isDynamic -> MaterialSymbols.Filled.Palette
                        else -> MaterialSymbols.Filled.Check
                    },
                    tint = Color.White.copy(alpha = 1f),
                )
            }
        }
    }
}
