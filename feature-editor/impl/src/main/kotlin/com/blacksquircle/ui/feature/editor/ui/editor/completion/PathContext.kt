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

import com.blacksquircle.ui.feature.editor.data.model.LanguageScope

/** How the typed text is split into segments. */
internal enum class PathStyle {
    /** `./dir/file.ext` */
    SLASH,

    /** Python modules: `.pkg.module` / `pkg.module` */
    PY_MODULE,
}

/** What a leading `/` means in the current context. */
internal enum class SlashRoot {
    /** A real absolute path (still limited to the permitted workspace). */
    FILESYSTEM,

    /** Web style: `/css/app.css` is relative to the project root. */
    PROJECT,

    /** `__DIR__ . '/x.php'`: relative to the directory of the edited file. */
    FILE_DIR,
}

/**
 * A path the user is typing, found by [PathContextDetector].
 *
 * @property typed text between the opening delimiter and the cursor, exactly as typed.
 * @property specifier JS-like module specifier: bare names are packages, only `./` and `../` are paths.
 * @property joinSlash the path is appended to a directory expression (`__DIR__ . '...'`), so entries need a leading `/`.
 * @property fromImport Python `from pkg import name`: packages are final, no separator is appended.
 * @property preferred lower-case extensions (with the dot) that are most likely wanted here, listed first.
 */
internal class PathContext(
    val typed: String,
    val style: PathStyle = PathStyle.SLASH,
    val slashRoot: SlashRoot = SlashRoot.FILESYSTEM,
    val specifier: Boolean = false,
    val joinSlash: Boolean = false,
    val fromImport: Boolean = false,
    val preferred: Set<String> = emptySet(),
)

private typealias Matcher = (String) -> PathContext?

/**
 * Decides whether the cursor sits inside a file path and, if so, what the user has typed of it.
 *
 * Detection only looks at the text in front of the cursor on the current line, so it is cheap enough to run on
 * every keystroke. It is deliberately strict: ordinary code (`"hello"`, `a / b`, `import x from 'react'`) is never
 * treated as a path.
 */
internal object PathContextDetector {

    private const val MAX_LINE = 4_000
    private const val MAX_BACK = 512

    /** Characters that can't be part of a path being completed (URLs, templates, queries, interpolation...). */
    private const val BAD_CHARS = "\"'`<>|*?#\$\\{}:\r\n\t"

    private val JS_EXT = setOf(".js", ".mjs", ".cjs", ".jsx", ".ts", ".tsx", ".mts", ".cts", ".json", ".vue", ".svelte")
    private val CSS_EXT = setOf(".css", ".scss", ".sass", ".less")
    private val IMG_EXT = setOf(".png", ".jpg", ".jpeg", ".gif", ".svg", ".webp", ".ico", ".bmp", ".avif")
    private val FONT_EXT = setOf(".woff", ".woff2", ".ttf", ".otf", ".eot")
    private val MEDIA_EXT = setOf(".mp4", ".webm", ".ogg", ".mp3", ".wav", ".m4a", ".mov")
    private val PAGE_EXT = setOf(".html", ".htm", ".php", ".xhtml")
    private val PHP_EXT = setOf(".php", ".inc", ".phtml", ".php5")
    private val C_EXT = setOf(".h", ".hpp", ".hh", ".hxx", ".inc", ".def")

    private val HTML_ATTRS = setOf(
        "src", "href", "action", "formaction", "poster", "data", "background", "cite", "manifest",
        "longdesc", "usemap", "icon", "data-src", "data-href", "xlink:href",
    )
    private val XML_ATTRS = HTML_ATTRS + setOf(
        "location", "path", "file", "include", "schemalocation", "resource", "import", "source",
    )

    private val PATH_KEYS = setOf(
        "\$ref", "extends", "main", "module", "types", "typings", "browser", "bin", "file", "files", "path",
        "src", "source", "href", "icon", "image", "logo", "include", "includes", "exclude", "entry", "outdir",
        "rootdir", "baseurl", "script", "template", "templateurl", "styleurl", "favicon", "cwd", "dir",
        "directory", "output", "input", "schema", "config", "configfile", "import",
    )

