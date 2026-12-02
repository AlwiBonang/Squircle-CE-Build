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

import android.content.Context
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.AdapterView
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import io.github.rosemoe.sora.lang.completion.CompletionItem
import io.github.rosemoe.sora.widget.component.CompletionLayout
import io.github.rosemoe.sora.widget.component.EditorAutoCompletion
import io.github.rosemoe.sora.widget.component.EditorCompletionAdapter
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme

/** Height of one row of the suggest widget (VS Code: 22px). */
internal fun suggestRowHeight(context: Context): Int {
    return (22 * context.resources.displayMetrics.density).toInt()
}

/**
 * Container of the suggestion list: a rounded box with a 1dp border, like the suggest widget of VS Code.
 */
internal class VsCodeSuggestLayout : CompletionLayout {

    private lateinit var completion: EditorAutoCompletion
    private lateinit var root: FrameLayout
    private lateinit var listView: ListView

    override fun setEditorCompletion(completion: EditorAutoCompletion) {
        this.completion = completion
    }

    override fun inflate(context: Context): View {
        val density = context.resources.displayMetrics.density
        listView = ListView(context).apply {
            divider = null
            dividerHeight = 0
            selector = android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
            overScrollMode = View.OVER_SCROLL_NEVER
            isVerticalScrollBarEnabled = true
            isFocusable = false
            setPadding(0, 0, 0, 0)
            onItemClickListener = AdapterView.OnItemClickListener { _, _, position, _ ->
                try {
                    completion.select(position)
                } catch (e: Exception) {
                    completion.hide()
                }
            }
        }
        root = FrameLayout(context).apply {
            addView(listView, FrameLayout.LayoutParams(-1, -1))
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, 3 * density)
                }
            }
            clipToOutline = true
        }
        return root
    }

    override fun onApplyColorScheme(colorScheme: EditorColorScheme) {
        val density = root.resources.displayMetrics.density
        root.background = GradientDrawable().apply {
            cornerRadius = 3 * density
            setColor(colorScheme.getColor(EditorColorScheme.COMPLETION_WND_BACKGROUND))
        }
        // The border is a foreground so it stays on top of the (full-width) selected row.
        root.foreground = GradientDrawable().apply {
            cornerRadius = 3 * density
            setColor(Color.TRANSPARENT)
            setStroke(
                density.toInt().coerceAtLeast(1),
                colorScheme.getColor(EditorColorScheme.COMPLETION_WND_CORNER),
            )
        }
    }

    override fun getCompletionList(): AdapterView<*> = listView

    override fun setLoading(loading: Boolean) {
        // VS Code shows nothing while the list is computed; completion here is fast enough.
    }

    override fun ensureListPositionVisible(position: Int, incrementPixels: Int) {
        listView.post {
            if (position == 0 && incrementPixels == 0) {
                listView.setSelectionFromTop(0, 0)
                return@post
            }
            val height = listView.height
            if (height <= 0 || incrementPixels <= 0) return@post
            val first = listView.firstVisiblePosition
            val last = listView.lastVisiblePosition
            when {
                position <= first -> listView.setSelectionFromTop(position, 0)
                position >= last -> listView.setSelectionFromTop(position, height - incrementPixels)
            }
        }
    }
}

internal class VsCodeSuggestAdapter(private val appContext: Context) : EditorCompletionAdapter() {

    /** Invoked when the (i) icon of the focused row is tapped. */
    var onInfoClick: (() -> Unit)? = null

    override fun getItemHeight(): Int = suggestRowHeight(appContext)

    override fun getView(
        position: Int,
        convertView: View?,
        parent: ViewGroup,
        isCurrentCursorPosition: Boolean,
    ): View {
        val row = (convertView as? SuggestRow) ?: SuggestRow(appContext).also { r ->
            r.onInfoClick = { onInfoClick?.invoke() }
        }
        row.bind(getItem(position), isCurrentCursorPosition, colorScheme)
        return row
    }
}

/**
 * One row: `[icon] label labelDetail ........ detail [(i)]`.
 */
internal class SuggestRow(context: Context) : LinearLayout(context) {

