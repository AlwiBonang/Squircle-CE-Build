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
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.ColorUtils
import com.blacksquircle.ui.feature.editor.R

/**
 * Icon font of VS Code (`codicon.ttf`, CC-BY-4.0, © Microsoft Corporation).
 */
internal object Codicons {

    const val INFO = 0xea74
    const val CHEVRON_RIGHT = 0xeab6

    @Volatile
    private var cached: Typeface? = null

    fun typeface(context: Context): Typeface {
        cached?.let { return it }
        val loaded = try {
            ResourcesCompat.getFont(context.applicationContext, R.font.codicon)
        } catch (e: Exception) {
            null
        }
        return (loaded ?: Typeface.DEFAULT).also { cached = it }
    }

    fun glyph(codePoint: Int): String = String(Character.toChars(codePoint))
}

/**
 * Colours of the suggest widget icons (`symbolIcon.*Foreground` of the default VS Code themes).
 */
internal object SuggestPalette {

    fun isDark(background: Int): Boolean = ColorUtils.calculateLuminance(background) < 0.5

    fun iconColor(tone: IconTone, dark: Boolean): Int = when (tone) {
        IconTone.METHOD -> if (dark) Color.parseColor("#B180D7") else Color.parseColor("#652D90")
        IconTone.VARIABLE -> if (dark) Color.parseColor("#75BEFF") else Color.parseColor("#007ACC")
        IconTone.CLASS -> if (dark) Color.parseColor("#EE9D28") else Color.parseColor("#D67E00")
        IconTone.DEFAULT -> if (dark) Color.parseColor("#CCCCCC") else Color.parseColor("#616161")
    }
}
