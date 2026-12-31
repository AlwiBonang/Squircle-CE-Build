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

package com.blacksquircle.ui.feature.editor.ui.editor.compose

import android.view.KeyEvent
import android.view.ViewGroup
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.blacksquircle.ui.core.extensions.showToast
import com.blacksquircle.ui.core.provider.typeface.withFontWeight
import com.blacksquircle.ui.feature.editor.R
import com.blacksquircle.ui.feature.editor.ui.editor.completion.DocumentLocation
import com.blacksquircle.ui.feature.editor.ui.editor.completion.PathCompletionService
import com.blacksquircle.ui.feature.editor.ui.editor.completion.PathSuggestSource
import com.blacksquircle.ui.feature.editor.ui.editor.completion.ProjectRoot
import com.blacksquircle.ui.feature.editor.ui.editor.model.EditorCommand
import com.blacksquircle.ui.feature.editor.ui.editor.model.EditorController
import com.blacksquircle.ui.feature.editor.ui.editor.model.EditorSettings
import com.blacksquircle.ui.feature.editor.ui.editor.view.CodeEditor
import com.blacksquircle.ui.feature.editor.ui.editor.view.SquircleScheme
import com.blacksquircle.ui.feature.editor.ui.editor.view.autoCloseTag
import com.blacksquircle.ui.feature.editor.ui.editor.view.createFromRegistry
import com.blacksquircle.ui.feature.editor.ui.editor.view.FormatResult
import com.blacksquircle.ui.feature.editor.ui.editor.view.deleteLine
import com.blacksquircle.ui.feature.editor.ui.editor.view.endOfLine
import com.blacksquircle.ui.feature.editor.ui.editor.view.formatCode
import com.blacksquircle.ui.feature.editor.ui.editor.view.moveDown
import com.blacksquircle.ui.feature.editor.ui.editor.view.moveUp
import com.blacksquircle.ui.feature.editor.ui.editor.view.nextWord
import com.blacksquircle.ui.feature.editor.ui.editor.view.previousWord
import com.blacksquircle.ui.feature.editor.ui.editor.view.selectLine
import com.blacksquircle.ui.feature.editor.ui.editor.view.startOfLine
import com.blacksquircle.ui.feature.editor.ui.editor.view.toggleCase
import io.github.rosemoe.sora.event.ContentChangeEvent
import io.github.rosemoe.sora.event.KeyBindingEvent
import io.github.rosemoe.sora.text.Content
import io.github.rosemoe.sora.util.regex.RegexBackrefGrammar
import io.github.rosemoe.sora.widget.EditorSearcher.SearchOptions
import io.github.rosemoe.sora.widget.component.EditorAutoCompletion
import io.github.rosemoe.sora.widget.subscribeAlways

