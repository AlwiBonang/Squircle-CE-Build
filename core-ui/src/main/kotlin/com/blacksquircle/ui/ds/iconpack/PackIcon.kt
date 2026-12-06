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

package com.blacksquircle.ui.ds.iconpack

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.util.Log
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.caverock.androidsvg.SVG
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Draws a file icon of an imported icon pack (svg or png) in its original colors.
 * The icon is rendered lazily off the main thread and cached in memory.
 *
 * @param path absolute path of the icon file
 * @param fallback is shown if the icon file can't be rendered
 */
@Composable
fun PackIcon(
    path: String,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    alpha: Float = 1f,
    fallback: @Composable () -> Unit = {},
) {
    val sizePx = with(LocalDensity.current) { size.roundToPx() }
    val key = "$path@$sizePx"

    var bitmap by remember(key) { mutableStateOf(PackIconCache.get(key)) }
    var failed by remember(key) { mutableStateOf(false) }

    if (bitmap == null && !failed) {
        LaunchedEffect(key) {
            val loaded = withContext(Dispatchers.IO) { PackIconLoader.load(path, sizePx) }
            if (loaded != null) {
                bitmap = loaded
            } else {
                failed = true
            }
        }
    }

    val image = bitmap
    when {
        image != null -> Image(
            bitmap = image,
            contentDescription = null,
            alpha = alpha,
            modifier = modifier.size(size),
        )
        failed -> fallback()
        else -> Spacer(modifier.size(size))
    }
}

/**
 * In-memory cache of the rendered icons, limited by size in bytes.
 */
object PackIconCache {

    private const val MAX_BYTES = 8 * 1024 * 1024

    private val cache = object : LruCache<String, ImageBitmap>(MAX_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap): Int {
            return value.width * value.height * 4
        }
    }

    fun get(key: String): ImageBitmap? = cache.get(key)

    fun put(key: String, value: ImageBitmap) {
        cache.put(key, value)
    }

    /** Must be called when the files of an icon pack are replaced or removed. */
    fun clear() {
        cache.evictAll()
    }
}

internal object PackIconLoader {

    fun load(path: String, sizePx: Int): ImageBitmap? {
        val key = "$path@$sizePx"
        PackIconCache.get(key)?.let { return it }

        val file = File(path)
        if (!file.isFile) return null

        val bitmap: Bitmap? = try {
            when (file.extension.lowercase()) {
                "svg" -> renderSvg(file, sizePx)
                else -> decodeRaster(file, sizePx)
            }
        } catch (e: Exception) {
            Log.w("PackIcon", "Can't render icon ${file.name}: ${e.message}")
            null
        }
        if (bitmap == null) return null

        val image = bitmap.asImageBitmap()
        PackIconCache.put(key, image)
        return image
    }

    private fun renderSvg(file: File, sizePx: Int): Bitmap {
        val svg = file.inputStream().use { SVG.getFromInputStream(it) }

        // The icon must scale to the requested size, so it needs a viewBox.
        if (svg.getDocumentViewBox() == null) {
            val width = svg.getDocumentWidth()
            val height = svg.getDocumentHeight()
            svg.setDocumentViewBox(
                0f,
                0f,
                if (width > 0f) width else sizePx.toFloat(),
                if (height > 0f) height else sizePx.toFloat(),
            )
        }
        svg.setDocumentWidth(sizePx.toFloat())
        svg.setDocumentHeight(sizePx.toFloat())

        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        svg.renderToCanvas(Canvas(bitmap))
        return bitmap
    }

    private fun decodeRaster(file: File, sizePx: Int): Bitmap? {
        val decoded = BitmapFactory.decodeFile(file.path) ?: return null
        return if (decoded.width == sizePx && decoded.height == sizePx) {
            decoded
        } else {
            Bitmap.createScaledBitmap(decoded, sizePx, sizePx, true)
        }
    }
}
