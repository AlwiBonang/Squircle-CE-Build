package com.blacksquircle.ui.treesitter.php

import io.github.rosemoe.sora.lang.Language
import io.github.rosemoe.sora.lang.analysis.AnalyzeManager
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage

/**
 * PHP files that mix in HTML: TextMate (grammar "PHP (HTML)") provides the colors, exactly like
 * an .html file, while tree-sitter only checks the PHP syntax in the background and reports
 * problems as a warning icon in the gutter and a wavy underline. The background color that
 * TextMate would paint on invalid code is removed.
 */
class PhpHtmlLanguage(
    private val delegate: TextMateLanguage,
    spec: PhpLanguageSpec,
) : Language by delegate {

    private val manager by lazy { PhpHtmlAnalyzeManager(delegate.analyzeManager, spec) }

    override fun getAnalyzeManager(): AnalyzeManager = manager

    override fun destroy() {
        runCatching { manager.release() }
        delegate.destroy()
    }
}
