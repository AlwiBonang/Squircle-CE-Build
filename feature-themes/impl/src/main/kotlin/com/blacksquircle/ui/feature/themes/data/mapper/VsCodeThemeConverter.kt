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

package com.blacksquircle.ui.feature.themes.data.mapper

import com.blacksquircle.ui.feature.themes.api.model.ImportedTheme
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull

/**
 * Converts a VS Code color theme (`*-color-theme.json`, JSONC allowed) into the JSON format
 * used by Squircle CE (`global.*` UI colors, `editor.*` editor colors and TextMate `tokenColors`).
 *
 * Files that already use the Squircle format pass through unchanged: every key that is already
 * present (and is a valid color) wins over the value derived from VS Code keys.
 *
 * Pure Kotlin on purpose (no android.graphics) so it can be covered by plain JVM unit tests.
 * All colors in the output are written in Android order: `#RRGGBB` or `#AARRGGBB`.
 */
internal object VsCodeThemeConverter {

    private val prettyJson = Json { prettyPrint = true }

    class Result(
        val name: String,
        val author: String,
        /** Converted theme, ready to be written to the themes directory. */
        val json: String,
        val preview: ImportedTheme,
    )

    // region Public API

    fun convert(raw: String): Result = convert(parseRoot(raw))

    fun convert(root: JsonObject): Result {

        val name = root["name"]?.stringOrNull()?.trim()?.takeIf { it.isNotEmpty() }
            ?: throw IllegalArgumentException("Theme name is missing")
        val author = (root["author"] ?: root["publisher"])?.stringOrNull()?.trim()
            ?.takeIf { it.isNotEmpty() }
            ?: "VS Code"

        val srcColors = root["colors"] as? JsonObject
            ?: throw IllegalArgumentException(
                if (root.containsKey("include")) {
                    "This theme inherits from another file (\"include\"). " +
                        "Merge it with its base theme first"
                } else {
                    "Theme colors are missing"
                }
            )
        val srcTokens = root["tokenColors"] as? JsonArray
            ?: throw IllegalArgumentException(
                "Theme tokenColors are missing (only JSON themes with a tokenColors array are supported)"
            )

        // Normalize every color to Android order, drop values that are not colors at all.
        val palette = HashMap<String, Int>()
        for ((key, value) in srcColors) {
            val color = value.stringOrNull()?.let(::parseColor) ?: continue
            palette[key] = color
        }

        val type = resolveType(root["type"]?.stringOrNull(), palette)
        val isDark = type == "dark"

        val background = palette["editor.background"]
            ?: if (isDark) 0xFF1E1E1E.toInt() else 0xFFFFFFFF.toInt()
        val foreground = palette["editor.foreground"]
            ?: palette["foreground"]
            ?: if (isDark) 0xFFD4D4D4.toInt() else 0xFF333333.toInt()
        val bg = background.opaque()
        val fg = flatten(foreground, bg)

        fun pick(vararg keys: String): Int? {
            for (key in keys) {
                val color = palette[key] ?: continue
                return flatten(color, bg)
            }
            return null
        }

        // global.* — the app UI palette
        val primary = pick("global.colorPrimary", "button.background", "focusBorder",
            "activityBarBadge.background", "textLink.foreground")
            ?: if (isDark) 0xFFFF8000.toInt() else 0xFF3E73B9.toInt()
        val outline = pick("global.colorOutline", "panel.border", "sideBar.border",
            "editorGroup.border", "contrastBorder")
            ?: blend(bg, fg, 0.15f)
        val bgPrimary = pick("global.colorBackgroundPrimary") ?: bg
        val bgSecondary = pick("global.colorBackgroundSecondary", "sideBar.background",
            "activityBar.background", "editorGroupHeader.tabsBackground")
            ?: blend(bg, fg, 0.05f)
        val bgTertiary = pick("global.colorBackgroundTertiary", "input.background",
            "editorWidget.background", "tab.inactiveBackground")
            ?: blend(bg, fg, 0.10f)
        val textPrimary = pick("global.colorTextAndIconPrimary", "foreground") ?: fg
        val textInverse = pick("global.colorTextAndIconPrimaryInverse", "button.foreground")
            ?: contrastOn(primary)
        val textSecondary = pick("global.colorTextAndIconSecondary", "descriptionForeground")
            ?: blend(bg, textPrimary, 0.70f)
        val textDisabled = pick("global.colorTextAndIconDisabled", "disabledForeground")
            ?: blend(bg, textPrimary, 0.40f)
        val textAdditional = pick("global.colorTextAndIconAdditional", "editorWarning.foreground",
            "list.warningForeground", "terminal.ansiYellow")
            ?: if (isDark) 0xFFFFBB33.toInt() else 0xFF8CCEF7.toInt()
        val textSuccess = pick("global.colorTextAndIconSuccess", "terminal.ansiGreen",
            "gitDecoration.addedResourceForeground", "testing.iconPassed")
            ?: if (isDark) 0xFF71D98C.toInt() else 0xFF008860.toInt()
        val textError = pick("global.colorTextAndIconError", "errorForeground",
            "editorError.foreground", "terminal.ansiRed")
            ?: if (isDark) 0xFFE45356.toInt() else 0xFFCD0000.toInt()

        val out = LinkedHashMap<String, String>()
        out["global.colorPrimary"] = primary.toHex()
        out["global.colorOutline"] = outline.toHex()
        out["global.colorBackgroundPrimary"] = bgPrimary.toHex()
        out["global.colorBackgroundSecondary"] = bgSecondary.toHex()
        out["global.colorBackgroundTertiary"] = bgTertiary.toHex()
        out["global.colorTextAndIconPrimary"] = textPrimary.toHex()
        out["global.colorTextAndIconPrimaryInverse"] = textInverse.toHex()
        out["global.colorTextAndIconSecondary"] = textSecondary.toHex()
        out["global.colorTextAndIconDisabled"] = textDisabled.toHex()
        out["global.colorTextAndIconAdditional"] = textAdditional.toHex()
        out["global.colorTextAndIconSuccess"] = textSuccess.toHex()
        out["global.colorTextAndIconError"] = textError.toHex()

        // editor.* — keys read by SquircleScheme. Alpha is kept here (selection, line highlight).
        fun editor(key: String, vararg vsCodeKeys: String, fallback: Int) {
            val own = palette[key]
            val color = own
                ?: vsCodeKeys.firstNotNullOfOrNull { palette[it] }
                ?: fallback
            out[key] = color.toHex()
        }
        editor("editor.background", fallback = background)
        editor("editor.foreground", fallback = foreground)
        editor("editor.whitespace", "editorWhitespace.foreground",
            fallback = blend(bg, fg, 0.25f))
        editor("editor.cursor", "editorCursor.foreground", fallback = fg)
        editor("editor.handle", fallback = primary)
        editor("editor.selection.background", "editor.selectionBackground",
            fallback = blend(bg, primary, 0.30f))
        editor("editor.currentLine.background", "editor.lineHighlightBackground",
            fallback = blend(bg, fg, 0.06f))
        editor("editor.highlightedDelimiters.background", "editorBracketMatch.background",
            fallback = blend(bg, fg, 0.20f))
        editor("editor.highlightedDelimiters.foreground", fallback = fg)
        editor("editor.matchHighlight.background", "editor.wordHighlightBackground",
            "editor.findMatchHighlightBackground", fallback = blend(bg, primary, 0.25f))
        editor("editor.lineNumber.divider", fallback = outline)
        editor("editor.lineNumber.background", "editorGutter.background", fallback = bg)
        editor("editor.lineNumber.foreground", "editorLineNumber.foreground",
            fallback = blend(bg, fg, 0.40f))
        editor("editor.lineNumber.activeForeground", "editorLineNumber.activeForeground",
            fallback = fg)
        editor("editor.indentGuide.background", "editorIndentGuide.background1",
            "editorIndentGuide.background", fallback = blend(bg, fg, 0.12f))
        editor("editor.indentGuide.activeBackground", "editorIndentGuide.activeBackground1",
            "editorIndentGuide.activeBackground", fallback = blend(bg, fg, 0.30f))
        editor("editor.popupWindow.corner", "editorSuggestWidget.border", "editorWidget.border",
            fallback = outline)
        editor("editor.popupWindow.background", "editorSuggestWidget.background",
            "editorWidget.background", fallback = bgSecondary)
        editor("editor.popupWindow.activeBackground", "editorSuggestWidget.selectedBackground",
            "list.activeSelectionBackground", fallback = blend(bg, fg, 0.14f))

        val tokens = normalizeTokens(srcTokens, out["editor.background"]!!, out["editor.foreground"]!!)

        val converted = buildJsonObject {
            put("name", JsonPrimitive(name))
            put("author", JsonPrimitive(author))
            put("type", JsonPrimitive(type))
            put("colors", buildJsonObject {
                for ((key, value) in out) put(key, JsonPrimitive(value))
            })
            put("tokenColors", tokens)
        }
        val json = prettyJson.encodeToString(JsonObject.serializer(), converted)

        return Result(
            name = name,
            author = author,
            json = json,
            preview = toImportedTheme(id = "", root = converted),
        )
    }

