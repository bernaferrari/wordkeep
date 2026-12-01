package com.bernaferrari.wordkeep.ui.screens.editor

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue

class PreviewTabTest {
    @Test
    fun buildPreviewBlocks_preservesFencedCodeAndCoalescesAdjacentText() {
        val blocks = buildPreviewBlocks(
            "before line1\nbefore line2\n```\n---\n![alt](inside.png)\n```\n---\n![alt](outside.png)\nafter",
            "/notes/note.md",
        )

        assertIs<PreviewBlock.Text>(blocks[0])
        assertEquals(
            "before line1\nbefore line2\n```\n---\n![alt](inside.png)\n```",
            (blocks[0] as PreviewBlock.Text).content,
        )
        assertIs<PreviewBlock.HorizontalRule>(blocks[1])
        val image = blocks[2]
        assertIs<PreviewBlock.Image>(image)
        assertEquals("alt", image.altText)
        assertEquals("after", (blocks[3] as PreviewBlock.Text).content)
        assertEquals(4, blocks.size)
    }

    @Test
    fun buildPreviewBlocks_extractsNonFencedImagesAndHorizontalRules() {
        val blocks = buildPreviewBlocks(
            "intro\n---\n![alt](image.png)\noutro",
            "/notes/note.md",
        )

        assertTrue(blocks.any { it is PreviewBlock.HorizontalRule })
        assertTrue(blocks.any { it is PreviewBlock.Image })
        assertEquals("intro", (blocks.first() as PreviewBlock.Text).content)
        assertEquals("outro", (blocks.last() as PreviewBlock.Text).content)
    }

    @Test
    fun previewTasks_onlyToggleTheirOwnMarkerAndIgnoreFences() {
        val source = "# List\r\n- [ ] Same task\r\n```md\r\n- [ ] Example\r\n```\r\n  * [X] Same task"
        val tasks = buildPreviewBlocks(source, "/Notebook/list.md").filterIsInstance<PreviewBlock.Task>()

        assertEquals(listOf(false, true), tasks.map { it.checked })
        assertEquals(source.replaceFirst("[ ] Same task", "[x] Same task"), tasks.first().toggleIn(source))
        assertEquals(source.replaceFirst("[X] Same task", "[ ] Same task"), tasks.last().toggleIn(source))
    }
}
