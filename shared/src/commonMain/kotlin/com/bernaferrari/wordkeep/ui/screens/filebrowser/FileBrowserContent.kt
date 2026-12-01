package com.bernaferrari.wordkeep.ui.screens.filebrowser

import markor.shared.generated.resources.empty_trash
import com.bernaferrari.wordkeep.ui.components.EmptyTrashDialog
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material3.SplitButtonLayout
import androidx.compose.material3.SplitButtonDefaults
import com.bernaferrari.wordkeep.ui.icons.MaterialSymbols

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bernaferrari.wordkeep.domain.repository.FileInfo
import com.bernaferrari.wordkeep.domain.repository.IAssetRepository
import com.bernaferrari.wordkeep.ui.components.AssetManagerSheet
import com.bernaferrari.wordkeep.ui.components.BackHandler
import com.bernaferrari.wordkeep.ui.components.CreateFolderDialog
import com.bernaferrari.wordkeep.ui.components.DeleteDialog
import com.bernaferrari.wordkeep.ui.components.EmptyState
import com.bernaferrari.wordkeep.ui.components.FileActionSheet
import com.bernaferrari.wordkeep.ui.components.FileGridItem
import com.bernaferrari.wordkeep.ui.components.FilePropertiesDialog
import com.bernaferrari.wordkeep.ui.components.HapticHelper
import com.bernaferrari.wordkeep.ui.components.LabelsDialog
import com.bernaferrari.wordkeep.ui.components.RenameDialog
import com.bernaferrari.wordkeep.ui.components.ShareDialog
import com.bernaferrari.wordkeep.ui.components.SharedElementContainer
import com.bernaferrari.wordkeep.ui.components.SharedTransitionKeys
import com.bernaferrari.wordkeep.ui.components.SwipeableFileCard
import com.bernaferrari.wordkeep.ui.components.rememberHapticHelper
import com.bernaferrari.wordkeep.ui.components.renderGridMarkdown
import com.bernaferrari.wordkeep.ui.components.resolveMarkdownColorPalette
import com.bernaferrari.wordkeep.ui.components.resolveNoteSurfaceColor
import com.bernaferrari.wordkeep.ui.screens.filebrowser.BACK_ROW_RESHOW_DELAY_MS
import com.bernaferrari.wordkeep.ui.screens.filebrowser.EmptyListState
import com.bernaferrari.wordkeep.ui.screens.filebrowser.FileItem
import com.bernaferrari.wordkeep.ui.viewmodel.FileBrowserViewModel
import com.bernaferrari.wordkeep.ui.viewmodel.FileFilterMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import markor.shared.generated.resources.Res
import markor.shared.generated.resources.back_to_with_arg
import markor.shared.generated.resources.archive_is_empty
import markor.shared.generated.resources.archive_is_empty_description
import markor.shared.generated.resources.create_new
import markor.shared.generated.resources.delete_permanently
import markor.shared.generated.resources.favorite
import markor.shared.generated.resources.folder
import markor.shared.generated.resources.more
import markor.shared.generated.resources.more_create_options
import markor.shared.generated.resources.new_folder
import markor.shared.generated.resources.new_note
import markor.shared.generated.resources.no_favorites_yet
import markor.shared.generated.resources.no_favorites_yet_description
import markor.shared.generated.resources.notebook_is_empty
import markor.shared.generated.resources.notebook_is_empty_description
import markor.shared.generated.resources.restore
import markor.shared.generated.resources.trash_is_empty
import markor.shared.generated.resources.trash_is_empty_description
import okio.FileSystem
import okio.Path
import okio.Path.Companion.toPath
import com.bernaferrari.wordkeep.util.platformFileSystem
import org.jetbrains.compose.resources.stringResource
import org.koin.compose.koinInject
import org.koin.compose.viewmodel.koinViewModel