    /** True when [root] is a ready-to-load Squircle theme (nothing left to convert). */
    fun isConverted(raw: String): Boolean {
        return runCatching {
            val colors = parseRoot(raw)["colors"] as? JsonObject ?: return false
            colors.containsKey("global.colorBackgroundPrimary") &&
                colors.containsKey("editor.whitespace")
        }.getOrDefault(false)
    }

    /** Builds the preview model of an already converted theme file. */
    fun toImportedTheme(id: String, root: JsonObject, fileName: String? = null): ImportedTheme {
        val colors = root["colors"] as? JsonObject ?: JsonObject(emptyMap())
        val tokens = root["tokenColors"] as? JsonArray ?: JsonArray(emptyList())

        fun color(key: String, fallback: Int): Int {
            return colors[key]?.stringOrNull()?.let(::parseColor) ?: fallback
        }

        val fg = color("editor.foreground", 0xFFFFFFFF.toInt())
        val bg = color("editor.background", 0xFF000000.toInt())
        return ImportedTheme(
            id = id,
            name = root["name"]?.stringOrNull()?.takeIf { it.isNotBlank() } ?: fileName.orEmpty(),
            author = root["author"]?.stringOrNull() ?: "Imported",
            textColor = fg,
            backgroundColor = bg,
            numberColor = tokenForeground(tokens, "constant.numeric", fg),
            operatorColor = tokenForeground(tokens, "keyword.operator", fg),
            keywordColor = tokenForeground(tokens, "keyword", fg),
            variableColor = tokenForeground(tokens, "variable", fg),
            functionColor = tokenForeground(tokens, "entity.name.function", fg),
            stringColor = tokenForeground(tokens, "string", fg),
            commentColor = tokenForeground(tokens, "comment", fg),
        )
    }

