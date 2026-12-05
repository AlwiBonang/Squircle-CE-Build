package com.blacksquircle.ui.treesitter.php

import android.os.Bundle
import io.github.rosemoe.sora.editor.ts.TsAnalyzeManager
import io.github.rosemoe.sora.editor.ts.TsLanguage
import io.github.rosemoe.sora.lang.completion.CompletionPublisher
import io.github.rosemoe.sora.langs.textmate.TextMateLanguage
import io.github.rosemoe.sora.langs.textmate.registry.ThemeRegistry
import io.github.rosemoe.sora.langs.textmate.registry.model.ThemeModel
import io.github.rosemoe.sora.text.CharPosition
import io.github.rosemoe.sora.text.ContentReference
import io.github.rosemoe.sora.lang.smartEnter.NewlineHandler

/**
 * PHP language that highlights, folds and matches brackets with tree-sitter, and delegates
 * everything else (completion, auto-indent, auto-close pairs) to the configured [TextMateLanguage].
 *
 * The delegate's own TextMate analyzer is never attached to the editor, so it doesn't run.
 */
class TsPhpLanguage(
    private val spec: PhpLanguageSpec,
    private val delegate: TextMateLanguage,
) : TsLanguage(spec, delegate.useTab(), { applyPhpTheme(currentTheme()) }),
    ThemeRegistry.ThemeChangeListener {

    override val analyzer: TsAnalyzeManager by lazy {
        PhpAnalyzeManager(spec, tsTheme, spec.errorIcon)
    }

    private val themeRegistry: ThemeRegistry? = runCatching { ThemeRegistry.getInstance() }.getOrNull()

    init {
        themeRegistry?.addListener(this)
    }

    override fun onChangeTheme(newTheme: ThemeModel) {
        runCatching { updateTheme { applyPhpTheme(newTheme.theme) } }
    }

    override fun requireAutoComplete(
        content: ContentReference,
        position: CharPosition,
        publisher: CompletionPublisher,
        extraArguments: Bundle,
    ) = delegate.requireAutoComplete(content, position, publisher, extraArguments)

    override fun getIndentAdvance(content: ContentReference, line: Int, column: Int) =
        delegate.getIndentAdvance(content, line, column)

    override fun useTab() = delegate.useTab()

    override fun getFormatter() = delegate.formatter

    override fun getSymbolPairs() = delegate.symbolPairs

    override fun getNewlineHandlers(): Array<NewlineHandler> =
    delegate.newlineHandlers ?: emptyArray()

    override fun destroy() {
        themeRegistry?.removeListener(this)
        delegate.destroy()
        super.destroy()
    }

    private companion object {
        fun currentTheme() = runCatching { ThemeRegistry.getInstance().currentThemeModel.theme }.getOrNull()
    }
}
