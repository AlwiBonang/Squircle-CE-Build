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

package com.blacksquircle.ui.core.provider.typeface

import android.graphics.Typeface
import android.os.Build
import com.blacksquircle.ui.core.settings.SettingsManager

object TypefaceProvider {

    val DEFAULT: Typeface
        get() = Typeface.MONOSPACE
}

/**
 * Returns a typeface with the requested numeric font weight (100 = thin, 400 = normal, 700 = bold).
 * Arbitrary weights are supported from Android 9; older versions fall back to normal/bold.
 */
fun Typeface.withFontWeight(weight: Int): Typeface {
    val safeWeight = weight.coerceIn(SettingsManager.MIN_FONT_WEIGHT, SettingsManager.MAX_FONT_WEIGHT)
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        Typeface.create(this, safeWeight, false)
    } else {
        val style = if (safeWeight >= 600) Typeface.BOLD else Typeface.NORMAL
        Typeface.create(this, style)
    }
}