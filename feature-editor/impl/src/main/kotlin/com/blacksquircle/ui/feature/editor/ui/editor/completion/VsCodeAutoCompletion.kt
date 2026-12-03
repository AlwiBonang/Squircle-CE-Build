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
import android.view.KeyEvent
import io.github.rosemoe.sora.event.EditorKeyEvent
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
 *  - the focused row shows its detail and an (i) button that toggles the documentation pane.
 */
internal class VsCodeAutoCompletion(
    private val codeEditor: CodeEditor,
) : EditorAutoCompletion(codeEditor) {

    /** `true` after Ctrl+Space until the widget closes; makes providers list everything. */
    @Volatile
    var manualTrigger: Boolean = false
        private set

    private val suggestAdapter = VsCodeSuggestAdapter(codeEditor.context)
    private var docsPopup: SuggestDocsPopup? = null
    private var docsExpanded = false
    private val bounds = Rect()
    private var listAbove = false

    init {
        setLayout(VsCodeSuggestLayout())
        suggestAdapter.onInfoClick = { toggleDocs() }
        setAdapter(suggestAdapter)
        setSelectFirstItemByDefault(true)
    }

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
    }
}
