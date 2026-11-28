package com.bernaferrari.wordkeep.ui.screens.editor

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope

class EditorUndoRedoTest {
    private val scope = CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)

    @Test
    fun pushImmediate_andUndo_redo_roundTrip() {
        val state = EditorUndoRedoState(scope)
        val first = TextFieldValue("one", TextRange(3))
        val second = TextFieldValue("two", TextRange(3))

        state.pushImmediate(first)
        val undone = state.undo(second)
        assertEquals("one", undone?.text)

        val redone = state.redo(undone!!)
        assertEquals("two", redone?.text)
    }

    @Test
    fun undo_onEmptyStack_returnsNull() {
        val state = EditorUndoRedoState(scope)
        assertNull(state.undo(TextFieldValue("x")))
    }

    @Test
    fun pushImmediate_deduplicatesIdenticalText() = runTest {
        val state = EditorUndoRedoState(this)
        val value = TextFieldValue("same")
        state.pushImmediate(value)
        state.pushImmediate(value)
        assertEquals(1, state.undoStack.size)
    }

    @Test
    fun clear_emptiesBothStacks() {
        val state = EditorUndoRedoState(scope)
        state.pushImmediate(TextFieldValue("one"))
        state.pushImmediate(TextFieldValue("two"))
        state.undo(TextFieldValue("three"))

        state.clear()

        assertEquals(0, state.undoStack.size)
        assertEquals(0, state.redoStack.size)
        assertNull(state.undo(TextFieldValue("x")))
        assertNull(state.redo(TextFieldValue("x")))
    }

    @Test
    fun undoRedo_capStackSizesAt50() {
        val state = EditorUndoRedoState(scope)
        repeat(60) { state.pushImmediate(TextFieldValue("v$it")) }
        assertEquals(50, state.undoStack.size)

        repeat(60) { index ->
            val current = TextFieldValue("c$index")
            if (state.undoStack.isNotEmpty()) state.undo(current)
        }
        kotlin.test.assertTrue(state.redoStack.size <= 50, "redo stack must be capped at 50")

        state.clear()
        repeat(55) {
            state.pushImmediate(TextFieldValue("u$it"))
            state.undo(TextFieldValue("w$it"))
        }
        kotlin.test.assertTrue(state.redoStack.size <= 50)
        kotlin.test.assertTrue(state.undoStack.size <= 50)
    }
}
