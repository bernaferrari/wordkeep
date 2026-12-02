package com.bernaferrari.wordkeep.ui.screens.filebrowser

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.bernaferrari.wordkeep.domain.repository.FileInfo
import com.bernaferrari.wordkeep.domain.repository.IAssetRepository
import com.bernaferrari.wordkeep.domain.repository.IFileRepository
import com.bernaferrari.wordkeep.domain.service.referencedAssetPaths
import com.bernaferrari.wordkeep.ui.components.AssetManagerSheet
import com.bernaferrari.wordkeep.ui.components.DeleteDialog
import com.bernaferrari.wordkeep.ui.components.FileActionSheet
import com.bernaferrari.wordkeep.ui.components.FilePropertiesDialog
import com.bernaferrari.wordkeep.ui.components.LabelsDialog
import com.bernaferrari.wordkeep.ui.components.RenameDialog
import com.bernaferrari.wordkeep.ui.components.ShareDialog
import com.bernaferrari.wordkeep.ui.components.UserMessageManager
import com.bernaferrari.wordkeep.ui.viewmodel.FileBrowserViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import markor.shared.generated.resources.Res
import markor.shared.generated.resources.failed_to_load_files
import org.jetbrains.compose.resources.getString
import org.koin.compose.koinInject

internal enum class FileActionKind { Menu, Rename, Delete, Labels, Share, Properties, Assets }
internal data class FileAction(val file: FileInfo, val kind: FileActionKind)

@Composable
internal fun FileActionDialog(action: FileAction, viewModel: FileBrowserViewModel, onChange: (FileAction?) -> Unit) {
    val file = action.file
    val path = file.path
    val metadata by viewModel.noteMetadataByPath.collectAsState()
    val note = metadata[path.toString()]
    val favorites by viewModel.favorites.collectAsState()
    val assets: IAssetRepository = koinInject()
    val files: IFileRepository = koinInject()
    val messages: UserMessageManager = koinInject()
    val dismiss = { onChange(null) }
    var hasAssets by remember(action) { mutableStateOf(false) }
    var content by remember(action) { mutableStateOf<String?>(null) }
    LaunchedEffect(action) {
        if (file.isDirectory) return@LaunchedEffect
        try {
            when (action.kind) {
                FileActionKind.Menu -> hasAssets = withContext(Dispatchers.Default) { assets.hasAssetsFolder(path) }
                FileActionKind.Share -> hasAssets = withContext(Dispatchers.Default) {
                    assets.hasAssetsFolder(path) || referencedAssetPaths(files.readText(path).orEmpty()).isNotEmpty()
                }
                FileActionKind.Assets -> {
                    content = files.readText(path)
                    if (content == null) {
                        messages.error(getString(Res.string.failed_to_load_files))
                        dismiss()
                    }
                }
                else -> Unit
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            messages.error(getString(Res.string.failed_to_load_files))
            if (action.kind == FileActionKind.Assets) dismiss()
        }
    }
    fun open(kind: FileActionKind) = onChange(action.copy(kind = kind))
    when (action.kind) {
        FileActionKind.Menu -> FileActionSheet(
            file = file,
            isPinned = note?.pinned == true,
            isFavorite = path.toString() in favorites,
            hasAssets = hasAssets,
            onDismiss = dismiss,
            onRename = { open(FileActionKind.Rename) },
            onDelete = { open(FileActionKind.Delete) },
            onShare = { open(FileActionKind.Share) },
            onInfo = { open(FileActionKind.Properties) },
            onTogglePin = {
                viewModel.togglePin(path)
                dismiss()
            },
            onToggleFavorite = {
                viewModel.toggleFavorite(path.toString())
                dismiss()
            },
            onEditLabels = { open(FileActionKind.Labels) },
            onManageAssets = { open(FileActionKind.Assets) },
        )
        FileActionKind.Rename -> RenameDialog(currentName = file.name, onDismiss = dismiss, onConfirm = {
            viewModel.renameFile(path, it)
            dismiss()
        })
        FileActionKind.Delete -> DeleteDialog(count = 1, onDismiss = dismiss, onConfirm = {
            viewModel.deleteFile(path)
            dismiss()
        })
        FileActionKind.Labels -> LabelsDialog(
            initialLabels = note?.labels.orEmpty().map { it.name },
            onDismiss = dismiss,
            onConfirm = {
                viewModel.setLabels(path.toString(), it)
                dismiss()
            },
        )
        FileActionKind.Share -> ShareDialog(path, hasAssets, assets, dismiss)
        FileActionKind.Properties -> FilePropertiesDialog(file = file, onDismiss = dismiss)
        FileActionKind.Assets -> content?.let {
            AssetManagerSheet(filePath = path, content = it, assetManager = assets, onDismiss = dismiss)
        }
    }
}
