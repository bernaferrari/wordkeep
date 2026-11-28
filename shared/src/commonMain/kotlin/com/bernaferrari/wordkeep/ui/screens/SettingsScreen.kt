package com.bernaferrari.wordkeep.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsBottomHeight
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bernaferrari.wordkeep.ui.components.BackHandler
import com.bernaferrari.wordkeep.ui.components.RenameDialog
import com.bernaferrari.wordkeep.ui.components.supportsSharedStorageMode
import com.bernaferrari.wordkeep.ui.icons.MaterialSymbols
import com.bernaferrari.wordkeep.ui.screens.settings.AboutCard
import com.bernaferrari.wordkeep.ui.screens.settings.ClickableSettingItem
import com.bernaferrari.wordkeep.ui.screens.settings.FontSizeSettingItem
import com.bernaferrari.wordkeep.ui.screens.settings.PROJECT_REPOSITORY_URL
import com.bernaferrari.wordkeep.ui.screens.settings.PrivateStorageInfoDialog
import com.bernaferrari.wordkeep.ui.screens.settings.SegmentedSectionItem
import com.bernaferrari.wordkeep.ui.screens.settings.SegmentedSettingsSection
import com.bernaferrari.wordkeep.ui.screens.settings.SettingsSection
import com.bernaferrari.wordkeep.ui.screens.settings.StorageModeSettingItem
import com.bernaferrari.wordkeep.ui.screens.settings.SwitchSettingItem
import com.bernaferrari.wordkeep.ui.screens.settings.ThemeColorSettingItem
import com.bernaferrari.wordkeep.ui.screens.settings.ThemeModeSettingItem
import com.bernaferrari.wordkeep.ui.theme.MarkorTheme
import com.bernaferrari.wordkeep.ui.viewmodel.SettingsViewModel
import markor.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun SettingsScreen(
    onNavigateBack: () -> Unit,
    showTopBar: Boolean = true,
    viewModel: SettingsViewModel = koinViewModel()
) {
    val showLineNumbers by viewModel.showLineNumbers.collectAsState()
    val wordWrap by viewModel.wordWrap.collectAsState()
    val autoFormat by viewModel.autoFormat.collectAsState()
    val editorFontSize by viewModel.editorFontSize.collectAsState()
    val themeMode by viewModel.themeMode.collectAsState()
    val themePalette by viewModel.themePalette.collectAsState()

    val notebookDirectory by viewModel.notebookDirectory.collectAsState()
    val isExternalStorageEnabled by viewModel.isExternalStorageEnabled.collectAsState()
    val supportsSharedStorage = remember { supportsSharedStorageMode() }

    LaunchedEffect(supportsSharedStorage, isExternalStorageEnabled) {
        if (!supportsSharedStorage && isExternalStorageEnabled) {
            viewModel.switchStorageMode(useSharedStorage = false)
        }
    }

    BackHandler(onBack = onNavigateBack)

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            if (showTopBar) {
                TopAppBar(
                    title = {
                        Text(
                            text = stringResource(Res.string.settings),
                            style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                        )
                    },
                    navigationIcon = {
                        IconButton(onClick = onNavigateBack) {
                            Icon(
                                imageVector = MaterialSymbols.AutoMirrored.Filled.ArrowBack,
                                contentDescription = stringResource(Res.string.back)
                            )
                        }
                    }
                )
            }
        }
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding)
                .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                .verticalScroll(rememberScrollState())
                .padding(
                    start = MarkorTheme.spacing.large,
                    end = MarkorTheme.spacing.large,
                    top = MarkorTheme.spacing.large
                ),
            verticalArrangement = Arrangement.spacedBy(MarkorTheme.spacing.medium)
        ) {
            SettingsSection(title = stringResource(Res.string.appearance)) {
                ThemeModeSettingItem(
                    selectedMode = themeMode,
                    onSelectMode = viewModel::setThemeMode
                )
                Spacer(modifier = Modifier.height(4.dp))
                ThemeColorSettingItem(
                    selectedPalette = themePalette,
                    onSelectPalette = viewModel::setThemePalette
                )
            }

            // Editor Section
            val editorItems = listOf<SegmentedSectionItem>(
                { index, itemCount ->
                    SwitchSettingItem(
                        title = stringResource(Res.string.line_numbers),
                        subtitle = stringResource(Res.string.display_line_numbers),
                        checked = showLineNumbers,
                        onCheckedChange = { viewModel.setShowLineNumbers(it) },
                        index = index,
                        itemCount = itemCount
                    )
                },
                { index, itemCount ->
                    SwitchSettingItem(
                        title = stringResource(Res.string.word_wrap),
                        subtitle = stringResource(Res.string.wrap_text_to_fit_screen),
                        checked = wordWrap,
                        onCheckedChange = { viewModel.setWordWrap(it) },
                        index = index,
                        itemCount = itemCount
                    )
                },
                { index, itemCount ->
                    SwitchSettingItem(
                        title = stringResource(Res.string.auto_format),
                        subtitle = stringResource(Res.string.format_while_typing),
                        checked = autoFormat,
                        onCheckedChange = { viewModel.setAutoFormat(it) },
                        index = index,
                        itemCount = itemCount
                    )
                },
                { index, itemCount ->
                    FontSizeSettingItem(
                        value = editorFontSize,
                        onValueChange = { viewModel.setEditorFontSize(it.toInt()) },
                        index = index,
                        itemCount = itemCount
                    )
                }
            )
            SegmentedSettingsSection(
                title = stringResource(Res.string.editor),
                items = editorItems
            )
            Spacer(modifier = Modifier.height(MarkorTheme.spacing.small))

            // Storage Section
            var editingStorageKey by remember { mutableStateOf<String?>(null) }
            var currentStorageValue by remember { mutableStateOf("") }
            var showStorageInfoDialog by remember { mutableStateOf(false) }
            val uriHandler = LocalUriHandler.current

            if (editingStorageKey != null) {
                RenameDialog(
                    currentName = currentStorageValue,
                    onDismiss = { editingStorageKey = null },
                    onConfirm = { newValue ->
                        when (editingStorageKey) {
                            "notebook" -> viewModel.setNotebookDirectory(newValue)
                        }
                        editingStorageKey = null
                    }
                )
            }

            if (showStorageInfoDialog) {
                PrivateStorageInfoDialog(onDismiss = { showStorageInfoDialog = false })
            }

            val storageItems = listOf<SegmentedSectionItem>(
                { index, itemCount ->
                    if (supportsSharedStorage) {
                        StorageModeSettingItem(
                            isExternalStorageEnabled = isExternalStorageEnabled,
                            onSwitchMode = { viewModel.switchStorageMode(it) },
                            index = index,
                            itemCount = itemCount
                        )
                    } else {
                        // Only one mode exists here, so the row explains it instead of offering a choice.
                        ClickableSettingItem(
                            title = stringResource(Res.string.storage_mode),
                            subtitle = stringResource(Res.string.private_storage),
                            onClick = { showStorageInfoDialog = true },
                            index = index,
                            itemCount = itemCount
                        )
                    }
                },
                { index, itemCount ->
                    ClickableSettingItem(
                        title = stringResource(Res.string.notebook_directory),
                        subtitle = notebookDirectory.ifEmpty { stringResource(Res.string.default_documents_markor) },
                        onClick = {
                            editingStorageKey = "notebook"
                            currentStorageValue = notebookDirectory
                        },
                        index = index,
                        itemCount = itemCount
                    )
                }
            )
            SegmentedSettingsSection(
                title = stringResource(Res.string.storage),
                items = storageItems
            )
            Spacer(modifier = Modifier.height(MarkorTheme.spacing.small))

            // About Section
            SettingsSection(title = stringResource(Res.string.about)) {
                AboutCard(
                    onOpenRepository = { uriHandler.openUri(PROJECT_REPOSITORY_URL) },
                    onOpenPrivacyPolicy = { uriHandler.openUri("$PROJECT_REPOSITORY_URL/blob/main/PRIVACY.md") },
                )
            }

            // Keep final items above gesture/navigation area while preserving edge-to-edge.
            Spacer(modifier = Modifier.height(MarkorTheme.spacing.small))
            Spacer(modifier = Modifier.windowInsetsBottomHeight(WindowInsets.navigationBars))
        }
    }
}