@Composable
internal fun CodeEditor(
    content: Content,
    language: String,
    settings: EditorSettings,
    controller: EditorController,
    scrollX: Int = 0,
    scrollY: Int = 0,
    documentLocation: DocumentLocation? = null,
    pathCompletion: PathCompletionService? = null,
    suggestionsBlocked: Boolean = false,
    modifier: Modifier = Modifier,
    onContentChanged: () -> Unit = {},
    onShortcutPressed: (Boolean, Boolean, Boolean, Int) -> Unit = { _, _, _, _ -> },
) {
    val context = LocalContext.current
    val contentChangedState = rememberUpdatedState(onContentChanged)
    val shortcutPressedState = rememberUpdatedState(onShortcutPressed)
    val locationState = rememberUpdatedState(documentLocation)
    val autoCloseTagsState = rememberUpdatedState(settings.autoCloseTags)
    val languageState = rememberUpdatedState(language)
    val settingsState = rememberUpdatedState(settings)
    // Called from Sora's completion thread; the location may change (rename, save as) while the editor lives.
    val pathSource = remember(pathCompletion) {
        pathCompletion?.let { service ->
            PathSuggestSource { scope, line, column, manual ->
                locationState.value?.let { service.suggest(it, scope, line, column, manual) }
            }
        }
    }
    // Lets completion read the files around the edited one (includes, linked stylesheets). Local files only.
    val projectSource = remember(pathCompletion) {
        pathCompletion?.let { service ->
            val source: () -> ProjectRoot? = { locationState.value?.let { service.project(it) } }
            source
        }
    }
    val view = remember {
        CodeEditor(context).apply {
            // Enable Sora's native code-folding engine. Fold regions are supplied
            // by language analyzers and registered folding providers.
            setCodeFoldingEnabled(true)
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            )
            subscribeAlways<ContentChangeEvent> { event ->
                if (event.action != ContentChangeEvent.ACTION_SET_NEW_TEXT) {
                    contentChangedState.value()
                }
                if (autoCloseTagsState.value) {
                    autoCloseTag(event, languageState.value)
                }
            }
            subscribeAlways<KeyBindingEvent> { event ->
                if (event.action == KeyEvent.ACTION_DOWN) {
                    val ctrl = event.isCtrlPressed
                    val shift = (event.metaState and KeyEvent.META_SHIFT_ON) != 0
                    val alt = (event.metaState and KeyEvent.META_ALT_ON) != 0
                    if (ctrl || alt) {
                        event.intercept()
                        shortcutPressedState.value(ctrl, shift, alt, event.keyCode)
                    }
                }
            }
            colorScheme = SquircleScheme.create()
        }
    }
    val appliedState = remember(view) { AppliedEditorState() }
    AndroidView(
        factory = { view },
        update = { editor ->
            // AndroidView.update also runs while animated IME insets are changing.
            // Do not repeat expensive native editor mutations on every animation frame.
            if (appliedState.settings != settings) {
                val typeface = settings.fontType.withFontWeight(settings.fontWeight)
                editor.setTextSize(settings.fontSize)
                editor.isWordwrap = settings.wordWrap
                editor.props.stickyScroll = settings.stickyScroll
                editor.isScalable = settings.pinchZoom
                editor.isLineNumberEnabled = settings.lineNumbers
                editor.isHighlightCurrentLine = settings.highlightCurrentLine
                editor.isHighlightBracketPair = settings.highlightMatchingDelimiters
                editor.isBlockLineEnabled = settings.highlightCodeBlocks
                editor.isBracketPairColorization = settings.bracketPairColorization
                editor.setCodeFoldingEnabled(settings.codeFolding)
                editor.isEditable = !settings.readOnly
                editor.tabWidth = settings.tabWidth
                editor.typefaceText = typeface
                editor.typefaceLineNumber = typeface
                editor.isLigatureEnabled = settings.ligatures
                editor.isDisableSoftKbdIfHardKbdAvailable = !settings.softKeyboard
                editor.setShowInvisibleChars(settings.showInvisibleChars)
                appliedState.settings = settings
            }

            if (appliedState.language != language || appliedState.settingsForLanguage != settings) {
                val editorLanguage = editor.createFromRegistry(
                    language = language,
                    codeCompletion = settings.codeCompletion,
                    autoIndentation = settings.autoIndentation,
                    autoClosePairs = settings.autoClosePairs,
                    useTab = !settings.useSpacesInsteadOfTabs,
                    tabSize = settings.tabWidth,
                    pathCompletion = pathSource,
                    project = projectSource,
                )
                editor.setEditorLanguage(editorLanguage)
                editor.setBracketColorizationLanguage(language)
                appliedState.language = language
                appliedState.settingsForLanguage = settings
            }

            // Sora mutates the active Content instance while editing. Re-applying the same
            // instance resets editor state and can interrupt the IME composing region.
            if (appliedState.content !== content) {
                editor.setText(content)
                appliedState.content = content
            }

            if (appliedState.scrollX != scrollX || appliedState.scrollY != scrollY) {
                editor.scrollTo(scrollX, scrollY)
                appliedState.scrollX = scrollX
                appliedState.scrollY = scrollY
            }
        },
        onRelease = CodeEditor::release,
        modifier = modifier,
    )
    // The suggest list is a separate PopupWindow floating above the whole app, so it must be closed by hand
    // when something else (the Explorer drawer) takes over the screen.
    LaunchedEffect(suggestionsBlocked) {
        if (suggestionsBlocked) {
            view.getComponent(EditorAutoCompletion::class.java).hide()
        }
    }
    LaunchedEffect(Unit) {
        controller.commands.collect { command ->
            when (command) {
                is EditorCommand.Cut -> view.cutText()
                is EditorCommand.Copy -> view.copyText()
                is EditorCommand.Paste -> view.pasteText()

                is EditorCommand.SelectAll -> view.selectAll()
                is EditorCommand.SelectLine -> view.selectLine()
                is EditorCommand.DeleteLine -> view.deleteLine()
                is EditorCommand.DuplicateLine -> view.duplicateLine()
                is EditorCommand.ToggleCase -> view.toggleCase()
                is EditorCommand.FormatCode -> {
                    val current = settingsState.value
                    val result = view.formatCode(
                        language = languageState.value,
                        useTabs = !current.useSpacesInsteadOfTabs,
                        tabSize = current.tabWidth,
                    )
                    when (result) {
                        FormatResult.FORMATTED -> context.showToast(textRes = R.string.editor_format_done)
                        FormatResult.UNCHANGED -> context.showToast(textRes = R.string.editor_format_unchanged)
                        FormatResult.UNSUPPORTED -> context.showToast(textRes = R.string.editor_format_unsupported)
                    }
                }

                is EditorCommand.PreviousWord -> view.previousWord()
                is EditorCommand.NextWord -> view.nextWord()
                is EditorCommand.StartOfLine -> view.startOfLine()
                is EditorCommand.EndOfLine -> view.endOfLine()
                is EditorCommand.MoveUp -> view.moveUp()
                is EditorCommand.MoveDown -> view.moveDown()

                is EditorCommand.Insert -> {
                    if (view.isFocused) {
                        view.pasteText(command.text)
                    }
                }
                is EditorCommand.IndentOrTab -> {
                    if (view.isFocused) {
                        view.indentOrCommitTab()
                    }
                }

                is EditorCommand.Find -> {
                    try {
                        val type = when {
                            command.searchState.regex -> SearchOptions.TYPE_REGULAR_EXPRESSION
                            command.searchState.wordsOnly -> SearchOptions.TYPE_WHOLE_WORD
                            else -> SearchOptions.TYPE_NORMAL
                        }
                        val searchOptions = SearchOptions(
                            /* type = */ type,
                            /* caseInsensitive = */ !command.searchState.matchCase,
                            /* regexBackrefGrammar = */ RegexBackrefGrammar.DEFAULT,
                        )
                        val findText = command.searchState.findText
                        if (findText.isNotEmpty()) {
                            view.searcher.search(findText, searchOptions)
                        } else {
                            view.searcher.stopSearch()
                        }
                    } catch (e: Exception) {
                        // ignored
                    }
                }
                is EditorCommand.Replace -> {
                    if (view.searcher.hasQuery()) {
                        view.searcher.replaceCurrentMatch(command.replacement)
                    }
                }
                is EditorCommand.ReplaceAll -> {
                    if (view.searcher.hasQuery()) {
                        view.searcher.replaceAll(command.replacement)
                    }
                }
                is EditorCommand.GoToLine -> {
                    val lineNumber = minOf(view.lineCount - 1, maxOf(0, command.line))
                    view.setSelection(lineNumber, 0)
                }
                is EditorCommand.PreviousMatch -> {
                    if (view.searcher.hasQuery()) {
                        view.searcher.gotoPrevious()
                    }
                }
                is EditorCommand.NextMatch -> {
                    if (view.searcher.hasQuery()) {
                        view.searcher.gotoNext()
                    }
                }
                is EditorCommand.StopSearch -> {
                    if (view.searcher.hasQuery()) {
                        view.searcher.stopSearch()
                    }
                }
            }
        }
    }
}

/** Tracks values already applied to the native editor to keep IME animation frames cheap. */
private class AppliedEditorState {
    var settings: EditorSettings? = null
    var settingsForLanguage: EditorSettings? = null
    var language: String? = null
    var content: Content? = null
    var scrollX: Int? = null
    var scrollY: Int? = null
}
