package com.blacksquircle.ui.treesitter.php

import android.content.Context
import android.graphics.drawable.Drawable
import com.itsaky.androidide.treesitter.TSLanguage
import io.github.rosemoe.sora.editor.ts.TsLanguageSpec

/**
 * Tree-sitter specification for PHP: grammar + highlight, code block and bracket queries.
 */
class PhpLanguageSpec private constructor(
    language: TSLanguage,
    highlights: String,
    blocks: String,
    brackets: String,
    /** Gutter icon shown on lines with syntax errors, or null when it can't be loaded. */
    val errorIcon: Drawable?,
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

        private const val QUERIES = "tree-sitter-queries/php"

        /**
         * @return the spec, or `null` when the native grammar can't be loaded or a query is invalid.
         * Callers should fall back to another highlighter in that case.
         */
        fun create(context: Context): PhpLanguageSpec? {
            return try {
                // android-tree-sitter's own JNI library must be loaded before any TSQuery/TSParser is created
                System.loadLibrary("android-tree-sitter")
                val language = TSLanguagePhp.getInstance()
                if (language == null) {
                    lastError = "native: ${TSLanguagePhp.getError()}"
                    return null
                }
                fun asset(name: String): String {
                    return context.assets.open("$QUERIES/$name").bufferedReader().use { it.readText() }
                }
                PhpLanguageSpec(
                    language = language,
                    highlights = asset("highlights.scm"),
                    blocks = asset("blocks.scm"),
                    brackets = asset("brackets.scm"),
                    errorIcon = runCatching {
                        context.getDrawable(R.drawable.ic_syntax_warning)?.mutate()
                    }.getOrNull(),
                )
            } catch (e: Throwable) {
                lastError = "${e.javaClass.simpleName}: ${e.message}"
                null
            }
        }
    }
}
