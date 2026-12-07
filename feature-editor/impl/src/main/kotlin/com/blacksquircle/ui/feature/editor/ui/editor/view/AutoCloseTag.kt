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

package com.blacksquircle.ui.feature.editor.ui.editor.view

import com.blacksquircle.ui.feature.editor.ui.editor.completion.HtmlAutoClose
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.widget.CodeEditor
import timber.log.Timber

private const val MAX_LINES = 3000

/**
 * Adds the closing tag when the user types the `>` of an opening tag in an HTML (or PHP + HTML) file:
 * `<div class="a">|` becomes `<div class="a">|</div>`, with the cursor staying between the tags.
 *
 * Sora forbids changing the content while it reports a change, so the tag is added right after.
 */
internal fun CodeEditor.autoCloseTag(event: ContentChangeEvent, scope: String) {
    if (event.action != ContentChangeEvent.ACTION_INSERT || event.isCausedByUndoManager) return
    if (event.changedText.length != 1 || event.changedText[0] != '>') return
    if (!HtmlAutoClose.supports(scope)) return

    val line = event.changeEnd.line
    val column = event.changeEnd.column
    val php = HtmlAutoClose.isPhp(scope)
    post {
        try {
            val content = text
            if (line >= content.lineCount) return@post
            // The user kept typing, or moved the cursor, in the meantime.
            if (cursor.isSelected || cursor.leftLine != line || cursor.leftColumn != column) return@post

            val current = content.getLineString(line)
            if (column == 0 || column > current.length || current[column - 1] != '>') return@post

            val sb = StringBuilder()
            for (i in (line - MAX_LINES).coerceAtLeast(0) until line) {
                sb.append(content.getLineString(i)).append('\n')
            }
            sb.append(current, 0, column)

            val closing = HtmlAutoClose.closingTag(sb.toString(), current.substring(column), php) ?: return@post
            content.insert(line, column, closing)
            setSelection(line, column)
        } catch (e: Exception) {
            Timber.e(e, "Couldn't add the closing tag")
        }
    }
}
