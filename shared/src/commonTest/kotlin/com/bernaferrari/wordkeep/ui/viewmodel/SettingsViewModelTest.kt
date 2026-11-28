package com.bernaferrari.wordkeep.ui.viewmodel

import com.bernaferrari.wordkeep.data.repository.FileRepository
import com.bernaferrari.wordkeep.test.InMemorySettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okio.Path.Companion.toPath
import okio.fakefilesystem.FakeFileSystem
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalCoroutinesApi::class)
class SettingsViewModelTest {
    private lateinit var dispatcher: TestDispatcher

    @BeforeTest
    fun setUp() {
        dispatcher = StandardTestDispatcher()
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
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

        viewModel.switchStorageMode(true)
        advanceUntilIdle()
        viewModel.switchStorageMode(false)
        advanceUntilIdle()
        viewModel.switchStorageMode(true)
        advanceUntilIdle()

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
}
