package com.blacksquircle.ui.treesitter.html

import android.content.Context
import io.github.rosemoe.sora.editor.ts.TsLanguageSpec

/**
 * Tree-sitter specification for HTML: grammar + highlight, code block and bracket queries.
 */
class HtmlLanguageSpec private constructor(
    language: com.itsaky.androidide.treesitter.TSLanguage,
    highlights: String,
    blocks: String,
    brackets: String,
) : TsLanguageSpec(
    language = language,
    highlightScmSource = highlights,
    codeBlocksScmSource = blocks,
    bracketsScmSource = brackets,
) {

    companion object {

        /** Reason the last [create] call returned null (for diagnostics). */
        @Volatile
        var lastError: String? = null

        private const val QUERIES = "tree-sitter-queries/html"

        /**
         * @return the spec, or `null` when the native grammar can't be loaded or a query is invalid.
         * Callers should fall back to TextMate in that case.
         */
        fun create(context: Context): HtmlLanguageSpec? {
            return try {
                // android-tree-sitter's own JNI library must be loaded before any TSQuery/TSParser is created
                System.loadLibrary("android-tree-sitter")
                val language = TSLanguageHtml.getInstance()
                if (language == null) {
                    lastError = "native: ${TSLanguageHtml.getError()}"
                    return null
                }
                fun asset(name: String): String {
                    return context.assets.open("$QUERIES/$name").bufferedReader().use { it.readText() }
                }
                HtmlLanguageSpec(
                    language = language,
                    highlights = asset("highlights.scm"),
                    blocks = asset("blocks.scm"),
                    brackets = asset("brackets.scm"),
                )
            } catch (e: Throwable) {
                lastError = "${e.javaClass.simpleName}: ${e.message}"
                null
            }
        }
    }
}
