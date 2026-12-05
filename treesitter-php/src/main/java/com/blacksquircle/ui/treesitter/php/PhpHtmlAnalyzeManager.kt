package com.blacksquircle.ui.treesitter.php

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import com.itsaky.androidide.treesitter.TSNode
import com.itsaky.androidide.treesitter.TSParser
import io.github.rosemoe.sora.lang.analysis.AnalyzeManager
import io.github.rosemoe.sora.lang.analysis.StyleReceiver
import io.github.rosemoe.sora.lang.analysis.StyleUpdateRange
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticDetail
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticRegion
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticsContainer
import io.github.rosemoe.sora.lang.styling.Span
import io.github.rosemoe.sora.lang.styling.Spans
import io.github.rosemoe.sora.lang.styling.Styles
import io.github.rosemoe.sora.lang.styling.TextStyle
import io.github.rosemoe.sora.lang.styling.line.LineSideIcon
import io.github.rosemoe.sora.text.CharPosition
import io.github.rosemoe.sora.text.ContentReference
import java.util.concurrent.Executors

/**
 * Forwards everything to the TextMate analyzer, then (1) strips the background colors from its
 * spans and (2) adds syntax-error diagnostics computed by tree-sitter.
 */
internal class PhpHtmlAnalyzeManager(
    private val inner: AnalyzeManager,
    private val spec: PhpLanguageSpec,
) : AnalyzeManager {

    private var receiver: StyleReceiver? = null
    private var content: ContentReference? = null
    private var latestStyles: Styles? = null

    @Volatile
    private var rows: Set<Int> = emptySet()

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "php-html-diagnostics").apply { isDaemon = true }
    }
    private var parser: TSParser? = null
    private var released = false

    private val parseTask = Runnable { startParse() }

    private val relay = object : StyleReceiver {

        override fun setStyles(sourceManager: AnalyzeManager, styles: Styles?) {
            setStyles(sourceManager, styles, null)
        }

        override fun setStyles(sourceManager: AnalyzeManager, styles: Styles?, action: Runnable?) {
            prepare(styles)
            receiver?.setStyles(this@PhpHtmlAnalyzeManager, styles) {
                action?.run()
                applyIcons(styles)
            }
        }

        override fun updateStyles(
            sourceManager: AnalyzeManager,
            styles: Styles,
            range: StyleUpdateRange,
        ) {
            prepare(styles)
            receiver?.updateStyles(this@PhpHtmlAnalyzeManager, styles, range)
        }

        override fun setDiagnostics(
            sourceManager: AnalyzeManager,
            diagnostics: DiagnosticsContainer?,
        ) {
            receiver?.setDiagnostics(this@PhpHtmlAnalyzeManager, diagnostics)
        }

        override fun setInlayHints(
            sourceManager: AnalyzeManager,
            inlayHints: io.github.rosemoe.sora.lang.styling.inlayHint.InlayHintsContainer?,
        ) {
            receiver?.setInlayHints(this@PhpHtmlAnalyzeManager, inlayHints)
        }

        override fun updateBracketProvider(
            sourceManager: AnalyzeManager,
            provider: io.github.rosemoe.sora.lang.brackets.BracketsProvider?,
        ) {
            receiver?.updateBracketProvider(this@PhpHtmlAnalyzeManager, provider)
        }
    }

    private fun prepare(styles: Styles?) {
        if (styles == null) return
        latestStyles = styles
        val spans = styles.spans
        if (spans != null && spans !is StripBackgroundSpans) {
            styles.spans = StripBackgroundSpans(spans)
        }
    }

    private fun applyIcons(styles: Styles?) {
        val icon = spec.errorIcon ?: return
        if (styles == null) return
        runCatching {
            styles.eraseAllLineStyles()
            rows.forEach { styles.addLineStyle(LineSideIcon(it, icon)) }
        }
    }

    override fun setReceiver(receiver: StyleReceiver?) {
        this.receiver = receiver
        inner.setReceiver(if (receiver == null) null else relay)
    }

    override fun reset(content: ContentReference, extraArguments: Bundle) {
        this.content = content
        inner.reset(content, extraArguments)
        scheduleParse()
    }

    override fun insert(start: CharPosition, end: CharPosition, insertedContent: CharSequence) {
        inner.insert(start, end, insertedContent)
        scheduleParse()
    }

    override fun delete(start: CharPosition, end: CharPosition, deletedContent: CharSequence) {
        inner.delete(start, end, deletedContent)
        scheduleParse()
    }

    override fun rerun() {
        inner.rerun()
        scheduleParse()
    }

    override fun destroy() {
        inner.destroy()
        release()
    }

    fun release() {
        released = true
        main.removeCallbacks(parseTask)
        receiver = null
        worker.execute {
            runCatching { parser?.close() }
            parser = null
        }
        worker.shutdown()
    }

    private fun scheduleParse() {
        if (released) return
        main.removeCallbacks(parseTask)
        main.postDelayed(parseTask, PARSE_DELAY_MS)
    }

    private fun startParse() {
        val ref = content ?: return
        if (released) return
        val text = runCatching {
            val sb = StringBuilder()
            for (i in 0 until ref.lineCount) {
                sb.append(ref.getLine(i)).append(ref.getLineSeparator(i))
            }
            sb.toString()
        }.getOrNull() ?: return
        runCatching { worker.execute { parse(text) } }
    }

    private fun parse(text: String) {
        val p = parser ?: TSParser.create().also {
            it.language = spec.language
            parser = it
        }
        val tree = runCatching { p.parseString(text) }.getOrNull() ?: return
        val regions = ArrayList<DiagnosticRegion>()
        val newRows = LinkedHashSet<Int>()
        runCatching {
            val spots = ArrayList<Pair<TSNode, Boolean>>()
            collect(tree.rootNode, spots)
            for ((i, spot) in spots.withIndex()) {
                val node = spot.first
                newRows.add(node.startPoint.row)
                var start = (node.startByte / 2).coerceIn(0, text.length)
                var end = (node.endByte / 2).coerceIn(start, text.length)
                if (end == start) {
                    if (start > 0) start-- else end = (end + 1).coerceAtMost(text.length)
                }
                val message = if (spot.second) "Missing \"${node.type}\"" else "Syntax error"
                regions += DiagnosticRegion(
                    start, end, DiagnosticRegion.SEVERITY_WARNING, i.toLong(),
                    DiagnosticDetail(message),
                )
            }
        }
        runCatching { tree.close() }

        main.post {
            if (released) return@post
            rows = newRows
            val container = DiagnosticsContainer().apply { addDiagnostics(regions) }
            receiver?.setDiagnostics(this, container)
            val styles = latestStyles
            if (styles != null) {
                applyIcons(styles)
                receiver?.setStyles(this, styles)
            }
        }
    }

    private fun collect(node: TSNode, out: MutableList<Pair<TSNode, Boolean>>) {
        if (out.size >= MAX_SPOTS) return
        when {
            node.isMissing -> out += node to true
            node.isError -> out += node to false
            node.hasErrors() -> for (i in 0 until node.childCount) collect(node.getChild(i), out)
        }
    }

    /** Removes background colors, so invalid code isn't painted (e.g. pink) by the theme. */
    private class StripBackgroundSpans(private val inner: Spans) : Spans by inner {

        override fun read(): Spans.Reader = StripReader(inner.read())
    }

    private class StripReader(private val inner: Spans.Reader) : Spans.Reader by inner {

        override fun getSpanAt(index: Int): Span = strip(inner.getSpanAt(index))

        override fun getSpansOnLine(line: Int): MutableList<Span> {
            val list = inner.getSpansOnLine(line)
            list.forEach { strip(it) }
            return list
        }

        private fun strip(span: Span): Span {
            val style = span.style
            if (TextStyle.getBackgroundColorId(style) != 0) {
                span.style = TextStyle.makeStyle(
                    TextStyle.getForegroundColorId(style),
                    0,
                    TextStyle.isBold(style),
                    TextStyle.isItalics(style),
                    TextStyle.isStrikeThrough(style),
                )
            }
            return span
        }
    }

    private companion object {
        const val MAX_SPOTS = 50
        const val PARSE_DELAY_MS = 400L
    }
}