@Composable
fun FileBrowserContent(
    initialPath: String?,
    onNavigateToEditor: (String, Boolean) -> Unit,
    onNavigateBack: () -> Unit,
    viewModel: FileBrowserViewModel = koinViewModel(),
    isGridView: Boolean,
    /** Adaptive staggered grid min width (dp). Wider on large screens. */
    gridMinCellWidthDp: Int = 150,
    modifier: Modifier = Modifier
) {
    var currentPath by rememberSaveable { mutableStateOf<String?>(null) }
    var rootPath by rememberSaveable { mutableStateOf<String?>(null) }
    fun normalizePath(path: String?): String? = path?.trimEnd('/')?.ifEmpty { "/" }
    val files by viewModel.files.collectAsState()
    val selectedFiles by viewModel.selectedFiles.collectAsState()
    val isSelectionMode by viewModel.isSelectionMode.collectAsState()
    val favorites by viewModel.favorites.collectAsState()
    val filterMode by viewModel.filterMode.collectAsState()
    val noteMetadataByPath by viewModel.noteMetadataByPath.collectAsState()
    val hasLoadedFiles by viewModel.hasLoadedFiles.collectAsState()
    val hasLoadedTrash by viewModel.hasLoadedTrash.collectAsState()
    var isLoading by remember { mutableStateOf(false) }
    // Before the list for the current mode has loaded once, an empty list is not "no notes".
    val isAwaitingFirstLoad =
        if (filterMode == FileFilterMode.TRASH) !hasLoadedTrash else !hasLoadedFiles
    var isNavigatingUp by remember { mutableStateOf(false) }
    val haptic = rememberHapticHelper()

    // Dialog & Sheet States
    var selectedFileForAction by remember { mutableStateOf<FileInfo?>(null) }
    var showFileActionSheet by remember { mutableStateOf(false) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }
    var showCreateFolderDialog by remember { mutableStateOf(false) }
    var showLabelsDialog by remember { mutableStateOf(false) }
    var labelsInitial by remember { mutableStateOf<List<String>>(emptyList()) }
    var showAssetManager by remember { mutableStateOf(false) }
    var showShareDialog by remember { mutableStateOf(false) }
    var showPropertiesDialog by remember { mutableStateOf(false) }

    // Asset manager - loaded async to avoid blocking
    val assetManager: IAssetRepository = koinInject()
    // Both the assets flag and the content belong to exactly one path — a stale result
    // for a different file must never drive destructive or sharing UI.
    var hasAssetsForPath by remember { mutableStateOf<Pair<Path, Boolean>?>(null) }
    // Null content means the read failed, in which case the (destructive) asset manager
    // must stay unavailable while non-destructive actions like sharing remain usable.
    var loadedContent by remember { mutableStateOf<Pair<Path, String?>?>(null) }

    // Load file content and check for assets async
    LaunchedEffect(selectedFileForAction) {
        if (selectedFileForAction != null && !selectedFileForAction!!.isDirectory) {
            val path = selectedFileForAction!!.path
            val (assetsPresent, content) = withContext(Dispatchers.Default) {
                val assets = try {
                    assetManager.hasAssetsFolder(path)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    false
                }
                val text = try {
                    platformFileSystem.read(path) { readUtf8() }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
                assets to text
            }
            hasAssetsForPath = path to assetsPresent
            loadedContent = path to content
        } else {
            hasAssetsForPath = null
            loadedContent = null
        }
    }
    val hasAssets = hasAssetsForPath?.takeIf { it.first == selectedFileForAction?.path }?.second == true

    if (showCreateFolderDialog) {
        CreateFolderDialog(
            onDismiss = { showCreateFolderDialog = false },
            onConfirm = { name ->
                val path = currentPath?.toPath()
                if (path != null) {
                    viewModel.createNewFolder(path, name)
                }
                showCreateFolderDialog = false
            }
        )
    }

    if (showRenameDialog && selectedFileForAction != null) {
        RenameDialog(
            currentName = selectedFileForAction!!.name,
            onDismiss = {
                showRenameDialog = false
                selectedFileForAction = null
            },
            onConfirm = { newName: String ->
                viewModel.renameFile(selectedFileForAction!!.path, newName)
                showRenameDialog = false
                selectedFileForAction = null
            }
        )
    }

    if (showDeleteDialog && selectedFileForAction != null) {
        DeleteDialog(
            count = 1,
            onDismiss = {
                showDeleteDialog = false
                selectedFileForAction = null
            },
            onConfirm = {
                viewModel.deleteFile(selectedFileForAction!!.path)
                showDeleteDialog = false
                selectedFileForAction = null
            }
        )
    }

    if (showLabelsDialog && selectedFileForAction != null) {
        LabelsDialog(
            initialLabels = labelsInitial,
            onDismiss = {
                showLabelsDialog = false
                selectedFileForAction = null
            },
            onConfirm = { labels ->
                viewModel.setLabels(selectedFileForAction!!.path.toString(), labels)
                showLabelsDialog = false
                selectedFileForAction = null
            }
        )
    }

    val actionFile = selectedFileForAction
    if (actionFile != null && showFileActionSheet) {
        FileActionSheet(
            file = actionFile,
            isPinned = noteMetadataByPath[actionFile.path.toString()]?.pinned == true,
            isFavorite = favorites.contains(actionFile.path.toString()),
            hasAssets = hasAssets,
            onDismiss = {
                showFileActionSheet = false
                selectedFileForAction = null
            },
            onRename = {
                showFileActionSheet = false
                showRenameDialog = true
            },
            onDelete = {
                showFileActionSheet = false
                showDeleteDialog = true
            },
            onShare = {
                showFileActionSheet = false
                showShareDialog = true
            },
            onInfo = {
                showFileActionSheet = false
                showPropertiesDialog = true
            },
            onTogglePin = {
                viewModel.togglePin(actionFile.path)
                showFileActionSheet = false
                selectedFileForAction = null
            },
            onToggleFavorite = {
                viewModel.toggleFavorite(actionFile.path.toString())
                showFileActionSheet = false
                selectedFileForAction = null
            },
            onEditLabels = {
                labelsInitial =
                    noteMetadataByPath[actionFile.path.toString()]?.labels?.map { it.name }
                        ?: emptyList()
                showFileActionSheet = false
                showLabelsDialog = true
            },
            onManageAssets = if (loadedContent?.first == actionFile.path && loadedContent?.second != null) {
                {
                    showFileActionSheet = false
                    showAssetManager = true
                }
            } else {
                null
            }
        )
    }

    if (showPropertiesDialog && selectedFileForAction != null) {
        FilePropertiesDialog(
            file = selectedFileForAction!!,
            onDismiss = {
                showPropertiesDialog = false
                selectedFileForAction = null
            },
        )
    }

    // Share Dialog
    if (showShareDialog && selectedFileForAction != null) {
        ShareDialog(
            filePath = selectedFileForAction!!.path,
            hasAssets = hasAssets,
            assetManager = assetManager,
            onDismiss = {
                showShareDialog = false
                selectedFileForAction = null
            }
        )
    }

    // Asset Manager Sheet - only with content successfully read for THIS file;
    // a failed or stale read must never drive destructive asset classification.
    val sheetFile = selectedFileForAction
    val sheetContent = loadedContent?.takeIf { it.first == sheetFile?.path }?.second
    if (showAssetManager && sheetFile != null && sheetContent != null) {
        AssetManagerSheet(
            filePath = sheetFile.path,
            content = sheetContent,
            assetManager = assetManager,
            onDismiss = {
                showAssetManager = false
                selectedFileForAction = null
            },
            onAssetsDeleted = {
                // Could refresh UI if needed
            }
        )
    }

    LaunchedEffect(currentPath) {
        isLoading = true
        val loadedPath = viewModel.loadFiles(currentPath)
        val normalizedCurrent = normalizePath(currentPath)
        val normalizedLoaded = normalizePath(loadedPath)

        // Keep local path state in sync with repository-resolved path
        // (e.g. migration from stale "/Notebook" subpaths).
        if (normalizedCurrent != normalizedLoaded) {
            if (normalizePath(rootPath) == normalizedCurrent || rootPath == null) {
                rootPath = loadedPath
            }
            currentPath = loadedPath
            isLoading = false
            return@LaunchedEffect
        }
        if (rootPath == null) {
            rootPath = loadedPath
        }
        isLoading = false
        if (isNavigatingUp) {
            delay(BACK_ROW_RESHOW_DELAY_MS)
            isNavigatingUp = false
        }
    }

    LaunchedEffect(initialPath) {
        val normalizedInitial = normalizePath(initialPath) ?: return@LaunchedEffect
        val normalizedRoot = normalizePath(rootPath)

        // Handle external root changes (e.g. user switched storage mode in Settings).
        if (normalizedRoot != null && normalizedInitial != normalizedRoot) {
            currentPath = normalizedInitial
            rootPath = normalizedInitial
        }
    }

    // View Mode State passed from parent
    val displayedFiles by viewModel.filteredFiles.collectAsState()
    var cachedDisplayedFiles by remember { mutableStateOf<List<FileInfo>>(emptyList()) }
    LaunchedEffect(displayedFiles) {
        if (displayedFiles.isNotEmpty()) {
            cachedDisplayedFiles = displayedFiles
        }
    }
    val loadedFiles =
        if (displayedFiles.isEmpty() && isLoading && cachedDisplayedFiles.isNotEmpty()) {
            cachedDisplayedFiles
        } else {
            displayedFiles
        }

    val showNoteGrid = isGridView && filterMode != FileFilterMode.TRASH
    val (gridFolders, gridNotes) = remember(loadedFiles, showNoteGrid) {
        if (showNoteGrid) loadedFiles.partition { it.isDirectory } else emptyList<FileInfo>() to emptyList()
    }
    val visibleFiles = remember(loadedFiles, gridFolders, gridNotes, showNoteGrid) {
        if (showNoteGrid) gridFolders + gridNotes else loadedFiles
    }
    val reserveNewNoteSpace = !isSelectionMode && filterMode != FileFilterMode.TRASH

    fun openGridFile(file: FileInfo) {
        if (isSelectionMode) {
            viewModel.toggleSelection(file.path)
        } else if (file.isDirectory) {
            currentPath = file.path.toString()
        } else {
            viewModel.recordFileAccess(file.path.toString())
            onNavigateToEditor(file.path.toString(), false)
        }
    }

    // Keyboard navigation state
    var keyboardSelectedIndex by remember(showNoteGrid, currentPath, filterMode) { mutableStateOf(-1) }

    val canNavigateToParent = remember(currentPath, rootPath) {
        val current = normalizePath(currentPath)
        val root = normalizePath(rootPath)
        current != null && root != null && current != root
    }

    val parentDirectoryLabel = remember(currentPath) {
        runCatching {
            normalizePath(currentPath)
                ?.toPath()
                ?.parent
                ?.name
                ?.ifBlank { "Notebook" }
                ?: "Notebook"
        }.getOrDefault("Notebook")
    }
    var displayedParentDirectoryLabel by remember { mutableStateOf(parentDirectoryLabel) }
    LaunchedEffect(parentDirectoryLabel, isNavigatingUp) {
        if (!isNavigatingUp) {
            displayedParentDirectoryLabel = parentDirectoryLabel
        }
    }

    fun navigateToParentDirectory() {
        val current = normalizePath(currentPath) ?: return
        isNavigatingUp = true
        val root = normalizePath(rootPath)
        val parent = runCatching {
            current.toPath().parent?.toString()?.trimEnd('/')
        }.getOrNull()

        when {
            parent.isNullOrEmpty() -> {
                if (root != null) currentPath = root else onNavigateBack()
            }

            root == null -> currentPath = parent
            root == "/" -> if (parent.startsWith("/")) currentPath = parent else currentPath = root
            parent == root || parent.startsWith("$root/") -> currentPath = parent
            else -> currentPath = root
        }
    }

    BackHandler(enabled = canNavigateToParent) {
        navigateToParentDirectory()
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .onPreviewKeyEvent { event ->

                when {
                    // Arrow Down
                    event.key == Key.DirectionDown && event.type == KeyEventType.KeyDown -> {
                        keyboardSelectedIndex = if (keyboardSelectedIndex < visibleFiles.size - 1) {
                            haptic.performLightClick()
                            keyboardSelectedIndex + 1
                        } else keyboardSelectedIndex
                        true
                    }
                    // Arrow Up
                    event.key == Key.DirectionUp && event.type == KeyEventType.KeyDown -> {
                        keyboardSelectedIndex = if (keyboardSelectedIndex > 0) {
                            haptic.performLightClick()
                            keyboardSelectedIndex - 1
                        } else keyboardSelectedIndex
                        true
                    }
                    // Enter to open file
                    event.key == Key.Enter && event.type == KeyEventType.KeyDown -> {
                        if (keyboardSelectedIndex in visibleFiles.indices) {
                            val file = visibleFiles[keyboardSelectedIndex]
                            if (filterMode == FileFilterMode.TRASH) {
                                viewModel.restoreFile(file.path)
                            } else if (file.isDirectory) {
                                currentPath = file.path.toString()
                            } else {
                                viewModel.recordFileAccess(file.path.toString())
                                onNavigateToEditor(file.path.toString(), false)
                            }
                        }
                        true
                    }
                    // Escape to deselect
                    event.key == Key.Escape && event.type == KeyEventType.KeyDown -> {
                        keyboardSelectedIndex = -1
                        viewModel.clearSelection()
                        true
                    }
                    // Ctrl+A to select all
                    event.isCtrlPressed && event.key == Key.A && event.type == KeyEventType.KeyDown -> {
                        viewModel.selectAll()
                        haptic.performSuccess()
                        true
                    }

                    else -> false
                }
            }
    ) {
        Column(
            modifier = Modifier.fillMaxSize().then(
                if (reserveNewNoteSpace) {
                    Modifier.navigationBarsPadding()
                        .padding(bottom = ButtonDefaults.MediumContainerHeight + 40.dp)
                } else Modifier,
            ),
        ) {
            // M3 Standard: LinearProgressIndicator
            AnimatedVisibility(
                visible = isLoading || isAwaitingFirstLoad,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                )
            }

            AnimatedVisibility(
                visible = canNavigateToParent && filterMode != FileFilterMode.TRASH && !isNavigatingUp,
                enter = fadeIn() + expandVertically(),
                exit = fadeOut() + shrinkVertically()
            ) {
                val backRowShape = MaterialTheme.shapes.large
                val backRowInteraction = remember { MutableInteractionSource() }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                    shape = backRowShape,
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(backRowShape)
                            .clickable(
                                interactionSource = backRowInteraction,
                                indication = ripple()
                            ) {
                                haptic.performLightClick()
                                navigateToParentDirectory()
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = MaterialSymbols.AutoMirrored.Filled.ArrowBack,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = stringResource(
                                Res.string.back_to_with_arg,
                                displayedParentDirectoryLabel
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
            }

            // Filtered files based on current mode - use displayedFiles from parent scope
            val trashFiles by viewModel.trashFiles.collectAsState()

            if ((isLoading || isAwaitingFirstLoad) && visibleFiles.isEmpty()) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    // Content is empty during loading (indicator at top)
                }
            } else if (visibleFiles.isEmpty()) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom))
                ) {
                    when {
                        filterMode == FileFilterMode.FAVORITES && files.isNotEmpty() -> {
                            EmptyState(
                                title = stringResource(Res.string.no_favorites_yet),
                                subtitle = stringResource(Res.string.no_favorites_yet_description),
                                icon = MaterialSymbols.Outlined.Star
                            )
                        }

                        filterMode == FileFilterMode.TRASH && trashFiles.isEmpty() -> {
                            EmptyState(
                                title = stringResource(Res.string.trash_is_empty),
                                subtitle = stringResource(Res.string.trash_is_empty_description),
                                icon = MaterialSymbols.Filled.Delete
                            )
                        }

                        filterMode == FileFilterMode.ARCHIVE -> {
                            EmptyState(
                                title = stringResource(Res.string.archive_is_empty),
                                subtitle = stringResource(Res.string.archive_is_empty_description),
                                icon = MaterialSymbols.Outlined.Archive,
                            )
                        }

                        else -> {
                            EmptyListState()
                        }
                    }
                }
            } else {
                if (showNoteGrid) {
                    LazyVerticalStaggeredGrid(
                        columns = StaggeredGridCells.Adaptive(gridMinCellWidthDp.dp),
                        contentPadding = PaddingValues(
                            top = 16.dp,
                            start = 16.dp,
                            end = 16.dp,
                            bottom = 16.dp
                        ),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalItemSpacing = 12.dp,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        if (gridFolders.isNotEmpty()) {
                            item(key = "folders", span = StaggeredGridItemSpan.FullLine) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    itemsIndexed(gridFolders, key = { _, file -> file.path.toString() }) { _, file ->
                                        FileGridItem(
                                            file = file,
                                            isSelected = file.path in selectedFiles,
                                            selectionMode = isSelectionMode,
                                            isPinned = false,
                                            isFavorite = false,
                                            onClick = { openGridFile(file) },
                                            onLongClick = { if (!isSelectionMode) viewModel.enterSelectionMode(file.path) },
                                        )
                                    }
                                }
                            }
                        }
                        itemsIndexed(gridNotes, key = { _, file -> file.path.toString() }) { _, file ->
                            val isSelected = selectedFiles.contains(file.path)
                            val isFavorite = favorites.contains(file.path.toString())
                            Box {
                                val noteLabels =
                                    noteMetadataByPath[file.path.toString()]?.labels?.map { it.name }
                                        ?: emptyList()
                                FileGridItem(
                                    file = file,
                                    isSelected = isSelected,
                                    selectionMode = isSelectionMode,
                                    onClick = { openGridFile(file) },
                                    isPinned = noteMetadataByPath[file.path.toString()]?.pinned == true,
                                    isFavorite = isFavorite,
                                    color = noteMetadataByPath[file.path.toString()]?.color,
                                    imagePreviewUrl = noteMetadataByPath[file.path.toString()]?.imagePreviewUrl,
                                    labels = noteLabels,
                                    onLongClick = {
                                        if (!isSelectionMode) {
                                            viewModel.enterSelectionMode(file.path)
                                        }
                                    },
                                )
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        contentPadding = PaddingValues(
                            top = 16.dp,
                            bottom = if (filterMode == FileFilterMode.TRASH && !isSelectionMode) 120.dp else 16.dp,
                            start = 16.dp,
                            end = 16.dp
                        ),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                        modifier = Modifier.fillMaxSize()
                    ) {
                        itemsIndexed(visibleFiles, key = { _, file -> file.path.toString() }) { index, file ->
                            val isSelected = selectedFiles.contains(file.path)
                            val isFavorite = favorites.contains(file.path.toString())
                            // Wrap with swipe actions (not in selection mode)
                            if (!isSelectionMode && !file.isDirectory && filterMode != FileFilterMode.TRASH) {
                                SwipeableFileCard(
                                    isFavorite = isFavorite,
                                    onToggleFavorite = {
                                        viewModel.toggleFavorite(file.path.toString())
                                    },
                                    onDelete = {
                                        selectedFileForAction = file
                                        showDeleteDialog = true
                                    }
                                ) {
                                    FileItem(
                                        file = file,
                                        isSelected = isSelected,
                                        selectionMode = isSelectionMode,
                                        isFavorite = isFavorite,
                                        noteColor = noteMetadataByPath[file.path.toString()]?.color,
                                        preview = noteMetadataByPath[file.path.toString()]?.preview,
                                        onClick = {
                                            viewModel.recordFileAccess(file.path.toString())
                                            onNavigateToEditor(file.path.toString(), false)
                                        },
                                        onLongClick = {
                                            viewModel.enterSelectionMode(file.path)
                                        },
                                        onMoreClick = {
                                            selectedFileForAction = file
                                            showFileActionSheet = true
                                        },
                                        onToggleFavorite = {
                                            viewModel.toggleFavorite(file.path.toString())
                                        },
                                        isKeyboardSelected = index == keyboardSelectedIndex
                                    )
                                }
                            } else {
                                val isTrashMode = filterMode == FileFilterMode.TRASH

                                FileItem(
                                    file = file,
                                    isSelected = isSelected,
                                    selectionMode = isSelectionMode,
                                    isFavorite = false,
                                    noteColor = noteMetadataByPath[file.path.toString()]?.color,
                                    preview = noteMetadataByPath[file.path.toString()]?.preview,
                                    onClick = {
                                        if (isSelectionMode) {
                                            viewModel.toggleSelection(file.path)
                                        } else if (isTrashMode) {
                                            // Restore file from trash
                                            viewModel.restoreFile(file.path)
                                        } else {
                                            if (file.isDirectory) {
                                                currentPath = file.path.toString()
                                            } else {
                                                viewModel.recordFileAccess(file.path.toString())
                                                onNavigateToEditor(file.path.toString(), false)
                                            }
                                        }
                                    },
                                    onLongClick = {
                                        if (!isSelectionMode) {
                                            viewModel.enterSelectionMode(file.path)
                                        }
                                    },
                                    onMoreClick = {
                                        selectedFileForAction = file
                                        showFileActionSheet = true
                                    },
                                    onToggleFavorite = {
                                        viewModel.toggleFavorite(file.path.toString())
                                    },
                                    isTrashMode = isTrashMode,
                                    onRestore = {
                                        viewModel.restoreFile(file.path)
                                    },
                                    onDeletePermanently = {
                                        selectedFileForAction = file
                                        showDeleteDialog = true
                                    },
                                    isKeyboardSelected = index == keyboardSelectedIndex
                                )
                            }
                        }
                    }
                }
            }
        }

        // M3 Expressive: Bottom-center extended FAB
        val trashFiles by viewModel.trashFiles.collectAsState()
        val isTrashMode = filterMode == FileFilterMode.TRASH

        if (!isSelectionMode) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 32.dp, start = 24.dp, end = 24.dp)
            ) {
                if (isTrashMode && trashFiles.isNotEmpty()) {
                    var showEmptyTrashDialog by remember { mutableStateOf(false) }
                    if (showEmptyTrashDialog) {
                        EmptyTrashDialog(
                            onDismiss = { showEmptyTrashDialog = false },
                            onConfirm = {
                                showEmptyTrashDialog = false
                                viewModel.emptyTrash()
                            }
                        )
                    }
                    Button(
                        onClick = {
                            haptic.performLightClick()
                            showEmptyTrashDialog = true
                        },
                        modifier = Modifier.heightIn(min = ButtonDefaults.MediumContainerHeight),
                        shapes = ButtonDefaults.shapesFor(ButtonDefaults.MediumContainerHeight),
                        contentPadding = ButtonDefaults.contentPaddingFor(ButtonDefaults.MediumContainerHeight),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.errorContainer,
                            contentColor = MaterialTheme.colorScheme.onErrorContainer
                        )
                    ) {
                        Icon(
                            MaterialSymbols.Filled.DeleteForever,
                            contentDescription = null,
                            modifier = Modifier.size(ButtonDefaults.iconSizeFor(ButtonDefaults.MediumContainerHeight))
                        )
                        Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(ButtonDefaults.MediumContainerHeight)))
                        Text(
                            stringResource(Res.string.empty_trash),
                            style = ButtonDefaults.textStyleFor(ButtonDefaults.MediumContainerHeight)
                        )
                    }
                } else if (!isTrashMode) {
                    // Split action: primary creates note, trailing opens extra actions.
                    var showAddMenu by remember { mutableStateOf(false) }
                    val scope = rememberCoroutineScope()
                    val createNote = {
                        scope.launch {
                            haptic.performSuccess()
                            viewModel.setFilterMode(FileFilterMode.ALL)
                            val effectivePath = currentPath
                                ?: initialPath
                                ?: viewModel.loadFiles(null).also { loadedPath ->
                                    currentPath = loadedPath
                                }
                            val noteName = "new_note_${kotlin.random.Random.nextInt(1000, 9999)}.md"
                            viewModel.createNewFile(
                                parent = effectivePath.toPath(),
                                name = noteName,
                                onCreated = { createdPath ->
                                    onNavigateToEditor(createdPath.toString(), true)
                                }
                            )
                        }
                    }

                    val splitHeight = ButtonDefaults.MediumContainerHeight
                    val chevronRotation by animateFloatAsState(
                        targetValue = if (showAddMenu) 180f else 0f,
                        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
                    )
                    SplitButtonLayout(
                        leadingButton = {
                            SplitButtonDefaults.LeadingButton(
                                onClick = {
                                    haptic.performHeavyClick()
                                    createNote()
                                },
                                modifier = Modifier.heightIn(min = splitHeight),
                                shapes = SplitButtonDefaults.leadingButtonShapesFor(splitHeight),
                                contentPadding = SplitButtonDefaults.leadingButtonContentPaddingFor(splitHeight),
                            ) {
                                Icon(
                                    imageVector = MaterialSymbols.Filled.Add,
                                    contentDescription = null,
                                    modifier = Modifier.size(ButtonDefaults.iconSizeFor(splitHeight))
                                )
                                Spacer(Modifier.width(ButtonDefaults.iconSpacingFor(splitHeight)))
                                Text(
                                    stringResource(Res.string.new_note),
                                    style = ButtonDefaults.textStyleFor(splitHeight)
                                )
                            }
                        },
                        trailingButton = {
                            SplitButtonDefaults.TrailingButton(
                                checked = showAddMenu,
                                onCheckedChange = {
                                    haptic.performLightClick()
                                    showAddMenu = it
                                },
                                modifier = Modifier.heightIn(min = splitHeight),
                                shapes = SplitButtonDefaults.trailingButtonShapesFor(splitHeight),
                                contentPadding = SplitButtonDefaults.trailingButtonContentPaddingFor(splitHeight),
                            ) {
                                Icon(
                                    imageVector = MaterialSymbols.Filled.KeyboardArrowUp,
                                    contentDescription = stringResource(Res.string.more_create_options),
                                    modifier = Modifier
                                        .size(SplitButtonDefaults.trailingButtonIconSizeFor(splitHeight))
                                        .graphicsLayer { rotationZ = chevronRotation }
                                )
                            }
                        },
                    )

                    DropdownMenu(
                        expanded = showAddMenu,
                        onDismissRequest = { showAddMenu = false },
                        offset = DpOffset(0.dp, (-8).dp),
                        shape = MaterialTheme.shapes.large,
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(Res.string.new_folder), fontWeight = FontWeight.Medium) },
                            leadingIcon = { Icon(MaterialSymbols.Filled.Folder, null) },
                            onClick = {
                                haptic.performSuccess()
                                viewModel.setFilterMode(FileFilterMode.ALL)
                                showCreateFolderDialog = true
                                showAddMenu = false
                            }
                        )
                    }
                }
            }
        }
    }
}
