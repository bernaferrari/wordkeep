package com.bernaferrari.wordkeep.ui.viewmodel

import com.bernaferrari.wordkeep.data.repository.FileRepository
import com.bernaferrari.wordkeep.test.InMemorySettingsRepository
import com.bernaferrari.wordkeep.ui.theme.ThemePaletteOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    private lateinit var dispatcher: TestDispatcher

    @BeforeTest
    fun setUp() {
        dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
    }

    // FileRepository hops onto Dispatchers.Default (real threads) for filesystem work, which the
    // test scheduler cannot track. Poll real-time while advancing virtual time until the
    // condition holds, instead of asserting after a single advanceUntilIdle().
    private suspend fun kotlinx.coroutines.test.TestScope.awaitCondition(condition: suspend () -> Boolean) {
        repeat(200) {
            advanceUntilIdle()
            // `repeat` is inline — this return exits the whole function when satisfied.
            if (condition()) return
            // Real-time wait on a real dispatcher so FileRepository's Dispatchers.Default
            // hops can complete (virtual-time delays would not). Multiplatform-safe.
            kotlinx.coroutines.withContext(Dispatchers.Default) { kotlinx.coroutines.delay(5) }
        }
        advanceUntilIdle()
        check(condition()) { "condition not satisfied in time" }
    }

    private suspend fun kotlinx.coroutines.test.TestScope.pumpRealTime(rounds: Int = 40) {
        repeat(rounds) {
            advanceUntilIdle()
            kotlinx.coroutines.withContext(Dispatchers.Default) { kotlinx.coroutines.delay(5) }
        }
        advanceUntilIdle()
    }

    @Test
    fun switchStorageMode_doesNotCreateDuplicateNotebookFoldersWhenDirectoriesExist() = runTest(dispatcher) {
        val fs = FakeFileSystem()
        fs.createDirectories("/shared/Markor".toPath())
        fs.createDirectories("/private/Notebook".toPath())
        val settings = InMemorySettingsRepository()
        val files = FileRepository.createForTesting(
            settingsRepository = settings,
            defaultNotebookPath = "/private/Notebook",
            fileSystem = fs,
        )
        val viewModel = SettingsViewModel(
            settingsRepository = settings,
            fileRepository = files,
            sharedNotebookPath = "/shared/Markor",
            privateNotebookPath = "/private/Notebook",
        )

        // Each switch is asynchronous and hops onto real threads; await each flip before
        // firing the next one so the concurrent launches cannot complete out of order.
        viewModel.switchStorageMode(true)
        awaitCondition { settings.isExternalStorageEnabled.first() }
        viewModel.switchStorageMode(false)
        awaitCondition { !settings.isExternalStorageEnabled.first() }
        viewModel.switchStorageMode(true)
        awaitCondition { settings.isExternalStorageEnabled.first() && settings.getNotebookDirectory.first() == "/shared/Markor" }

        assertEquals(listOf("Markor"), fs.list("/shared".toPath()).map { it.name })
        assertEquals(listOf("Notebook"), fs.list("/private".toPath()).map { it.name })
    }

    @Test
    fun setNotebookDirectory_trimsAndIgnoresBlankValues() = runTest(dispatcher) {
        val fs = FakeFileSystem()
        val settings = InMemorySettingsRepository()
        val files = FileRepository.createForTesting(
            settingsRepository = settings,
            fileSystem = fs,
        )
        val viewModel = SettingsViewModel(
            settingsRepository = settings,
            fileRepository = files,
            sharedNotebookPath = "/shared/Markor",
            privateNotebookPath = "/private/Notebook",
        )

        viewModel.setNotebookDirectory("  /custom notes  ")
        advanceUntilIdle()
        assertEquals("/custom notes", settings.getNotebookDirectory.first())

        viewModel.setNotebookDirectory("   ")
        advanceUntilIdle()
        assertEquals("/custom notes", settings.getNotebookDirectory.first())
    }

    @Test
    fun themeModeThenPalette_withoutCollectors_preservesBothSelections() = runTest(dispatcher) {
        val fs = FakeFileSystem()
        val settings = InMemorySettingsRepository()
        val files = FileRepository.createForTesting(settingsRepository = settings, fileSystem = fs)
        val viewModel = SettingsViewModel(
            settingsRepository = settings,
            fileRepository = files,
            sharedNotebookPath = "/shared/Markor",
            privateNotebookPath = "/private/Notebook",
        )

        viewModel.setThemeMode(ThemeModeOption.DARK)
        advanceUntilIdle()
        viewModel.setThemePalette(ThemePaletteOption.BLUE)
        advanceUntilIdle()

        val theme = settings.getAppTheme.first()
        kotlin.test.assertTrue("dark" in theme.lowercase(), "dark mode must survive palette change: $theme")
        kotlin.test.assertTrue("blue" in theme.lowercase(), "palette must survive mode change: $theme")
    }

    @Test
    fun switchStorageMode_normalizesPathsAndAbortsWhenDirectoryMissing() = runTest(dispatcher) {
        val fs = FakeFileSystem()
        val settings = InMemorySettingsRepository()
        val files = FileRepository.createForTesting(
            settingsRepository = settings,
            defaultNotebookPath = "/private/Notebook",
            fileSystem = fs,
        )
        val viewModel = SettingsViewModel(
            settingsRepository = settings,
            fileRepository = files,
            sharedNotebookPath = "/shared/Markor",
            privateNotebookPath = "/private/Notebook",
        )

        // Target path exists as a regular FILE — creation cannot produce a directory,
        // so settings must not flip.
        fs.createDirectories("/shared".toPath())
        fs.write("/shared/Markor".toPath()) { writeUtf8("not a directory") }
        val previousNotebook = settings.getNotebookDirectory.first()
        viewModel.switchStorageMode(true)
        advanceUntilIdle()
        // Give the (real-thread) filesystem work time to finish — nothing must flip.
        pumpRealTime()

        assertEquals(false, settings.isExternalStorageEnabled.first(), "must not flip when target is not a directory")
        assertEquals(previousNotebook, settings.getNotebookDirectory.first())

        // Once the path is free, switching creates the directory and paths normalize cleanly.
        fs.delete("/shared/Markor".toPath())
        viewModel.switchStorageMode(true)
        advanceUntilIdle()
        awaitCondition { settings.isExternalStorageEnabled.first() }

        assertEquals(true, settings.isExternalStorageEnabled.first())
        awaitCondition { settings.getTodoFilePath.first() == "/shared/Markor/todo.txt" }
        assertEquals("/shared/Markor/todo.txt", settings.getTodoFilePath.first())
        assertEquals("/shared/Markor/quicknote.md", settings.getQuickNoteFilePath.first())
    }

    @Test
    fun rapidThemeModeAndPaletteUpdatesDoNotSplitConfig() = runTest(dispatcher) {
        val fs = FakeFileSystem()
        val settings = InMemorySettingsRepository()
        val files = FileRepository.createForTesting(settingsRepository = settings, fileSystem = fs)
        val viewModel = SettingsViewModel(
            settingsRepository = settings,
            fileRepository = files,
            sharedNotebookPath = "/shared/Markor",
            privateNotebookPath = "/private/Notebook",
        )

        // Fire all four updates without letting any finish — serialization must keep
        // every read-modify-write operating on the latest persisted theme.
        viewModel.setThemeMode(ThemeModeOption.DARK)
        viewModel.setThemePalette(ThemePaletteOption.RED)
        viewModel.setThemeMode(ThemeModeOption.LIGHT)
        viewModel.setThemePalette(ThemePaletteOption.BLUE)
        pumpRealTime()
        advanceUntilIdle()
        pumpRealTime()

        val theme = settings.getAppTheme.first()
        val tokens = theme.split(" ").filter { it.isNotBlank() }
        assertEquals(2, tokens.size, "theme selection must always store palette+mode as a pair: $theme")
        assertTrue("blue" in theme.lowercase(), "final palette must win: $theme")
        assertTrue("light" in theme.lowercase(), "final mode must win: $theme")
    }
}