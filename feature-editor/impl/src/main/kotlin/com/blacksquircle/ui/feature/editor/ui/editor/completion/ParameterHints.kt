/*
 * Copyright Squircle CE contributors.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.blacksquircle.ui.feature.editor.ui.editor.completion

import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.SpannableString
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.PopupWindow
import android.widget.TextView
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.event.EventReceiver
import io.github.rosemoe.sora.event.SelectionChangeEvent
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme
import timber.log.Timber
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Parameter hints (VS Code's "signature help"): after a function or method suggestion was accepted, a small
 * tooltip above the caret shows its signature and highlights the parameter that is being typed.
 *
 * The hint belongs to one call: it follows the caret while it stays inside the parentheses and goes away as soon
 * as the call is closed, the caret leaves it or the `(` is removed.
 */
internal class ParameterHints(private val editor: CodeEditor) {

    private val density = editor.context.resources.displayMetrics.density

    private val textView = TextView(editor.context).apply {
        typeface = Typeface.MONOSPACE
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
        setPadding(dp(8), dp(5), dp(8), dp(5))
        maxWidth = (editor.resources.displayMetrics.widthPixels * 0.92f).toInt()
    }
    private val window = PopupWindow(textView, -2, -2, false).apply {
        isTouchable = false
        isOutsideTouchable = false
        inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
        isClippingEnabled = false
        if (Build.VERSION.SDK_INT >= 23) {
            setBackgroundDrawable(null)
        }
    }

    /** Looks signatures up by name when `(` is typed by hand; `null` for languages without completion data. */
    var resolver: ScriptProvider? = null

    private var generation = 0

    private var signature: SnippetCompletionFactory.ParsedSignature? = null
    private var openLine = -1
    private var openColumn = -1
    private var activeIndex = -1