    /**
     * Removes `italic` from the `fontStyle` of every token rule. An emptied value is kept as ""
     * so that it still resets a style inherited from an earlier rule. Returns [raw] unchanged
     * if the text cannot be parsed.
     */
    fun stripItalics(raw: String): String {
        return runCatching {
            val root = parseRoot(raw)
            val tokens = root["tokenColors"] as? JsonArray ?: return raw
            val fixedTokens = tokens.map { token ->
                val rule = token as? JsonObject ?: return@map token
                val settings = rule["settings"] as? JsonObject ?: return@map token
                val style = settings["fontStyle"]?.stringOrNull() ?: return@map token
                val kept = style.split(' ', '\t').filter { it.isNotEmpty() && it != "italic" }
                val fixedSettings = LinkedHashMap<String, JsonElement>(settings)
                fixedSettings["fontStyle"] = JsonPrimitive(kept.joinToString(" "))
                val fixedRule = LinkedHashMap<String, JsonElement>(rule)
                fixedRule["settings"] = JsonObject(fixedSettings)
                JsonObject(fixedRule)
            }
            val fixedRoot = LinkedHashMap<String, JsonElement>(root)
            fixedRoot["tokenColors"] = JsonArray(fixedTokens)
            Json.encodeToString(JsonObject.serializer(), JsonObject(fixedRoot))
        }.getOrDefault(raw)
    }