    private val C_INCLUDE = safeRegex("""^\s*#\s*include(?:_next)?$""")
    private val FSHARP_LOAD = safeRegex("""^\s*#(?:load|r|I)$""")
    private val PY_FROM = safeRegex("""^\s*from\s+([.\w]*)$""")
    private val PY_FROM_IMPORT = safeRegex("""^\s*from\s+([.\w]+)\s+import\s+(?:[\w\s]*,\s*)?(\w*)$""")
    private val PY_IMPORT = safeRegex("""^\s*import\s+(?:[\w.]+\s*,\s*)*([\w.]*)$""")
    private val KV_BARE = safeRegex("""^\s*(?:-\s+)?["']?([\w.@/-]+)["']?\s*[=:]\s*([^\s"'<>|*?#\\:]*)$""")
    private val LATEX_COMMAND = safeRegex(
        """\\(?:input|include|includegraphics|includepdf|bibliography|addbibresource|lstinputlisting|subfile|import)$""",
    )
    private val MD_REFERENCE = safeRegex("""^\s*\[[^\]]+\]:\s*(\S*)$""")

    private class Call(
        val name: String,
        val specifier: Boolean = false,
        val slashRoot: SlashRoot = SlashRoot.FILESYSTEM,
        val preferred: Set<String> = emptySet(),
    )

    private fun calls(vararg names: String) = names.map { Call(it) }

    private val PHP_CALLS = listOf(
        "include", "include_once", "require", "require_once", "file_get_contents", "file_put_contents",
        "fopen", "readfile", "file_exists", "is_file", "is_dir",
    )

    private val CALLS: Map<String, List<Call>> = mapOf(
        LanguageScope.PYTHON to calls("open", "Path", "PurePath", "read_csv", "read_json", "read_excel"),
        LanguageScope.RUBY to listOf(
            Call("require_relative"), Call("require", specifier = true), Call("load", specifier = true),
        ),
        LanguageScope.LUA to calls("dofile", "loadfile"),
        LanguageScope.JULIA to calls("include"),
        LanguageScope.FORTRAN to calls("include"),
        LanguageScope.PERL to listOf(Call("require", specifier = true), Call("do", specifier = true)),
        LanguageScope.CLOJURE to calls("load-file"),
        LanguageScope.LISP to calls("load"),
        LanguageScope.RUST to calls("include_str!", "include_bytes!", "include!"),
        LanguageScope.JAVA to calls("File", "Paths.get", "Path.of", "FileReader", "FileInputStream", "FileWriter", "FileOutputStream"),
        LanguageScope.KOTLIN to calls("File", "Paths.get", "Path.of", "FileReader", "FileInputStream", "FileWriter", "FileOutputStream"),
        LanguageScope.GROOVY to calls("File", "Paths.get", "Path.of", "FileReader", "FileInputStream"),
        LanguageScope.GO to calls("os.Open", "os.ReadFile", "os.Create", "os.WriteFile", "ioutil.ReadFile"),
        LanguageScope.CSHARP to calls("File.ReadAllText", "File.ReadAllLines", "File.WriteAllText", "File.Open", "File.Exists"),
        LanguageScope.ZIG to listOf(Call("@import", specifier = true), Call("@embedFile")),
        LanguageScope.C to calls("fopen"),
        LanguageScope.CPP to calls("fopen"),
    )

    private val SHELL_COMMANDS = setOf(
        "source", ".", "cd", "ls", "cat", "bash", "sh", "python", "python3", "node", "vim", "nano", "less",
        "cp", "mv", "rm", "mkdir", "touch", "chmod",
    )
    private val BAT_COMMANDS = setOf("call", "cd", "type", "copy", "move", "del", "start", "more")
    private val MAKE_COMMANDS = setOf("include", "-include", "sinclude")

    private val chains = HashMap<String, List<Matcher>>()

    /** `true` when path completion makes sense for the language at all. */
    fun supports(scope: String): Boolean = scope != LanguageScope.TEXT

