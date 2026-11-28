package com.bernaferrari.wordkeep.domain.model

fun isNoteFileName(name: String): Boolean {
    val dot = name.lastIndexOf('.')
    if (dot <= 0 || dot == name.lastIndex) return false
    return name.substring(dot + 1).lowercase() in noteExtensions
}

private val noteExtensions = setOf(
    "md", "markdown", "txt", "todo", "org", "adoc", "asciidoc", "rst",
    "csv", "wiki", "keyvalue",
)