    fun parseRoot(raw: String): JsonObject {
        val element = try {
            Json.parseToJsonElement(stripJsonc(raw))
        } catch (e: Exception) {
            throw IllegalArgumentException("Not a valid JSON theme file", e)
        }
        return element as? JsonObject
            ?: throw IllegalArgumentException("Not a valid JSON theme file")
    }

    // endregion

    // region JSONC

    /**
     * VS Code themes are JSONC: they may contain `//` and `/* */` comments, trailing commas
     * and a BOM. Strings are copied verbatim so `"http://..."` and `"#fff // x"` stay intact.
     */
    fun stripJsonc(input: String): String {
        val src = input.removePrefix("\uFEFF")
        val sb = StringBuilder(src.length)
        var i = 0
        var inString = false
        while (i < src.length) {
            val c = src[i]
            if (inString) {
                sb.append(c)
                if (c == '\\' && i + 1 < src.length) {
                    sb.append(src[i + 1])
                    i += 2
                    continue
                }
                if (c == '"') inString = false
                i++
                continue
            }
            when {
                c == '"' -> {
                    inString = true
                    sb.append(c)
                    i++
                }
                c == '/' && i + 1 < src.length && src[i + 1] == '/' -> {
                    while (i < src.length && src[i] != '\n') i++
                }
                c == '/' && i + 1 < src.length && src[i + 1] == '*' -> {
                    i += 2
                    while (i + 1 < src.length && !(src[i] == '*' && src[i + 1] == '/')) i++
                    i += 2
                }
                else -> {
                    sb.append(c)
                    i++
                }
            }
        }
        return removeTrailingCommas(sb.toString())
    }

    private fun removeTrailingCommas(src: String): String {
        val sb = StringBuilder(src.length)
        var inString = false
        var i = 0
        while (i < src.length) {
            val c = src[i]
            if (inString) {
                sb.append(c)
                if (c == '\\' && i + 1 < src.length) {
                    sb.append(src[i + 1])
                    i += 2
                    continue
                }
                if (c == '"') inString = false
                i++
                continue
            }
            if (c == '"') {
                inString = true
                sb.append(c)
            } else if (c == ',') {
                var j = i + 1
                while (j < src.length && src[j].isWhitespace()) j++
                val next = src.getOrNull(j)
                if (next != '}' && next != ']') sb.append(c)
            } else {
                sb.append(c)
            }
            i++
        }
        return sb.toString()
    }

    // endregion

    // region Tokens

    private fun normalizeTokens(
        tokens: JsonArray,
        editorBackground: String,
        editorForeground: String,
    ): JsonArray {
        val result = ArrayList<JsonElement>()
        var hasDefault = false
        for (token in tokens) {
            val obj = token as? JsonObject ?: continue
            val settings = obj["settings"] as? JsonObject ?: continue
            val fixed = LinkedHashMap<String, JsonElement>()
            for ((key, value) in settings) {
                if (key == "foreground" || key == "background") {
                    val color = value.stringOrNull()?.let(::parseColor) ?: continue
                    fixed[key] = JsonPrimitive(color.toHex())
                } else {
                    fixed[key] = value
                }
            }
            if (fixed.isEmpty()) continue
            if (!obj.containsKey("scope")) hasDefault = true
            val entry = LinkedHashMap<String, JsonElement>()
            for ((key, value) in obj) {
                entry[key] = if (key == "settings") JsonObject(fixed) else value
            }
            result += JsonObject(entry)
        }
        if (!hasDefault) {
            // tm4e takes the default text colors from the first scope-less rule.
            result.add(
                0,
                buildJsonObject {
                    put("settings", buildJsonObject {
                        put("background", JsonPrimitive(editorBackground))
                        put("foreground", JsonPrimitive(editorForeground))
                    })
                }
            )
        }
        return JsonArray(result)
    }

    private fun tokenForeground(tokens: JsonArray, scope: String, fallback: Int): Int {
        fun scopesOf(token: JsonObject): List<String> {
            val element = token["scope"] ?: return emptyList()
            return when (element) {
                is JsonArray -> element.mapNotNull { it.stringOrNull() }
                else -> element.stringOrNull().orEmpty().split(',')
            }.map { it.trim() }
        }

        fun foreground(token: JsonObject): Int? {
            val value = (token["settings"] as? JsonObject)?.get("foreground")?.stringOrNull()
            return value?.let(::parseColor)
        }

        val objects = tokens.mapNotNull { it as? JsonObject }
        // Prefer an exact scope (or a child of it); otherwise accept any scope that mentions it.
        for (token in objects) {
            val match = scopesOf(token).any { it == scope || it.startsWith("$scope.") }
            if (match) foreground(token)?.let { return it }
        }
        for (token in objects) {
            val match = scopesOf(token).any { it.contains(scope, ignoreCase = true) }
            if (match) foreground(token)?.let { return it }
        }
        return fallback
    }

    // endregion

    // region Colors

    private fun resolveType(rawType: String?, palette: Map<String, Int>): String {
        when (rawType?.trim()?.lowercase()) {
            "dark", "hc", "hc-black" -> return "dark"
            "light", "hclight", "hc-light" -> return "light"
        }
        val bg = palette["editor.background"] ?: return "dark"
        return if (luminance(bg.opaque()) < 0.5f) "dark" else "light"
    }

    /**
     * Accepts `#RGB`, `#RGBA`, `#RRGGBB` and `#RRGGBBAA` (VS Code order, alpha last) and
     * returns an Android ARGB int. Returns null for anything else.
     */
    fun parseColor(value: String): Int? {
        val hex = value.trim().removePrefix("#")
        if (hex.isEmpty() || !hex.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            return null
        }
        val full = when (hex.length) {
            3 -> hex.map { "$it$it" }.joinToString("") + "FF"
            4 -> hex.map { "$it$it" }.joinToString("")
            6 -> hex + "FF"
            8 -> hex
            else -> return null
        }
        val r = full.substring(0, 2).toInt(16)
        val g = full.substring(2, 4).toInt(16)
        val b = full.substring(4, 6).toInt(16)
        val a = full.substring(6, 8).toInt(16)
        return (a shl 24) or (r shl 16) or (g shl 8) or b
    }

