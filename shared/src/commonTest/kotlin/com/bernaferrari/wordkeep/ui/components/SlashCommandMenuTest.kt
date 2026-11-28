package com.bernaferrari.wordkeep.ui.components

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SlashCommandMenuTest {
    @Test
    fun detectSlashCommand_ignoresNonCollapsedSelection() {
        val value = TextFieldValue("/h1", TextRange(0, 3))

        assertNull(detectSlashCommand(value))
    }

    @Test
    fun detectSlashCommand_clampsCursorAndFindsLineStartSlash() {
        val value = TextFieldValue("before\n/h1", TextRange(10))

        assertEquals(7 to "h1", detectSlashCommand(value))
    }

    @Test
    fun applySlashCommand_returnsUnchangedForStaleSlashIndex() {
        val command = slashCommands.first { it.shortcut == "h1" }
        val value = TextFieldValue("/h1", TextRange(3))

        assertEquals(value, applySlashCommand(value, command, slashStartIndex = 99))
        assertEquals(value, applySlashCommand(value, command, slashStartIndex = -1))
        val longerValue = TextFieldValue("/h1 trailing", TextRange(3))
        assertEquals(longerValue, applySlashCommand(longerValue, command, slashStartIndex = 5))
    }

    @Test
    fun applySlashCommand_replacesCommandAndPlacesCursorInBounds() {
        val command = slashCommands.first { it.shortcut == "h1" }
        val value = TextFieldValue("/h1", TextRange(3))

        val updated = applySlashCommand(value, command, slashStartIndex = 0)

        assertEquals("# ", updated.text)
        assertEquals(TextRange(2), updated.selection)
    }
}
