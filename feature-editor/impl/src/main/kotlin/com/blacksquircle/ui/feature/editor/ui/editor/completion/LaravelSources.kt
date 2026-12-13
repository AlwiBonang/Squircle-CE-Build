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

/** What a Laravel string argument names. */
internal enum class LaravelKind { ROUTE, VIEW, CONFIG, ENV }

/** @property typed the text of the string literal in front of the caret (what an accepted item replaces) */
internal class LaravelContext(val kind: LaravelKind, val typed: String)

/**
 * Finds out whether the caret is inside the first string argument of a Laravel helper:
 * `route('`, `view('`, `config('`, `env('`, `Route::has('`, `@include('`, `redirect()->route('` and friends.
 */
internal object LaravelContextDetector {

    private const val START = """(?:^|[^\w$>:])"""
    private const val ARG = """\s*\(\s*['"]([^'"]*)$"""

    private val RULES = listOf(
        LaravelKind.ROUTE to safeRegex(
            """(?:${START}(?:route|to_route)|->\s*(?:route|routeIs)|\bRoute::(?:has|is|currentRouteNamed)|\bURL::route)$ARG""",
        ),
        LaravelKind.VIEW to safeRegex(
            """(?:${START}view|->\s*(?:view|markdown)|\bView::(?:make|exists)|@(?:include|includeIf|extends|each|component))$ARG""",
        ),
        LaravelKind.CONFIG to safeRegex(
            """(?:${START}config|\bConfig::(?:get|has|string|integer|float|boolean|array|set))$ARG""",
        ),
        LaravelKind.ENV to safeRegex(
            """(?:${START}env|\bEnv::get)$ARG""",
        ),
    )

    /** @param before the text of the line in front of the caret */
    fun detect(before: String): LaravelContext? {
        for ((kind, regex) in RULES) {
            val match = regex.find(before) ?: continue
            return LaravelContext(kind, match.groupValues[1])
        }
        return null
    }
}

/**
 * Reads what Laravel files declare: route names, config keys and `.env` keys. Plain text in, plain data out, so it
 * runs (and is tested) on the JVM.
 */
internal object LaravelSources {

    class RouteInfo(val name: String, val method: String, val uri: String)

    private class Call(val name: String, val args: String, val argsStart: Int, val end: Int)

    private const val MAX_DEPTH = 8
    private val RESOURCE_ACTIONS = listOf(
        Triple("index", "GET", ""),
        Triple("create", "GET", "/create"),
        Triple("store", "POST", ""),
        Triple("show", "GET", "/{id}"),
        Triple("edit", "GET", "/{id}/edit"),
        Triple("update", "PUT|PATCH", "/{id}"),
        Triple("destroy", "DELETE", "/{id}"),
    )
    private val VERBS = setOf("get", "post", "put", "patch", "delete", "options", "any", "match", "view", "redirect", "permanentRedirect")
    private val RE_STRING = safeRegex("""['"]([^'"]*)['"]""")
    private val RE_RETURN = safeRegex("""\breturn\s*(?:\[|array\s*\()""")
    private val RE_ENV = safeRegex("""^\s*(?:export\s+)?([A-Za-z_][A-Za-z0-9_.]*)\s*=""")

    // ---------------------------------------------------------------------------------------------
    // routes
    // ---------------------------------------------------------------------------------------------

    /** Named routes of a routes file, with the name/URI prefixes of the `Route::...->group()` blocks they are in. */
    fun parseRoutes(text: String): List<RouteInfo> {
        val out = ArrayList<RouteInfo>()
        parseBlock(text, 0, text.length, "", "", out, 0)
        return out
    }