    /** `#RRGGBB` when opaque, otherwise `#AARRGGBB` (what android.graphics.Color expects). */
    fun Int.toHex(): String {
        val a = (this ushr 24) and 0xFF
        val rgb = this and 0xFFFFFF
        return if (a == 0xFF) {
            "#%06X".format(rgb)
        } else {
            "#%02X%06X".format(a, rgb)
        }
    }

    private fun Int.opaque(): Int = this or (0xFF shl 24)

    /** Composites a (possibly translucent) [color] onto an opaque [background]. */
    private fun flatten(color: Int, background: Int): Int {
        val a = (color ushr 24) and 0xFF
        if (a == 0xFF) return color
        val ratio = a / 255f
        return blend(background, color.opaque(), ratio)
    }

    private fun blend(background: Int, foreground: Int, amount: Float): Int {
        val ratio = amount.coerceIn(0f, 1f)
        fun mix(shift: Int): Int {
            val b = (background ushr shift) and 0xFF
            val f = (foreground ushr shift) and 0xFF
            return (b * (1f - ratio) + f * ratio).toInt().coerceIn(0, 255)
        }
        return (0xFF shl 24) or (mix(16) shl 16) or (mix(8) shl 8) or mix(0)
    }

    private fun luminance(color: Int): Float {
        val r = ((color ushr 16) and 0xFF) / 255f
        val g = ((color ushr 8) and 0xFF) / 255f
        val b = (color and 0xFF) / 255f
        return 0.2126f * r + 0.7152f * g + 0.0722f * b
    }

    private fun contrastOn(color: Int): Int {
        return if (luminance(color) > 0.55f) 0xFF000000.toInt() else 0xFFFFFFFF.toInt()
    }

    private fun JsonElement.stringOrNull(): String? {
        if (this is JsonNull) return null
        return (this as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    }

    // endregion
}
