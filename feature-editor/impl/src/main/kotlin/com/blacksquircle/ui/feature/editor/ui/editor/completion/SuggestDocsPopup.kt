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
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.graphics.ColorUtils
import io.github.rosemoe.sora.widget.CodeEditor
import io.github.rosemoe.sora.widget.schemes.EditorColorScheme

/**
 * The "details" pane of the suggest widget: signature in a code block followed by the documentation.
 * It is a separate window that sits right of (or left of / below) the list.
 */
internal class SuggestDocsPopup(private val editor: CodeEditor) {

    private val context: Context = editor.context
    private val density = context.resources.displayMetrics.density

    private val signatureView = TextView(context).apply {
        typeface = Typeface.MONOSPACE
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
        setPadding(dp(8), dp(6), dp(8), dp(6))
    }
    private val documentationView = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12f)
        setPadding(dp(8), dp(6), dp(8), dp(8))
    }
    private val content = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        addView(signatureView, LinearLayout.LayoutParams(-1, -2))
        addView(documentationView, LinearLayout.LayoutParams(-1, -2))
    }
    private val maxHeightPx = dp(220)
    private val scroll = object : ScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            super.onMeasure(
                widthMeasureSpec,
                MeasureSpec.makeMeasureSpec(maxHeightPx, MeasureSpec.AT_MOST),
            )
        }
    }.apply {
        isVerticalScrollBarEnabled = true
        overScrollMode = View.OVER_SCROLL_NEVER
        addView(content, ViewGroup.LayoutParams(-1, -2))
    }
    private val root = FrameLayout(context).apply {
        addView(scroll, FrameLayout.LayoutParams(-1, -2))
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: android.graphics.Outline) {
                outline.setRoundRect(0, 0, view.width, view.height, dp(3).toFloat())
            }
        }
        clipToOutline = true
    }
    private val window = PopupWindow(root, 0, 0, false).apply {
        isTouchable = true
        isOutsideTouchable = false
        inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
        isClippingEnabled = false
        if (Build.VERSION.SDK_INT >= 23) {
            setBackgroundDrawable(null)
        }
    }

    val isShowing: Boolean get() = window.isShowing

    /**
     * @param main bounds of the suggestion list in editor coordinates.
     * @param listAbove the list was placed above the cursor line (so the pane may not cover the line).
     */
    fun show(
        detail: String?,
        documentation: String?,
        main: Rect,
        listAbove: Boolean,
        colors: EditorColorScheme,
    ) {
        val sig = detail?.trim().orEmpty()
        val doc = documentation?.trim().orEmpty()
        if (sig.isEmpty() && doc.isEmpty()) {
            dismiss()
            return
        }
        applyColors(colors)
        signatureView.text = sig
        signatureView.visibility = if (sig.isEmpty()) View.GONE else View.VISIBLE
        documentationView.text = doc
        documentationView.visibility = if (doc.isEmpty()) View.GONE else View.VISIBLE

        val editorWidth = editor.width
        val minWidth = dp(180)
        val preferred = dp(280)
        val rightSpace = editorWidth - main.right
        val leftSpace = main.left

        val width: Int
        var x: Int
        var below = false
        when {
            rightSpace >= minWidth -> {
                width = minOf(preferred, rightSpace)
                x = main.right
            }
            leftSpace >= minWidth -> {
                width = minOf(preferred, leftSpace)
                x = main.left - width
            }
            else -> {
                width = main.width().coerceAtLeast(minWidth)
                x = main.left
                below = true
            }
        }
        root.measure(
            View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(maxHeightPx, View.MeasureSpec.AT_MOST),
        )
        val height = root.measuredHeight
        val y = when {
            !below -> main.top
            listAbove -> main.top - height
            else -> main.bottom
        }
        x = x.coerceIn(0, (editorWidth - width).coerceAtLeast(0))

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

    fun dismiss() {
        if (window.isShowing) {
            try {
                window.dismiss()
            } catch (e: Exception) {
                // already gone
            }
        }
    }

    private fun applyColors(colors: EditorColorScheme) {
        val background = colors.getColor(EditorColorScheme.COMPLETION_WND_BACKGROUND)
        val border = colors.getColor(EditorColorScheme.COMPLETION_WND_CORNER)
        val primary = colors.getColor(EditorColorScheme.COMPLETION_WND_TEXT_PRIMARY)
        val secondary = colors.getColor(EditorColorScheme.COMPLETION_WND_TEXT_SECONDARY)
        root.background = GradientDrawable().apply {
            setColor(background)
            cornerRadius = dp(3).toFloat()
            setStroke(dp(1), border)
        }
        val codeBackground = ColorUtils.blendARGB(background, primary, 0.08f)
        signatureView.setBackgroundColor(codeBackground)
        signatureView.setTextColor(primary)
        documentationView.setTextColor(secondary)
    }

    private fun dp(value: Int): Int = (value * density).toInt()
}