    init {
        editor.subscribeEvent(SelectionChangeEvent::class.java, EventReceiver { _, _ -> refresh() })
        editor.subscribeEvent(ContentChangeEvent::class.java, EventReceiver { event, _ ->
            onContentChange(event)
            refresh()
        })
        editor.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) = dismiss()
        })
    }

    /**
     * @param detail signature of the accepted suggestion, e.g. `function str_replace(search, replace, subject)`.
     * The caret has to be right after the `(` of the call that was just inserted.
     */
    fun show(detail: String?) {
        val parsed = detail?.let { SnippetCompletionFactory.parseSignature(it) }
        val cursor = editor.cursor
        if (parsed == null || parsed.parameters.isEmpty() || cursor.isSelected || cursor.leftColumn < 1) {
            dismiss()
            return
        }
        signature = parsed
        openLine = cursor.leftLine
        openColumn = cursor.leftColumn - 1
        activeIndex = -2 // force the first render
        refresh()
    }

    /** `(` typed (or auto-closed to `()`) right after a name: find that function's signature and show it. */
    private fun onContentChange(event: ContentChangeEvent) {
        val provider = resolver ?: return
        if (event.action != ContentChangeEvent.ACTION_INSERT) return
        val inserted = event.changedText.toString()
        if (inserted != "(" && inserted != "()") return

        val line = event.changeStart.line
        val column = event.changeStart.column
        val content = editor.text
        if (line !in 0 until content.lineCount || content.length > MAX_DOCUMENT) return
        val lineText = content.getLineString(line)
        if (column > lineText.length) return
        var start = column
        while (start > 0 && (lineText[start - 1].isLetterOrDigit() || lineText[start - 1] == '_' || lineText[start - 1] == '$')) {
            start--
        }
        if (start == column) return // `(` does not follow a name: grouping or a keyword-less expression
        val name = lineText.substring(start, column)

        // The provider reads the whole document, so it works on a snapshot taken here, off the UI thread.
        val doc = ListDocView(content.toString())
        val request = ++generation
        EXECUTOR.execute {
            val detail = try {
                provider.suggest(doc, line, column, true, null).items
                    .firstOrNull { item ->
                        item.label == name && item.kind in HINT_KINDS &&
                            SnippetCompletionFactory.parseSignature(item.detail.orEmpty())?.parameters?.isNotEmpty() == true
                    }?.detail
            } catch (e: Throwable) {
                Timber.e(e, "Couldn't resolve the signature of $name")
                null
            }
            if (detail != null) {
                editor.post { if (request == generation) activate(detail, line, column) }
            }
        }
    }

    private fun activate(detail: String, line: Int, column: Int) {
        val parsed = SnippetCompletionFactory.parseSignature(detail) ?: return
        val content = editor.text
        if (line !in 0 until content.lineCount) return
        val lineText = content.getLineString(line)
        if (column !in lineText.indices || lineText[column] != '(') return
        signature = parsed
        openLine = line
        openColumn = column
        activeIndex = -2
        refresh()
    }

    fun dismiss() {
        generation++
        signature = null
        activeIndex = -1
        if (window.isShowing) {
            try {
                window.dismiss()
            } catch (e: Exception) {
                // already gone
            }
        }
    }

    private fun refresh() {
        val parsed = signature ?: return
        try {
            val index = currentParameter()
            if (index == NONE) {
                dismiss()
                return
            }
            if (index != activeIndex) {
                activeIndex = index
                render(parsed, index)
            }
            position()
        } catch (e: Throwable) {
            Timber.e(e, "Couldn't update the parameter hints")
            dismiss()
        }
    }

    /** Index of the parameter the caret is in, or [NONE] when the caret is no longer inside the call. */
    private fun currentParameter(): Int {
        val content = editor.text
        val cursor = editor.cursor
        if (cursor.isSelected || openLine !in 0 until content.lineCount) return NONE
        val lineText = content.getLineString(openLine)
        if (openColumn !in lineText.indices || lineText[openColumn] != '(') return NONE

        val from = content.getCharIndex(openLine, openColumn + 1)
        val to = content.getCharIndex(cursor.leftLine, cursor.leftColumn)
        if (to < from || to - from > MAX_SCAN) return NONE
        return countArgument(content.subSequence(from, to))
    }

    private fun render(parsed: SnippetCompletionFactory.ParsedSignature, index: Int) {
        val colors = editor.colorScheme
        val background = colors.getColor(EditorColorScheme.COMPLETION_WND_BACKGROUND)
        val border = colors.getColor(EditorColorScheme.COMPLETION_WND_CORNER)
        val primary = colors.getColor(EditorColorScheme.COMPLETION_WND_TEXT_PRIMARY)
        val secondary = colors.getColor(EditorColorScheme.COMPLETION_WND_TEXT_SECONDARY)

        textView.background = GradientDrawable().apply {
            setColor(background)
            cornerRadius = dp(3).toFloat()
            setStroke(dp(1), border)
        }
        val text = SpannableString(parsed.text)
        text.setSpan(ForegroundColorSpan(secondary), 0, text.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        // Rest parameters (`*args`, `...args`) keep taking arguments, so the last one stays active.
        val active = parsed.parameters.getOrNull(index.coerceAtMost(parsed.parameters.lastIndex))
        if (active != null) {
            text.setSpan(ForegroundColorSpan(primary), active.first, active.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(StyleSpan(Typeface.BOLD), active.first, active.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        textView.text = text
    }

    private fun position() {
        val cursor = editor.cursor
        val lineBottom = editor.getCharOffsetY(cursor.leftLine, cursor.leftColumn)
        val lineTop = lineBottom - editor.rowHeight
        textView.measure(
            View.MeasureSpec.makeMeasureSpec(editor.width, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val width = textView.measuredWidth
        val height = textView.measuredHeight
        val x = editor.getCharOffsetX(openLine, openColumn)
            .toInt().coerceIn(0, (editor.width - width).coerceAtLeast(0))
        // Above the line so that it never covers the suggest widget, which opens below.
        val y = if (lineTop - height >= 0) (lineTop - height).toInt() else lineBottom.toInt()

        val location = IntArray(2)
        editor.getLocationOnScreen(location)
        val screenX = location[0] + x
        val screenY = location[1] + y
        if (window.isShowing) {
            window.update(screenX, screenY, width, height)
        } else {
            window.width = width
            window.height = height
            try {
                window.showAtLocation(editor, Gravity.NO_GRAVITY, screenX, screenY)
            } catch (e: Exception) {
                // The editor is not attached to a window (yet / anymore).
            }
        }
    }

    private fun dp(value: Int): Int = (value * density).toInt()

    companion object {
        /** One worker for all editors; it exits after 10 idle seconds, so nothing lingers (or pins an editor). */
        private val EXECUTOR = ThreadPoolExecutor(
            0, 1, 10L, TimeUnit.SECONDS, LinkedBlockingQueue(),
        ) { task -> Thread(task, "parameter-hints").apply { isDaemon = true } }

        private const val NONE = -1
        private const val MAX_SCAN = 4000
        private const val MAX_DOCUMENT = 500_000
        private val HINT_KINDS = setOf(SuggestKind.FUNCTION, SuggestKind.METHOD, SuggestKind.CONSTRUCTOR)

        /**
         * Number of top-level commas in [text] (the text between a call's `(` and the caret), which is the index of
         * the argument being typed; [NONE] when a `)` closes the call. Strings and nested brackets are skipped.
         */
        fun countArgument(text: CharSequence): Int {
            var depth = 0
            var commas = 0
            var quote = 0.toChar()
            var escaped = false
            for (char in text) {
                if (quote != 0.toChar()) {
                    if (escaped) escaped = false
                    else if (char == '\\') escaped = true
                    else if (char == quote) quote = 0.toChar()
                    continue
                }
                when (char) {
                    '\'', '"', '`' -> quote = char
                    '(', '[', '{' -> depth++
                    ')', ']', '}' -> {
                        depth--
                        if (depth < 0) return NONE
                    }
                    ',' -> if (depth == 0) commas++
                }
            }
            return commas
        }
    }
}