    /**
     * @param line text of the current line
     * @param column cursor position inside [line]
     * @return the path being typed, or `null` when the cursor is not inside a path
     */
    fun detect(scope: String, line: String, column: Int): PathContext? {
        if (!supports(scope)) return null
        val end = column.coerceIn(0, line.length)
        if (end == 0 || end > MAX_LINE) return null
        val before = line.substring(0, end)
        for (matcher in chainFor(scope)) {
            val found = matcher(before)
            if (found != null) return found
        }
        return null
    }

    // region Chains

    private fun chainFor(scope: String): List<Matcher> {
        synchronized(chains) {
            return chains.getOrPut(scope) { buildChain(scope) }
        }
    }

    private fun buildChain(scope: String): List<Matcher> = when (scope) {
        LanguageScope.HTML, LanguageScope.VUE -> listOf(
            { b -> htmlAttr(b, HTML_ATTRS) }, ::cssUrl, ::jsModule, ::generic,
        )
        LanguageScope.XML -> listOf({ b -> htmlAttr(b, XML_ATTRS) }, ::generic)
        LanguageScope.MARKDOWN -> listOf(::markdownLink, { b -> htmlAttr(b, HTML_ATTRS) }, ::generic)
        LanguageScope.PHP, LanguageScope.PHP_HTML, LanguageScope.BLADE -> listOf(::phpCall, { b -> htmlAttr(b, HTML_ATTRS) }, ::cssUrl, ::generic)
        LanguageScope.JAVASCRIPT, LanguageScope.TYPESCRIPT, LanguageScope.DART -> listOf(::jsModule, ::generic)
        LanguageScope.CSS -> listOf(::cssImport, ::cssUrl, ::generic)
        LanguageScope.PYTHON -> listOf(::pythonModule, { b -> callArg(b, CALLS.getValue(scope)) }, ::generic)
        LanguageScope.JSON -> listOf(::keyedQuoted, ::generic)
        LanguageScope.YAML, LanguageScope.TOML, LanguageScope.INI -> listOf(::keyedQuoted, ::keyedBare, ::generic, ::bare)
        LanguageScope.C, LanguageScope.CPP -> listOf(::cInclude, { b -> callArg(b, CALLS.getValue(scope)) }, ::generic)
        LanguageScope.FSHARP -> listOf(::fsharpLoad, ::generic)
        LanguageScope.DOCKER -> listOf(::dockerCopy, ::generic, ::bare)
        LanguageScope.SHELL -> listOf({ b -> command(b, SHELL_COMMANDS) }, ::generic, ::bare)
        LanguageScope.BAT -> listOf({ b -> command(b, BAT_COMMANDS) }, ::generic, ::bare)
        LanguageScope.MAKE -> listOf({ b -> command(b, MAKE_COMMANDS) }, ::generic, ::bare)
        LanguageScope.LATEX -> listOf(::latexCommand, ::generic, ::bare)
        else -> {
            val calls = CALLS[scope]
            if (calls != null) listOf({ b -> callArg(b, calls) }, ::generic) else listOf(::generic)
        }
    }

    // endregion

    // region Helpers

    private fun isIdentChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_' || c == '$'

    /** `true` when [head] ends with [word] and the word isn't the tail of a longer identifier. */
    private fun endsWithWord(head: String, word: String): Boolean {
        if (!head.endsWith(word)) return false
        val before = head.length - word.length - 1
        return before < 0 || !isIdentChar(head[before])
    }

    /** Index of the closest quote in front of the cursor, or -1. */
    private fun nearestQuote(before: String, quotes: String): Int {
        val stop = (before.length - MAX_BACK).coerceAtLeast(0)
        var i = before.length - 1
        while (i >= stop) {
            if (before[i] in quotes && (i == 0 || before[i - 1] != '\\')) return i
            i--
        }
        return -1
    }

    private fun plausible(typed: String, allowSpace: Boolean = true): Boolean {
        if (typed.length > 400 || typed.startsWith("//")) return false
        for (c in typed) {
            if (c in BAD_CHARS) return false
            if (!allowSpace && c.isWhitespace()) return false
        }
        return true
    }

    /** Text in front of the opening quote with a trailing `(` removed: `require (` -> `require`. */
    private fun callHead(before: String, quoteIndex: Int): String {
        var head = before.substring(0, quoteIndex).trimEnd()
        if (head.endsWith("(")) head = head.dropLast(1).trimEnd()
        return head
    }

