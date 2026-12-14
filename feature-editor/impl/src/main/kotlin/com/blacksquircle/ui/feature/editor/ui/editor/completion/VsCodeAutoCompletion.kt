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

import android.graphics.Rect
import android.os.SystemClock
import android.view.KeyEvent
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.event.EditorKeyEvent
import io.github.rosemoe.sora.event.SelectionChangeEvent
import io.github.rosemoe.sora.event.Unsubscribe
import io.github.rosemoe.sora.lang.completion.CompletionItem
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.component.EditorAutoCompletion
import timber.log.Timber

/**
 * Suggest widget that behaves like the one of VS Code:
 *
 *  - the first suggestion is always preselected, Up/Down wrap around, PageUp/PageDown jump a page;
 *  - Enter/Tab accept, Esc closes, Ctrl+Space opens the list manually (and toggles the details pane);
 *  - the list is aligned with the start of the word being completed and flips above the cursor
 *    when there is more room there;
 *  - the focused row shows its detail and an (i) button that toggles the documentation pane;
 *  - deleting characters (Backspace) keeps the list open and re-filters it, and brings it back when the caret
 *    is inside a word again or right after `.`, `->` or `::`, instead of closing it.
 */
internal class VsCodeAutoCompletion(
    private val codeEditor: CodeEditor,
) : EditorAutoCompletion(codeEditor) {

    /** `true` after Ctrl+Space until the widget closes; makes providers list everything. */
    @Volatile
    var manualTrigger: Boolean = false
        private set

    /**
     * Sora only requests completion after identifier characters. This says for the text of the line up to the caret
     * whether a just typed character that isn't one should request it anyway (`!` of Emmet, the `\` of a PHP namespace).
     */
    @Volatile
    var extraTrigger: ((String) -> Boolean)? = null

    private val suggestAdapter = VsCodeSuggestAdapter(codeEditor.context)
    private var docsPopup: SuggestDocsPopup? = null
    private var docsExpanded = false
    private val bounds = Rect()
    private var listAbove = false

    /** When the last single character was deleted; selection changes right after it must not close the list. */
    private var lastDeleteAt = 0L

    /** Runs a moment after the last deleted character, so quick repeated deletes make one request. */
    private val deleteRequest = Runnable { requestAfterDelete() }

    init {
        setLayout(VsCodeSuggestLayout())
        suggestAdapter.onInfoClick = { toggleDocs() }
        setAdapter(suggestAdapter)
        setSelectFirstItemByDefault(true)
    }

    // region Deleting

    override fun onContentChange(event: ContentChangeEvent, unsubscribe: Unsubscribe) {
        if (event.action == ContentChangeEvent.ACTION_DELETE && isEnabled && !event.isCausedByUndoManager) {
            val start = event.changeStart
            val end = event.changeEnd
            val singleChar = start.line == end.line && end.column - start.column == 1
            if (singleChar || (start.line == end.line && codeEditor.hasComposingText())) {
                lastDeleteAt = SystemClock.uptimeMillis()
                if (isShowing) {
                    // Keep the old list in place until the new one is ready.
                    runCatching { updateCompletionWindowPosition() }
                }
                codeEditor.removeCallbacks(deleteRequest)
                codeEditor.postDelayed(deleteRequest, DELETE_DELAY_MS)
                return
            }
        }
        super.onContentChange(event, unsubscribe)
        if (event.action == ContentChangeEvent.ACTION_INSERT && isEnabled && !event.isCausedByUndoManager) {
            requestForExtraTrigger(event)
        }
    }

    private fun requestForExtraTrigger(event: ContentChangeEvent) {
        val trigger = extraTrigger ?: return
        val start = event.changeStart
        val end = event.changeEnd
        if (start.line != end.line || end.column - start.column != 1) return
        if (codeEditor.cursor.isSelected) return
        val line = codeEditor.text.getLineString(end.line)
        if (end.column !in 1..line.length) return
        if (trigger(line.substring(0, end.column))) {
            requireCompletion()
        }
    }

    override fun onSelectionChange(event: SelectionChangeEvent, unsubscribe: Unsubscribe) {
        val justDeleted = SystemClock.uptimeMillis() - lastDeleteAt < DELETE_GRACE_MS
        if (justDeleted && !event.isSelected &&
            (event.cause == SelectionChangeEvent.CAUSE_IME || event.cause == SelectionChangeEvent.CAUSE_KEYBOARD_OR_CODE)
        ) {
            return // the caret only followed the deleted character
        }
        super.onSelectionChange(event, unsubscribe)
    }

    /** Suggestions for the word the caret is in now (VS Code shows them again while you delete inside a word). */
    private fun requestAfterDelete() {
        if (!isEnabled) return
        val cursor = codeEditor.cursor
        if (cursor.isSelected) return
        val column = cursor.leftColumn
        val line = codeEditor.text.getLineString(cursor.leftLine)
        if (column !in 1..line.length) {
            hide()
            return
        }
        // Inside a word, or right after a member operator (`.`, `->`, `::`) like when it was just typed.
        // The language providers decide what (if anything) to suggest there.
        if (isWordChar(line[column - 1]) || endsWithMemberOperator(line, column)) {
            requireCompletion()
        } else {
            hide()
        }
    }

    private fun endsWithMemberOperator(line: String, column: Int): Boolean {
        val before = line.substring(0, column)
        return when {
            before.endsWith("->") || before.endsWith("::") -> true // PHP: $obj->, Foo::
            before.endsWith("..") -> false // ranges, spread
            before.endsWith(".") -> true // obj.
            else -> false
        }
    }

    private fun isWordChar(c: Char): Boolean {
        return c.isLetterOrDigit() || c == '_' || c == '$' || c == '-' || c == '\\' || c == '@'
    }

    // endregion

    // region Keyboard

    override fun onKeyEvent(event: EditorKeyEvent, unsubscribe: Unsubscribe) {
        if (event.eventType == EditorKeyEvent.Type.DOWN) {
            val ctrl = event.isCtrlPressed && !event.isAltPressed && !event.isShiftPressed
            if (ctrl && event.keyCode == KeyEvent.KEYCODE_SPACE) {
                if (isShowing) {
                    toggleDocs()
                } else {
                    manualTrigger = true
                    requireCompletion()
                }
                event.markAsConsumed()
                return
            }
            if (isShowing && !event.isCtrlPressed && !event.isAltPressed && !event.isShiftPressed) {
                when (event.keyCode) {
                    KeyEvent.KEYCODE_ESCAPE -> {
                        hide()
                        event.markAsConsumed()
                        return
                    }
                    KeyEvent.KEYCODE_PAGE_DOWN -> {
                        movePage(down = true)
                        event.markAsConsumed()
                        return
                    }
                    KeyEvent.KEYCODE_PAGE_UP -> {
                        movePage(down = false)
                        event.markAsConsumed()
                        return
                    }
                }
            }
        }
        super.onKeyEvent(event, unsubscribe)
    }

    override fun moveDown() {
        val count = suggestAdapter.count
        if (count == 0) return
        if (currentSelection + 1 >= count) {
            currentSelection = -1 // wrap to the first item
        }
        super.moveDown()
        refreshDocs()
    }

    override fun moveUp() {
        val count = suggestAdapter.count
        if (count == 0) return
        if (currentSelection <= 0) {
            currentSelection = count // wrap to the last item
        }
        super.moveUp()
        refreshDocs()
    }

    private fun movePage(down: Boolean) {
        val count = suggestAdapter.count
        if (count == 0) return
        val rows = (maxRows()).coerceAtLeast(2) - 1
        val target = if (down) currentSelection + rows else currentSelection - rows
        currentSelection = target.coerceIn(0, count - 1)
        suggestAdapter.notifyDataSetChanged()
        layout.ensureListPositionVisible(currentSelection, suggestAdapter.itemHeight)
        refreshDocs()
    }

    // endregion

    // region Window

    override fun updateCompletionWindowPosition(scrollEditor: Boolean) {
        try {
            positionWindow()
        } catch (e: Throwable) {
            // The list can be replaced by the completion thread while we measure it.
            Timber.e(e, "Couldn't position the suggest widget")
            runCatching { super.updateCompletionWindowPosition(scrollEditor) }
        }
    }

    private fun positionWindow() {
        val dp = codeEditor.dpUnit
        val rowHeight = suggestAdapter.itemHeight
        val cursor = codeEditor.cursor
        val line = cursor.rightLine
        val column = cursor.rightColumn

        val prefix = (if (suggestAdapter.count > 0) runCatching { suggestAdapter.getItem(0).prefixLength }.getOrDefault(0) else 0)
            .coerceIn(0, column)
        // Align with the start of the word, so the typed characters sit right above the labels.
        val anchorX = codeEditor.getCharOffsetX(line, column - prefix)
        val lineBottom = codeEditor.getCharOffsetY(line, column)
        val lineTop = lineBottom - codeEditor.rowHeight

        val width = minOf(360f * dp, codeEditor.width * 0.92f).toInt()
        val x = anchorX.toInt().coerceIn(0, (codeEditor.width - width).coerceAtLeast(0))

        val wanted = minOf(suggestAdapter.count.coerceAtLeast(1), MAX_ROWS) * rowHeight
        val spaceBelow = codeEditor.height - lineBottom
        val spaceAbove = lineTop
        listAbove = spaceBelow < wanted && spaceAbove > spaceBelow
        val room = (if (listAbove) spaceAbove else spaceBelow).toInt()
        val cap = minOf(wanted, (room / rowHeight) * rowHeight).coerceAtLeast(rowHeight.coerceAtMost(room))
        setMaxHeight(cap)

        val height = minOf(suggestAdapter.count * rowHeight, cap).coerceAtLeast(0)
        val y = if (listAbove) (lineTop - height).toInt() else lineBottom.toInt()

        setLocation(x + codeEditor.offsetX, y + codeEditor.offsetY)
        setSize(width, height)
        bounds.set(x, y, x + width, y + height)
        refreshDocs()
    }

    private fun maxRows(): Int {
        val rowHeight = suggestAdapter.itemHeight
        return if (rowHeight == 0) MAX_ROWS else (bounds.height() / rowHeight).coerceAtMost(MAX_ROWS)
    }

    override fun show() {
        super.show()
        // The base class shows the window with a small delay; refresh the details pane afterwards.
        if (docsExpanded) {
            codeEditor.postDelayedInLifecycle({ refreshDocs() }, 90)
        }
    }

    override fun hide() {
        codeEditor.removeCallbacks(deleteRequest)
        manualTrigger = false
        docsPopup?.dismiss()
        super.hide()
    }

    override fun dismiss() {
        docsPopup?.dismiss()
        super.dismiss()
    }

    override fun setEnabled(enabled: Boolean) {
        super.setEnabled(enabled)
        if (!enabled) docsPopup?.dismiss()
    }

    // endregion

    // region Details pane

    private fun toggleDocs() {
        docsExpanded = !docsExpanded
        refreshDocs()
    }

    private fun refreshDocs() {
        try {
            showDocs()
        } catch (e: Throwable) {
            Timber.e(e, "Couldn't refresh the details pane")
        }
    }

    private fun showDocs() {
        val popup = docsPopup ?: SuggestDocsPopup(codeEditor).also { docsPopup = it }
        if (!docsExpanded || !isShowing || currentSelection !in 0 until suggestAdapter.count) {
            popup.dismiss()
            return
        }
        val item: CompletionItem = suggestAdapter.getItem(currentSelection)
        val suggestion = (item as? VsCodeCompletionItem)?.suggestion
        popup.show(
            detail = suggestion?.detail ?: item.desc?.toString(),
            documentation = suggestion?.documentation ?: item.detail?.toString(),
            main = bounds,
            listAbove = listAbove,
            colors = codeEditor.colorScheme,
        )
    }

    // endregion

    private companion object {
        const val MAX_ROWS = 12

        /** Longer than Sora's 70 ms duplicate-request window, so a request after a delete is never dropped. */
        const val DELETE_DELAY_MS = 90L
        const val DELETE_GRACE_MS = 250L
    }
}
