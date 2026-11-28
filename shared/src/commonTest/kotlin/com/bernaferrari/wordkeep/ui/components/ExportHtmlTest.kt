package com.bernaferrari.wordkeep.ui.components

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ExportHtmlTest {
    @Test
    fun generateSimpleHtml_escapesHtmlAndBlocksUnsafeLinkSchemes() {
        val html = generateSimpleHtml(
            title = "<script>alert(1)</script>",
            markdown = """
                <b>raw</b>
                [click](javascript:alert(1))
                [d](data:text/html,hi)
                [v](vbscript:msgbox)
                [ok](https://example.com)
                [rel](./other.md)
            """.trimIndent(),
        )

        assertFalse(html.contains("<script>alert(1)</script>"))
        assertTrue(html.contains("&lt;script&gt;alert(1)&lt;/script&gt;"))
        assertTrue(html.contains("&lt;b&gt;raw&lt;/b&gt;"))
        assertFalse(html.contains("href=\"javascript:", ignoreCase = true))
        assertFalse(html.contains("href=\"data:", ignoreCase = true))
        assertFalse(html.contains("href=\"vbscript:", ignoreCase = true))
        assertTrue(html.contains("<a href=\"https://example.com\">ok</a>"))
        assertTrue(html.contains("<a href=\"./other.md\">rel</a>"))
    }
}