    // endregion

    // region Matchers

    /** `<tag src="..."`, `href='...'` and friends. */
    private fun htmlAttr(before: String, attrs: Set<String>): PathContext? {
        val q = nearestQuote(before, "\"'")
        if (q < 0) return null
        val typed = before.substring(q + 1)
        if (!plausible(typed)) return null

        var i = q - 1
        while (i >= 0 && before[i].isWhitespace()) i--
        if (i < 0 || before[i] != '=') return null
        i--
        while (i >= 0 && before[i].isWhitespace()) i--
        val nameEnd = i + 1
        while (i >= 0 && (before[i].isLetterOrDigit() || before[i] == '-' || before[i] == '_' || before[i] == ':')) i--
        var name = before.substring(i + 1, nameEnd).lowercase()
        name = name.removePrefix("v-bind:").removePrefix(":")
        if (name !in attrs) return null

        val lt = before.lastIndexOf('<', q)
        val tag = if (lt >= 0 && before.indexOf('>', lt) !in 0 until q) {
            before.substring(lt + 1, q).takeWhile { it.isLetterOrDigit() || it == '-' }.lowercase()
        } else {
            ""
        }
        return PathContext(typed, slashRoot = SlashRoot.PROJECT, preferred = htmlHint(tag, name))
    }

    private fun htmlHint(tag: String, attr: String): Set<String> = when {
        tag == "script" && attr == "src" -> JS_EXT
        tag == "link" && attr == "href" -> CSS_EXT
        tag == "img" || tag == "picture" || attr == "poster" -> IMG_EXT
        tag == "video" || tag == "audio" || tag == "source" || tag == "track" -> MEDIA_EXT + IMG_EXT
        (tag == "a" && attr == "href") || tag == "iframe" || tag == "form" || attr == "action" -> PAGE_EXT
        else -> emptySet()
    }

    /** `url(...)` with or without quotes. */
    private fun cssUrl(before: String): PathContext? {
        val idx = before.lastIndexOf("url(", ignoreCase = true)
        if (idx < 0) return null
        if (idx > 0 && (isIdentChar(before[idx - 1]) || before[idx - 1] == '-')) return null
        val inner = before.substring(idx + 4)
        if (inner.contains(')')) return null
        val body = inner.trimStart()
        val quote = body.firstOrNull()?.takeIf { it == '"' || it == '\'' }
        val typed = if (quote != null) body.substring(1) else body
        if (quote != null && typed.contains(quote)) return null
        if (quote == null && typed.any { it.isWhitespace() }) return null
        if (!plausible(typed)) return null
        return PathContext(typed, slashRoot = SlashRoot.PROJECT, preferred = IMG_EXT + FONT_EXT)
    }

    /** `@import "..."`, `@use '...'`, `@forward "..."`. */
    private fun cssImport(before: String): PathContext? {
        val q = nearestQuote(before, "\"'")
        if (q < 0) return null
        val typed = before.substring(q + 1)
        if (!plausible(typed)) return null
        val head = before.substring(0, q).trimEnd()
        val keyword = endsWithWord(head, "@import") || endsWithWord(head, "@use") || endsWithWord(head, "@forward")
        val list = head.endsWith(",") && head.lastIndexOf("@import").let { it >= 0 && head.indexOf(';', it) < 0 }
        if (!keyword && !list) return null
        return PathContext(typed, slashRoot = SlashRoot.PROJECT, preferred = CSS_EXT)
    }

    /** `import x from '...'`, `import '...'`, `export * from '...'`, `import('...')`, `require('...')`. */
    private fun jsModule(before: String): PathContext? {
        val q = nearestQuote(before, "\"'`")
        if (q < 0) return null
        val typed = before.substring(q + 1)
        if (!plausible(typed)) return null
        val head = before.substring(0, q).trimEnd()
        val call = callHead(before, q)
        val hit = endsWithWord(head, "from") || endsWithWord(head, "import") || endsWithWord(head, "export") ||
            endsWithWord(head, "part") || endsWithWord(call, "import") || endsWithWord(call, "require")
        if (!hit) return null
        return PathContext(typed, slashRoot = SlashRoot.PROJECT, specifier = true, preferred = JS_EXT)
    }

