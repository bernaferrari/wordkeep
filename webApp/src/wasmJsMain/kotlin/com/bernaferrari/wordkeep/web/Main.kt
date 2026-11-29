package com.bernaferrari.wordkeep.web

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.window.ComposeViewport
import com.bernaferrari.wordkeep.AppContent
import com.bernaferrari.wordkeep.di.initKoin
import com.bernaferrari.wordkeep.util.bootPlatformFileSystem
import kotlinx.browser.document
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import org.w3c.dom.HTMLParagraphElement

@OptIn(ExperimentalComposeUiApi::class)
fun main() {
    MainScope().launch {
        val bootError = runCatching { bootPlatformFileSystem() }.exceptionOrNull()
        val loading = document.getElementById("loading")
        if (bootError != null) {
            // Readable storage error on the loading shell — never a permanent spinner.
            loading?.querySelector(".spinner")?.remove()
            loading?.setAttribute("aria-busy", "false")
            val label = loading?.querySelector(".label") as? HTMLParagraphElement
            label?.textContent = "Wordkeep could not open notebook storage: " +
                (bootError.message ?: bootError.toString())
            return@launch
        }
        loading?.remove()
        initKoin()
        ComposeViewport {
            AppContent(
                systemInternalFilesDir = "/Notebook",
                onExit = { /* Web apps stay in the browser tab */ },
            )
        }
    }
}