    private fun parseBlock(text: String, from: Int, to: Int, namePrefix: String, uriPrefix: String, out: MutableList<RouteInfo>, depth: Int) {
        if (depth > MAX_DEPTH) return
        var i = from
        while (i < to) {
            val at = text.indexOf("Route::", i)
            if (at < 0 || at >= to) return

            val chain = ArrayList<Call>()
            var cursor = at + "Route::".length
            while (true) {
                val call = readCall(text, cursor) ?: break
                chain.add(call)
                val next = skipSpace(text, call.end, text.length)
                if (text.startsWith("->", next)) {
                    cursor = skipSpace(text, next + 2, text.length)
                } else {
                    break
                }
            }
            if (chain.isEmpty()) {
                i = at + "Route::".length
                continue
            }
            i = chain.last().end

            val group = chain.lastOrNull { it.name == "group" }
            if (group != null) {
                val open = text.indexOf('{', group.argsStart)
                val bodyStart = if (open in group.argsStart until group.end) open else -1
                if (bodyStart >= 0) {
                    val bodyEnd = matchClose(text, bodyStart)
                    val groupName = chain.filter { it.name == "name" || it.name == "as" }.joinToString("") { firstString(it.args) }
                    val groupUri = chain.filter { it.name == "prefix" }.joinToString("") { joinUri("", firstString(it.args)) }
                    val end = if (bodyEnd < 0) to else minOf(bodyEnd, to)
                    parseBlock(text, bodyStart + 1, end, namePrefix + groupName, joinUri(uriPrefix, groupUri), out, depth + 1)
                    i = maxOf(i, end)
                }
                continue
            }

            val names = chain.filter { it.name == "name" || it.name == "as" }.joinToString("") { firstString(it.args) }
            val resource = chain.firstOrNull { it.name == "resource" || it.name == "apiResource" }
            val route = chain.firstOrNull { it.name in VERBS }
            if (resource != null) {
                addResource(resource, chain, namePrefix, uriPrefix, out)
            } else if (route != null && names.isNotEmpty()) {
                val uri: String
                val method: String
                if (route.name == "match") {
                    val strings = RE_STRING.findAll(route.args).map { it.groupValues[1] }.toList()
                    method = strings.dropLast(1).joinToString("|") { it.uppercase() }.ifEmpty { "MATCH" }
                    uri = strings.lastOrNull().orEmpty()
                } else {
                    method = route.name.uppercase()
                    uri = firstString(route.args)
                }
                out.add(RouteInfo(namePrefix + names, method, joinUri(uriPrefix, uri)))
            }
        }
    }

    private fun addResource(resource: Call, chain: List<Call>, namePrefix: String, uriPrefix: String, out: MutableList<RouteInfo>) {
        val base = firstString(resource.args).trim('/')
        if (base.isEmpty()) return
        val only = chain.firstOrNull { it.name == "only" }?.let { stringsOf(it.args) }
        val except = chain.firstOrNull { it.name == "except" }?.let { stringsOf(it.args) }
        val api = resource.name == "apiResource"
        for ((action, method, suffix) in RESOURCE_ACTIONS) {
            if (api && (action == "create" || action == "edit")) continue
            if (only != null && action !in only) continue
            if (except != null && action in except) continue
            out.add(RouteInfo(namePrefix + base.replace('/', '.') + "." + action, method, joinUri(uriPrefix, base) + suffix))
        }
    }

    private fun firstString(args: String): String = RE_STRING.find(args)?.groupValues?.get(1).orEmpty()

    private fun stringsOf(args: String): List<String> = RE_STRING.findAll(args).map { it.groupValues[1] }.toList()

    private fun joinUri(prefix: String, uri: String): String {
        val left = prefix.trim('/')
        val right = uri.trim('/')
        val joined = listOf(left, right).filter { it.isNotEmpty() }.joinToString("/")
        return "/"
    }

    /** `name(args)` starting at [pos] (spaces allowed in front of the name and the parenthesis). */
    private fun readCall(text: String, pos: Int): Call? {
        var i = skipSpace(text, pos, text.length)
        val nameStart = i
        while (i < text.length && (text[i].isLetterOrDigit() || text[i] == '_')) i++
        if (i == nameStart) return null
        val name = text.substring(nameStart, i)
        i = skipSpace(text, i, text.length)
        if (i >= text.length || text[i] != '(') return null
        val close = matchClose(text, i)
        if (close < 0) return null
        return Call(name, text.substring(i + 1, close), i + 1, close + 1)
    }

    // ---------------------------------------------------------------------------------------------
    // config / env
    // ---------------------------------------------------------------------------------------------

    /** Dotted keys of a `config/<file>.php` file: the file name itself and every key of the returned array. */
    fun parseConfigKeys(text: String, fileKey: String): List<String> {
        val out = ArrayList<String>()
        out.add(fileKey)
        val match = RE_RETURN.find(text) ?: return out
        readArray(text, match.range.last, fileKey, out, 0)
        return out
    }