    /** `include`, `require_once` & co, also behind `__DIR__ .`. */
    private fun phpCall(before: String): PathContext? {
        val q = nearestQuote(before, "\"'")
        if (q < 0) return null
        val typed = before.substring(q + 1)
        if (!plausible(typed)) return null

        var head = before.substring(0, q).trimEnd()
        var joined = false
        if (head.endsWith(".")) {
            val dir = head.dropLast(1).trimEnd()
            val stripped = when {
                dir.endsWith("__DIR__") -> dir.removeSuffix("__DIR__")
                dir.endsWith("dirname(__FILE__)") -> dir.removeSuffix("dirname(__FILE__)")
                else -> return null
            }
            head = stripped.trimEnd()
            joined = true
        }
        if (head.endsWith("(")) head = head.dropLast(1).trimEnd()
        if (PHP_CALLS.none { endsWithWord(head, it) }) return null
        return PathContext(
            typed = typed,
            slashRoot = if (joined) SlashRoot.FILE_DIR else SlashRoot.FILESYSTEM,
            joinSlash = joined,
            preferred = PHP_EXT,
        )
    }

    private fun cInclude(before: String): PathContext? {
        val q = nearestQuote(before, "\"")
        if (q < 0) return null
        val typed = before.substring(q + 1)
        if (!plausible(typed)) return null
        if (!C_INCLUDE.matches(before.substring(0, q).trimEnd())) return null
        return PathContext(typed, preferred = C_EXT)
    }

    private fun fsharpLoad(before: String): PathContext? {
        val q = nearestQuote(before, "\"")
        if (q < 0) return null
        val typed = before.substring(q + 1)
        if (!plausible(typed)) return null
        if (!FSHARP_LOAD.matches(before.substring(0, q).trimEnd())) return null
        return PathContext(typed)
    }

    /** `name("...")` for the given [calls]. */
    private fun callArg(before: String, calls: List<Call>): PathContext? {
        val q = nearestQuote(before, "\"'")
        if (q < 0) return null
        val typed = before.substring(q + 1)
        if (!plausible(typed)) return null
        val head = callHead(before, q)
        for (call in calls) {
            if (endsWithWord(head, call.name)) {
                return PathContext(typed, slashRoot = call.slashRoot, specifier = call.specifier, preferred = call.preferred)
            }
        }
        return null
    }

    /** `[text](path)` and `[ref]: path`. */
    private fun markdownLink(before: String): PathContext? {
        val idx = before.lastIndexOf("](")
        if (idx >= 0) {
            val typed = before.substring(idx + 2)
            if (!typed.contains(')') && plausible(typed, allowSpace = false)) {
                return PathContext(typed, slashRoot = SlashRoot.PROJECT, preferred = IMG_EXT + PAGE_EXT + setOf(".md"))
            }
        }
        val reference = MD_REFERENCE.find(before) ?: return null
        val typed = reference.groupValues[1]
        if (!plausible(typed, allowSpace = false)) return null
        return PathContext(typed, slashRoot = SlashRoot.PROJECT)
    }

    /** `from . import x`, `from pkg.sub import x`, `import pkg.sub`. */
    private fun pythonModule(before: String): PathContext? {
        PY_FROM_IMPORT.find(before)?.let { m ->
            val module = m.groupValues[1]
            val joiner = if (module.all { it == '.' }) "" else "."
            return PathContext(module + joiner + m.groupValues[2], style = PathStyle.PY_MODULE, fromImport = true)
        }
        PY_FROM.find(before)?.let { m ->
            return PathContext(m.groupValues[1], style = PathStyle.PY_MODULE)
        }
        PY_IMPORT.find(before)?.let { m ->
            return PathContext(m.groupValues[1], style = PathStyle.PY_MODULE)
        }
        return null
    }

