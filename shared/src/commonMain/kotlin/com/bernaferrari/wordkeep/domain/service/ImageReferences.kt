package com.bernaferrari.wordkeep.domain.service

import okio.Path
import okio.Path.Companion.toPath

/**
 * Parse the destination of a Markdown link target, stripping optional
 * angle brackets and optional whitespace-separated titles.
 * Examples:
 *   `./a_assets/img.png "caption"` -> `./a_assets/img.png`
 *   `<./a_assets/my photo.png> "caption"` -> `./a_assets/my photo.png`
 */
internal fun parseMarkdownLinkTarget(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return null
    if (trimmed.startsWith('<')) {
        val end = trimmed.indexOf('>')
        return if (end > 1) trimmed.substring(1, end) else null
    }
    // Strip optional title: whitespace followed by a quoted string at the end.
    val titleRegex = """\s+(".*"|'.*'|\(.*\))\s*$""".toRegex()
    return trimmed.replace(titleRegex, "").trim().ifEmpty { null }
}

/**
 * Extract image references from markdown content.
 * Supports: ![](path), ![alt](path), <img src="path">
 */
internal fun extractImageReferences(content: String): Set<String> {
    val references = mutableSetOf<String>()

    // A generated folder name can contain balanced parentheses, for example "Trip (2)_assets".
    val opener = """!\[[^\]\n]*\]\(""".toRegex()
    var offset = 0
    while (offset < content.length) {
        val start = opener.find(content, offset)?.range?.last?.plus(1) ?: break
        var end = start
        var depth = 1
        while (end < content.length && depth > 0 && content[end] != '\n') {
            when (content[end]) {
                '\\' -> if (end + 1 < content.length) end++
                '(' -> depth++
                ')' -> depth--
            }
            end++
        }
        if (depth == 0) {
            parseMarkdownLinkTarget(content.substring(start, end - 1))?.let { references.add(unescapeMarkdown(it)) }
        }
        offset = end
    }

    // Reference-style definitions and usages: [id]: target + ![alt][id]
    val definitions = mutableMapOf<String, String>()
    val definitionRegex = """(?m)^\s{0,3}\[([^\]]+)\]:\s*([^\n]+)""".toRegex()
    definitionRegex.findAll(content).forEach { match ->
        parseMarkdownLinkTarget(match.groupValues[2])?.let { definitions[match.groupValues[1].trim().lowercase()] = it }
    }
    val referenceImageRegex = """!\[([^\]]*)\]\[([^\]]*)\]""".toRegex()
    referenceImageRegex.findAll(content).forEach { match ->
        definitions[match.groupValues[2].ifBlank { match.groupValues[1] }.trim().lowercase()]?.let { references.add(unescapeMarkdown(it)) }
    }

    // Match <img src="path"> with arbitrary whitespace inside the tag.
    val htmlImageRegex = """<img\s[^>]*src\s*=\s*["']([^"']+)["']""".toRegex(RegexOption.IGNORE_CASE)
    htmlImageRegex.findAll(content).forEach { match ->
        references.add(match.groupValues[1])
    }

    return references
}

internal fun percentDecode(value: String): String {
    if ('%' !in value) return value
    val out = StringBuilder()
    var i = 0
    while (i < value.length) {
        val c = value[i]
        if (c == '%' && i + 2 < value.length && value.substring(i + 1, i + 3).toIntOrNull(16) != null) {
            // Collect the contiguous percent-encoded byte run and decode it as one
            // sequence — splitting it would corrupt multi-byte UTF-8 characters.
            val bytes = ArrayList<Byte>()
            var j = i
            while (j + 2 < value.length && value[j] == '%') {
                val parsed = value.substring(j + 1, j + 3).toIntOrNull(16)
                if (parsed == null) break
                bytes.add(parsed.toByte())
                j += 3
            }
            out.append(runCatching { bytes.toByteArray().decodeToString() }.getOrElse { value.substring(i, j) })
            i = j
        } else {
            // Append untouched pieces as-is — never re-encode single chars, which
            // would split surrogate pairs.
            out.append(c)
            i++
        }
    }
    return out.toString()
}

internal fun unescapeMarkdown(target: String): String {
    if ('\\' !in target) return target
    val out = StringBuilder()
    var i = 0
    while (i < target.length) {
        if (target[i] == '\\' && i + 1 < target.length) {
            out.append(target[i + 1])
            i += 2
        } else {
            out.append(target[i])
            i++
        }
    }
    return out.toString()
}

/** Managed image paths retained in the Markdown after a note is renamed. */
internal fun referencedAssetPaths(content: String): Set<Path> =
    extractImageReferences(content).mapNotNullTo(mutableSetOf()) { target ->
        val decoded = percentDecode(target.substringBefore('?').substringBefore('#')).removePrefix("./")
        val parts = decoded.split('/')
        if (parts.size < 2 || parts.any { it.isBlank() || it == "." || it == ".." } || !parts.first().endsWith("_assets") ||
            parts.last().substringAfterLast('.', "").lowercase() !in managedImageExtensions ||
            decoded.any { it == '\\' || it.code < 32 }
        ) return@mapNotNullTo null
        val path = decoded.toPath()
        path.takeIf { !it.isAbsolute && it.segments == parts }
    }

internal val managedImageExtensions = setOf("jpg", "jpeg", "png", "gif", "webp", "svg", "bmp", "heic", "heif", "avif")
