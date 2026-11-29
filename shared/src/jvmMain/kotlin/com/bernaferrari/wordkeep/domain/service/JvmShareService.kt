package com.bernaferrari.wordkeep.domain.service

import okio.Path
import org.koin.core.annotation.Single

/**
 * Host-only JVM target (tests/tools) — there is no desktop app, so sharing must
 * signal unavailability instead of pretending success.
 */
@Single(binds = [ShareService::class])
class JvmShareService : ShareService {
    private fun unavailable(): Nothing =
        throw UnsupportedOperationException("Sharing is not available on the JVM host target")

    override fun shareFile(path: Path, title: String?) = unavailable()

    override fun shareFile(fileName: String, content: ByteArray, title: String?, mimeType: String) = unavailable()

    override fun shareText(text: String, title: String?) = unavailable()

    override fun shareMarkdownWithAssets(markdownPath: Path, assetsFolderPath: Path, title: String?) = unavailable()
}