    private fun readArray(text: String, open: Int, prefix: String, out: MutableList<String>, depth: Int) {
        val close = matchClose(text, open)
        val end = if (close < 0) text.length else close
        var i = open + 1
        while (i < end) {
            i = skipSpace(text, i, end)
            if (i >= end) break
            val c = text[i]
            if (c == ',') {
                i++
                continue
            }
            var next = i
            if (c == '\'' || c == '"') {
                val stringEnd = skipString(text, i)
                var j = skipSpace(text, stringEnd, end)
                if (text.startsWith("=>", j)) {
                    val key = text.substring(i + 1, maxOf(i + 1, stringEnd - 1))
                    j = skipSpace(text, j + 2, end)
                    val full = "$prefix.$key"
                    if (key.isNotEmpty() && key.none { it.isWhitespace() }) out.add(full)
                    val nested = when {
                        j < end && text[j] == '[' -> j
                        text.startsWith("array", j) -> text.indexOf('(', j).takeIf { it in j until end && text.substring(j + 5, it).isBlank() } ?: -1
                        else -> -1
                    }
                    if (nested >= 0 && depth < MAX_DEPTH) readArray(text, nested, full, out, depth + 1)
                    next = skipExpression(text, j, end)
                } else {
                    next = skipExpression(text, i, end)
                }
            } else {
                next = skipExpression(text, i, end)
            }
            i = if (next > i) next else i + 1
        }
    }

    /** Variable names of a `.env` style file (never the values: they are secrets). */
    fun parseEnvKeys(text: String): List<String> {
        val out = LinkedHashSet<String>()
        for (line in text.lineSequence()) {
            if (line.trimStart().startsWith("#")) continue
            RE_ENV.find(line)?.let { out.add(it.groupValues[1]) }
        }
        return out.toList()
    }

    // ---------------------------------------------------------------------------------------------
    // views
    // ---------------------------------------------------------------------------------------------

    /** `users/index.blade.php` -> `users.index`; `null` for files that are not views. */
    fun viewName(relativePath: String): String? {
        val path = relativePath.replace('\\', '/').trim('/')
        val base = when {
            path.endsWith(".blade.php") -> path.dropLast(".blade.php".length)
            path.endsWith(".php") -> path.dropLast(".php".length)
            else -> return null
        }
        if (base.isEmpty()) return null
        return base.replace('/', '.')
    }

    // ---------------------------------------------------------------------------------------------
    // tiny PHP scanner
    // ---------------------------------------------------------------------------------------------

    /** Index after the string literal that starts at [start]. */
    private fun skipString(text: String, start: Int): Int {
        val quote = text[start]
        var i = start + 1
        while (i < text.length) {
            val c = text[i]
            if (c == '\\') {
                i += 2
                continue
            }
            if (c == quote) return i + 1
            i++
        }
        return text.length
    }

    /** Skips whitespace and comments. */
    private fun skipSpace(text: String, start: Int, end: Int): Int {
        var i = start
        while (i < end) {
            val c = text[i]
            when {
                c.isWhitespace() -> i++
                text.startsWith("//", i) || (c == '#' && !text.startsWith("#[", i)) -> {
                    val lineEnd = text.indexOf('\n', i)
                    i = if (lineEnd < 0) end else lineEnd + 1
                }
                text.startsWith("/*", i) -> {
                    val close = text.indexOf("*/", i + 2)
                    i = if (close < 0) end else close + 2
                }
                else -> return i
            }
        }
        return minOf(i, end)
    }

    /** Index of the bracket that closes the one at [open], or -1. Strings and comments are skipped. */
    private fun matchClose(text: String, open: Int): Int {
        var depth = 0
        var i = open
        while (i < text.length) {
            val c = text[i]
            when {
                c == '\'' || c == '"' -> {
                    i = skipString(text, i)
                    continue
                }
                text.startsWith("//", i) || c == '#' -> {
                    val lineEnd = text.indexOf('\n', i)
                    if (lineEnd < 0) return -1
                    i = lineEnd + 1
                    continue
                }
                text.startsWith("/*", i) -> {
                    val close = text.indexOf("*/", i + 2)
                    if (close < 0) return -1
                    i = close + 2
                    continue
                }
                c == '(' || c == '[' || c == '{' -> depth++
                c == ')' || c == ']' || c == '}' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
            i++
        }
        return -1
    }

    /** Advances to the next top-level comma (or [end]), walking over nested brackets and strings. */
    private fun skipExpression(text: String, start: Int, end: Int): Int {
        var depth = 0
        var i = start
        while (i < end) {
            val c = text[i]
            when {
                c == '\'' || c == '"' -> {
                    i = skipString(text, i)
                    continue
                }
                text.startsWith("//", i) || c == '#' -> {
                    val lineEnd = text.indexOf('\n', i)
                    i = if (lineEnd < 0) end else lineEnd + 1
                    continue
                }
                text.startsWith("/*", i) -> {
                    val close = text.indexOf("*/", i + 2)
                    i = if (close < 0) end else close + 2
                    continue
                }
                c == '(' || c == '[' || c == '{' -> depth++
                c == ')' || c == ']' || c == '}' -> depth--
                c == ',' && depth <= 0 -> return i
            }
            i++
        }
        return minOf(i, end)
    }
}