    var onInfoClick: (() -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private val codicons = Codicons.typeface(context)

    private val iconView = TextView(context).apply {
        typeface = codicons
        gravity = Gravity.CENTER
        includeFontPadding = false
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
    }
    private val labelView = textView()
    private val labelDetailView = textView()
    private val detailView = textView().apply {
        gravity = Gravity.END or Gravity.CENTER_VERTICAL
        ellipsize = TextUtils.TruncateAt.START
    }
    private val infoView = TextView(context).apply {
        typeface = codicons
        gravity = Gravity.CENTER
        includeFontPadding = false
        text = Codicons.glyph(Codicons.INFO)
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14f)
        setOnClickListener { onInfoClick?.invoke() }
    }
    private var detailMaxWidth = -1

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        layoutParams = AbsListViewLayoutParams(-1, suggestRowHeight(context))
        setPadding(dp(6), 0, dp(4), 0)

        addView(iconView, LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(4) })
        val left = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(labelView, LayoutParams(-2, -2))
            addView(labelDetailView, LayoutParams(-2, -2).apply { marginStart = dp(2) })
        }
        addView(left, LayoutParams(0, -2, 1f))
        addView(detailView, LayoutParams(-2, -2).apply { marginStart = dp(8) })
        addView(infoView, LayoutParams(dp(22), dp(22)).apply { marginStart = dp(2) })
    }

    fun bind(item: CompletionItem, current: Boolean, colors: EditorColorScheme) {
        val suggestion = (item as? VsCodeCompletionItem)?.suggestion
        val kind = suggestion?.kind ?: item.kind.toSuggestKind()
        val background = colors.getColor(EditorColorScheme.COMPLETION_WND_BACKGROUND)
        val primary = colors.getColor(EditorColorScheme.COMPLETION_WND_TEXT_PRIMARY)
        val secondary = colors.getColor(EditorColorScheme.COMPLETION_WND_TEXT_SECONDARY)

        iconView.text = kind.glyphString
        iconView.setTextColor(SuggestPalette.iconColor(kind.tone, SuggestPalette.isDark(background)))

        labelView.text = styledLabel(item.label, item.deprecated)
        labelView.setTextColor(primary)

        val labelDetail = suggestion?.labelDetail
        labelDetailView.text = labelDetail.orEmpty()
        labelDetailView.setTextColor(secondary)
        labelDetailView.visibility = if (labelDetail.isNullOrEmpty()) View.GONE else View.VISIBLE

        val detail = suggestion?.detail ?: item.desc?.toString()
        val showDetail = current && !detail.isNullOrEmpty()
        detailView.text = detail.orEmpty()
        detailView.setTextColor(secondary)
        detailView.visibility = if (showDetail) View.VISIBLE else View.GONE

        val hasInfo = current && (suggestion != null &&
            (!suggestion.documentation.isNullOrBlank() || !suggestion.detail.isNullOrBlank()))
        infoView.setTextColor(secondary)
        infoView.visibility = if (hasInfo) View.VISIBLE else View.GONE

        setBackgroundColor(
            if (current) colors.getColor(EditorColorScheme.COMPLETION_WND_ITEM_CURRENT) else Color.TRANSPARENT,
        )
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val total = MeasureSpec.getSize(widthMeasureSpec)
        if (total > 0) {
            val max = total / 2
            if (max != detailMaxWidth) {
                detailMaxWidth = max
                detailView.maxWidth = max
            }
        }
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
    }

    /** Matched characters (marked by Sora with a colour span) become bold, like in VS Code. */
    private fun styledLabel(label: CharSequence, deprecated: Boolean): CharSequence {
        val builder = SpannableStringBuilder(label)
        for (span in builder.getSpans(0, builder.length, ForegroundColorSpan::class.java)) {
            builder.setSpan(
                StyleSpan(Typeface.BOLD),
                builder.getSpanStart(span),
                builder.getSpanEnd(span),
                android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE,
            )
        }
        if (deprecated && builder.isNotEmpty()) {
            builder.setSpan(StrikethroughSpan(), 0, builder.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return builder
    }

    private fun textView(): TextView = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13f)
        maxLines = 1
        isSingleLine = true
        ellipsize = TextUtils.TruncateAt.END
        includeFontPadding = false
    }

    private fun dp(value: Int): Int = (value * density).toInt()

    @Suppress("FunctionName")
    private fun AbsListViewLayoutParams(width: Int, height: Int): ViewGroup.LayoutParams {
        return android.widget.AbsListView.LayoutParams(width, height)
    }
}
