package com.bernaferrari.wordkeep.activity

import android.content.Intent
import android.app.AlertDialog
import androidx.compose.runtime.DisposableEffect
import android.os.Bundle
import com.bernaferrari.wordkeep.R
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import com.bernaferrari.wordkeep.AppContent
import com.bernaferrari.wordkeep.domain.repository.IDocumentRepository
import com.bernaferrari.wordkeep.domain.repository.ISettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.Path.Companion.toPath
import com.bernaferrari.wordkeep.domain.repository.IFavoritesRepository
import com.bernaferrari.wordkeep.widget.MarkorNotesWidget
import com.bernaferrari.wordkeep.widget.RecentFilesWidget
import com.bernaferrari.wordkeep.widget.TodoWidget
import androidx.glance.appwidget.updateAll
import org.koin.android.ext.android.inject
import org.koin.core.qualifier.named

class MainActivity : ComponentActivity() {
    private val settingsRepository: ISettingsRepository by inject()
    private val documentRepository: IDocumentRepository by inject()
    private val defaultNotebookPath: String by inject(named("default_notebook_path"))

    private val favoritesRepository: IFavoritesRepository by inject()

    private val incomingDocument: IncomingDocumentState by viewModels()

    private var pendingEdit by mutableStateOf<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (incomingDocument.path == null) {
            incomingDocument.path = savedInstanceState?.getString(STATE_INCOMING_PATH)
            incomingDocument.requestNonce = savedInstanceState?.getLong(STATE_INCOMING_NONCE) ?: 0L
        }

        if (savedInstanceState?.getBoolean(STATE_PENDING_EDIT) == true) pendingEdit = intent

        setContent {
            AppContent(
                systemInternalFilesDir = filesDir.absolutePath,
                onExit = { finish() },
                initialFilePath = incomingDocument.path,
                initialFileRequestNonce = incomingDocument.requestNonce,
            )
            pendingEdit?.let { edit ->
                DisposableEffect(edit) {
                    val dialog = AlertDialog.Builder(this@MainActivity)
                        .setTitle(R.string.import_edit_copy_title)
                        .setMessage(R.string.import_edit_copy_message)
                        .setPositiveButton(R.string.import_edit_copy_action) { _, _ ->
                            pendingEdit = null
                            openIncomingIntent(edit)
                        }
                        .setNegativeButton(android.R.string.cancel) { _, _ -> pendingEdit = null }
                        .setOnCancelListener { pendingEdit = null }
                        .show()
                    onDispose { dialog.dismiss() }
                }
            }
        }

        if (savedInstanceState == null) handleIncomingIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(STATE_PENDING_EDIT, pendingEdit != null)
        outState.putString(STATE_INCOMING_PATH, incomingDocument.path)
        outState.putLong(STATE_INCOMING_NONCE, incomingDocument.requestNonce)
        super.onSaveInstanceState(outState)
    }

    override fun onStop() {
        super.onStop()
        lifecycleScope.launch {
            try {
                TodoWidget().updateAll(this@MainActivity)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            try {
                RecentFilesWidget().updateAll(this@MainActivity)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            try {
                MarkorNotesWidget().updateAll(this@MainActivity)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        pendingEdit = intent?.takeIf { IncomingDocumentImporter.needsEditCopyConfirmation(it) }
        if (intent != null && pendingEdit == null) openIncomingIntent(intent)
    }

    private fun openIncomingIntent(intent: Intent) {

        val importer = IncomingDocumentImporter(
            contentResolver = contentResolver,
            settingsRepository = settingsRepository,
            documentRepository = documentRepository,
            defaultNotebookPath = defaultNotebookPath,
        )
        val settings = settingsRepository
        val documents = documentRepository
        val favorites = favoritesRepository
        val defaultPath = defaultNotebookPath
        incomingDocument.open {
            if (intent.action == ACTION_OPEN_WIDGET) {
                openWidgetNote(intent, settings, documents, favorites, defaultPath)
            } else {
                importer.import(intent)
            }
        }
    }

    companion object {
        internal const val ACTION_OPEN_WIDGET = "com.bernaferrari.wordkeep.OPEN_WIDGET"
        internal const val EXTRA_WIDGET_NOTE = "widget_note"
        internal const val EXTRA_NOTE_PATH = "note_path"
        private const val STATE_PENDING_EDIT = "pending_edit_copy"
        private const val STATE_INCOMING_PATH = "incoming_path"
        private const val STATE_INCOMING_NONCE = "incoming_nonce"
    }
}


internal class IncomingDocumentState : ViewModel() {
    var path by mutableStateOf<String?>(null)
    var requestNonce by mutableLongStateOf(0L)

    fun open(resolve: suspend () -> String?) {
        viewModelScope.launch {
            try {
                val opened = withContext(Dispatchers.IO) { resolve() }
                if (opened != null) {
                    requestNonce++
                    path = opened
                }
            } catch (error: kotlinx.coroutines.CancellationException) {
                throw error
            } catch (_: Exception) {
                // A provider can revoke access or disappear before its stream is opened.
            }
        }
    }
}

private suspend fun openWidgetNote(
    intent: Intent,
    settings: ISettingsRepository,
    documents: IDocumentRepository,
    favorites: IFavoritesRepository,
    defaultPath: String,
): String? {
    if (intent.getStringExtra(MainActivity.EXTRA_WIDGET_NOTE) == "recent") {
        return intent.getStringExtra(MainActivity.EXTRA_NOTE_PATH)?.takeIf {
            ".trash" !in it.toPath().segments &&
                it in favorites.recentFiles.first() && documents.documentExists(it.toPath())
        }
    }
    val notebook = settings.getNotebookDirectory.first().ifBlank { defaultPath }.toPath()
    val path = when (intent.getStringExtra(MainActivity.EXTRA_WIDGET_NOTE)) {
        "quick_note" -> settings.getQuickNoteFilePath.first()
            .ifEmpty { (notebook / "quicknote.md").toString() }
        "todo" -> settings.getTodoFilePath.first()
            .ifEmpty { (notebook / "todo.txt").toString() }
        else -> return null
    }
    return if (documents.documentExists(path.toPath())) path
    else documents.createDocument(path.toPath(), "")?.absolutePath
}