    /** `"main": "./dist/index.js"`, `path = "..."`: a quoted value of a key that holds a file path. */
    private fun keyedQuoted(before: String): PathContext? {
        val q = nearestQuote(before, "\"'")
        if (q < 0) return null
        val typed = before.substring(q + 1)
        if (!plausible(typed)) return null
        var head = before.substring(0, q).trimEnd()
        val separator = head.lastOrNull() ?: return null
        if (separator != ':' && separator != '=') return null
        head = head.dropLast(1).trimEnd()
        val key = if (head.endsWith("\"") || head.endsWith("'")) {
            val open = head.lastIndexOf(head.last(), head.length - 2)
            if (open < 0) return null
            head.substring(open + 1, head.length - 1)
        } else {
            head.takeLastWhile { it.isLetterOrDigit() || it == '_' || it == '-' || it == '.' || it == '@' }
        }
        if (key.lowercase() !in PATH_KEYS) return null
        return PathContext(typed)
    }

    /** `path: ./dir/file`, `include = ./dir`: an unquoted value (YAML, INI, TOML). */
    private fun keyedBare(before: String): PathContext? {
        val m = KV_BARE.find(before) ?: return null
        if (m.groupValues[1].lowercase() !in PATH_KEYS) return null
        val typed = m.groupValues[2]
        if (!plausible(typed, allowSpace = false)) return null
        return PathContext(typed)
    }

    /** `COPY src/ /app/`: only the first argument is a path of the build context. */
    private fun dockerCopy(before: String): PathContext? {
        val trimmed = before.trimStart()
        val keyword = if (trimmed.startsWith("COPY ", ignoreCase = true) || trimmed.startsWith("ADD ", ignoreCase = true)) {
            trimmed.substringBefore(' ')
        } else {
            return null
        }
        val words = trimmed.substring(keyword.length + 1).split(' ', '\t')
        val current = words.last()
        val earlier = words.dropLast(1)
        if (current.startsWith("--") || earlier.any { !it.startsWith("--") && it.isNotEmpty() }) return null
        if (!plausible(current, allowSpace = false)) return null
        return PathContext(current, slashRoot = SlashRoot.FILE_DIR)
    }

    /** `source ./env.sh`, `cd dir/`: the argument of a well-known command. */
    private fun command(before: String, commands: Set<String>): PathContext? {
        var words = before.trimStart().split(' ', '\t')
        if (words.firstOrNull() == "sudo") words = words.drop(1)
        if (words.size < 2 || words.first() !in commands) return null
        val current = words.last()
        if (current.startsWith("-") || !plausible(current, allowSpace = false)) return null
        return PathContext(current)
    }

    /** `\input{...}`, `\includegraphics[width=1cm]{...}`. */
    private fun latexCommand(before: String): PathContext? {
        val open = before.lastIndexOf('{')
        if (open < 0) return null
        val inner = before.substring(open + 1)
        if (inner.contains('}')) return null
        var head = before.substring(0, open)
        if (head.endsWith("]")) {
            val bracket = head.lastIndexOf('[')
            if (bracket < 0) return null
            head = head.substring(0, bracket)
        }
        if (!LATEX_COMMAND.containsMatchIn(head)) return null
        val typed = inner.substringAfterLast(',').trimStart()
        if (!plausible(typed)) return null
        return PathContext(typed, slashRoot = SlashRoot.FILE_DIR)
    }

    /** Any quoted string that starts with `./` or `../` is a path, whatever the language. */
    private fun generic(before: String): PathContext? {
        val q = nearestQuote(before, "\"'`")
        if (q < 0) return null
        val typed = before.substring(q + 1)
        if (!(typed.startsWith("./") || typed.startsWith("../"))) return null
        if (!plausible(typed)) return null
        return PathContext(typed)
    }

    /** An unquoted token that starts with `./` or `../` (shell scripts, Makefiles, YAML...). */
    private fun bare(before: String): PathContext? {
        var i = before.length
        while (i > 0 && before[i - 1] !in " \t\"'`=,;:()<>|&[]{}") i--
        val typed = before.substring(i)
        if (!(typed.startsWith("./") || typed.startsWith("../"))) return null
        if (!plausible(typed, allowSpace = false)) return null
        return PathContext(typed)
    }

    // endregion
}
