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

import com.blacksquircle.ui.feature.editor.ui.editor.completion.Scan.isIdentChar
import io.github.rosemoe.sora.lang.completion.CompletionCancelledException

/**
 * PHP suggestions: keywords, built-in functions/classes/constants, snippets, variables in scope,
 * symbols declared in the document and member completion for `->` and `::`.
 *
 * Completion is only offered inside `<?php ... ?>` blocks; HTML, comments and strings are ignored.
 */
internal class PhpProvider(
    private val data: CompletionData,
    /** Where the edited file lives; lets completion see the files it includes. `null`: this file only. */
    private val project: (() -> ProjectRoot?)? = null,
) : ScriptProvider {

    /** Parsed project files, reused while a file is unchanged. */
    private val sessions = object : LinkedHashMap<String, Pair<String, PhpSession>>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<String, PhpSession>>?): Boolean {
            return size > 64
        }
    }

    override fun suggest(
        doc: DocView,
        line: Int,
        column: Int,
        manual: Boolean,
        words: WordSource?,
    ): SuggestResult {
        val text = DocText.build(doc, line, column, Syntax.PHP)
        if (text.state != LexState.CODE) return SuggestResult.NONE

        // `namespace App\Exceptions;` and `use App\Models\User;` are completed from the project's folders.
        val namespaces = try {
            PhpNamespaces.suggest(text.codeLineBefore, projectRoot())
        } catch (e: CompletionCancelledException) {
            throw e
        } catch (e: Exception) {
            null
        }
        if (namespaces != null && namespaces.exclusive) return namespaces.result

        val base = PhpSession(data, text, words, externals(text)).run(manual)
        val extra = namespaces?.result
        if (extra == null || extra.items.isEmpty() || extra.prefixLength != base.prefixLength) return base
        return SuggestResult(base.prefixLength, base.items + extra.items)
    }

    private fun projectRoot(): ProjectRoot? = try {
        project?.invoke()
    } catch (e: Exception) {
        null
    }

    /** Sessions of the files included by (or autoloaded for) the edited file. */
    private fun externals(text: DocText): List<PhpSession> {
        val root = try {
            project?.invoke()
        } catch (e: Exception) {
            null
        } ?: return emptyList()
        return try {
            PhpProject.sources(root, text.raw, text.code).map(::sessionFor)
        } catch (e: CompletionCancelledException) {
            throw e
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun sessionFor(file: ProjectFile): PhpSession {
        synchronized(sessions) {
            val hit = sessions[file.path]
            if (hit != null && hit.first === file.text) return hit.second
        }
        val session = PhpSession(data, DocText.build(file.text, 0, 0, Syntax.PHP), null)
        synchronized(sessions) { sessions[file.path] = file.text to session }
        return session
    }
}

private sealed class PTy
private class PInst(val name: String) : PTy()
private class PStatic(val name: String) : PTy()

private class PhpSession(
    private val data: CompletionData,
    private val t: DocText,
    private val words: WordSource?,
    /** Other project files (includes, autoloaded classes): their classes and functions are visible here. */
    private val external: List<PhpSession> = emptyList(),
) {

    private val code = t.code
    private val raw = t.raw
    private val cursor = t.cursor

    private class Fn(val name: String, val params: String, val bodyStart: Int, val bodyEnd: Int)

    private class Cls(
        val name: String,
        val kind: String,
        val parents: List<String>,
        val bodyStart: Int,
        val bodyEnd: Int,
        val members: List<Entry>,
        val traits: List<String>,
    )

    private class ExternalFn(val owner: PhpSession, val fn: Fn)

    private val fns by lazy { parseFns() }
    private val classes by lazy { parseClasses() }
    private val externalClasses: List<Cls> by lazy { external.flatMap { it.classes } }
    private val externalFns: List<ExternalFn> by lazy {
        external.flatMap { s -> s.fns.filter { !s.insideClass(it.bodyStart) }.map { ExternalFn(s, it) } }
    }
    private val externalConstants: List<String> by lazy { external.flatMap { it.declaredConstants() } }
    private var evalDepth = 0

    // ---------------------------------------------------------------------------------------------
    // entry point
    // ---------------------------------------------------------------------------------------------

    fun run(manual: Boolean): SuggestResult {
        val before = t.codeLineBefore
        var start = before.length
        while (start > 0 && ((isIdentChar(before[start - 1]) && before[start - 1] != '$') || before[start - 1] == '\\')) start--
        if (start > 0 && before[start - 1] == '$') start--
        val prefix = before.substring(start)
        if (prefix.isNotEmpty() && prefix.trimStart('$', '\\').firstOrNull()?.isDigit() == true) return SuggestResult.NONE

        val head = before.substring(0, start).trimEnd()
        return when {
            head.endsWith("?->") -> instanceMember(head, head.length - 3, prefix)
            head.endsWith("->") -> instanceMember(head, head.length - 2, prefix)
            head.endsWith("::") -> staticMember(head, head.length - 2, prefix)
            else -> global(head, prefix, manual)
        }
    }

    // ---------------------------------------------------------------------------------------------
    // members
    // ---------------------------------------------------------------------------------------------

    private fun instanceMember(head: String, opStart: Int, prefix: String): SuggestResult {
        if (prefix.startsWith("$") || prefix.contains('\\')) return SuggestResult.NONE
        val receiver = extractReceiver(head, opStart)
        if (receiver.isEmpty()) return SuggestResult.NONE
        val ty = typeOfExpr(receiver)
        val out = ArrayList<Suggestion>()
        if (ty is PInst) {
            val internal = receiver == "\$this"
            for (e in membersOf(ty.name, false)) {
                if (e.isStatic || e.kind == SuggestKind.CONSTANT || e.kind == SuggestKind.ENUM_MEMBER) continue
                if (e.visibility > 0 && !internal && !inClassFamily(ty.name)) continue
                if (prefix.isNotEmpty() && !Scan.isSubsequence(prefix, e.name)) continue
                out.add(fromMember(e, ty.name, false))
            }
        } else if (ty == null && prefix.isNotEmpty()) {
            val seen = HashSet<String>()
            for (w in words?.words(prefix).orEmpty()) {
                if (seen.add(w)) out.add(Suggestion(w, SuggestKind.TEXT, sortText = SuggestFactory.sortKey("20", w)))
            }
        }
        return SuggestResult(prefix.length, out)
    }

    private fun staticMember(head: String, opStart: Int, prefix: String): SuggestResult {
        val receiver = extractReceiver(head, opStart)
        if (receiver.isEmpty()) return SuggestResult.NONE
        val ty = typeOfExpr(receiver, asClassRef = true)
        val out = ArrayList<Suggestion>()
        val name = when (ty) {
            is PStatic -> ty.name
            is PInst -> ty.name
            null -> return SuggestResult.NONE
        }
        val internal = receiver == "self" || receiver == "static" || receiver == "parent" || receiver == "\$this"
        for (e in membersOf(name, true, withInstanceMethods = internal)) {
            if (e.visibility > 0 && !internal && !inClassFamily(name)) continue
            val label = if (e.kind == SuggestKind.PROPERTY || e.kind == SuggestKind.FIELD) "$" + e.name else e.name
            if (prefix.isNotEmpty() && !Scan.isSubsequence(prefix, label)) continue
            out.add(fromMember(e, name, true))
        }
        if ("class".let { prefix.isEmpty() || Scan.isSubsequence(prefix, it) }) {
            out.add(
                Suggestion(
                    "class", SuggestKind.CONSTANT, detail = "const class: string",
                    documentation = "The fully qualified class name.", sortText = "11class",
                ),
            )
        }
        return SuggestResult(prefix.length, out)
    }

    private fun inClassFamily(name: String): Boolean {
        val cur = enclosingClass() ?: return false
        if (cur.name == name) return true
        return ancestors(cur.name).contains(name) || ancestors(name).contains(cur.name)
    }

    private fun ancestors(name: String): Set<String> {
        val result = LinkedHashSet<String>()
        fun walk(n: String, depth: Int) {
            if (depth > 8) return
            val c = classNamed(n)
            val parents = c?.parents ?: data.instances[n]?.parents.orEmpty()
            for (p in parents) if (result.add(p)) walk(p, depth + 1)
        }
        walk(name, 0)
        return result
    }

    /**
     * Members of [name] including inherited ones and traits.
     * With [static] = true only static members, constants and enum cases are returned, plus
     * instance methods when [withInstanceMethods] is set (`parent::__construct()`, `self::foo()`).
     */
    private fun membersOf(name: String, static: Boolean, withInstanceMethods: Boolean = false): List<Entry> {
        val result = LinkedHashMap<String, Entry>()
        val visited = HashSet<String>()
        fun isStaticLike(m: Entry) = m.isStatic || m.kind == SuggestKind.CONSTANT || m.kind == SuggestKind.ENUM_MEMBER
        fun walk(n: String, depth: Int) {
            if (depth > 8 || !visited.add(n)) return
            val c = classNamed(n)
            if (c != null) {
                for (m in c.members) {
                    if (isStaticLike(m) == static || (static && withInstanceMethods && m.kind == SuggestKind.METHOD)) {
                        result.putIfAbsent(keyOf(m), m)
                    }
                }
                for (tr in c.traits) walk(tr, depth + 1)
                for (p in c.parents) walk(p, depth + 1)
            } else {
                for (m in data.membersOf(n, static)) result.putIfAbsent(keyOf(m), m)
                if (static && withInstanceMethods) {
                    for (m in data.membersOf(n, false)) if (m.kind == SuggestKind.METHOD) result.putIfAbsent(keyOf(m), m)
                }
            }
        }
        walk(name, 0)
        return result.values.toList()
    }

    private fun keyOf(e: Entry): String = (if (e.kind == SuggestKind.METHOD) "m:" else "p:") + e.name

    private fun fromMember(e: Entry, owner: String, static: Boolean): Suggestion {
        val isProperty = e.kind == SuggestKind.PROPERTY || e.kind == SuggestKind.FIELD
        val label = if (static && isProperty) "$" + e.name else e.name
        val vis = when (e.visibility) {
            1 -> "protected "
            2 -> "private "
            else -> ""
        }
        val detail = when (e.kind) {
            SuggestKind.METHOD -> "${vis}${if (e.isStatic) "static " else ""}function ${e.name}${e.sig ?: "()"}${e.ret?.let { ": $it" } ?: ""}"
            SuggestKind.CONSTANT, SuggestKind.ENUM_MEMBER -> "const $owner::${e.name}"
            else -> "$vis${e.ret ?: e.sig ?: "mixed"} \$${e.name}"
        }
        return Suggestion(
            label = label,
            kind = e.kind,
            detail = detail,
            documentation = e.doc,
            sortText = SuggestFactory.sortKey("11", e.name),
            deprecated = e.deprecated,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // global completion
    // ---------------------------------------------------------------------------------------------

    private fun global(head: String, prefix: String, manual: Boolean): SuggestResult {
        if (prefix.isEmpty() && !manual) return SuggestResult.NONE

        val lastWord = head.takeLastWhile { isIdentChar(it) && it != '$' }.lowercase()
        if (lastWord in DECLARATION_WORDS) return SuggestResult.NONE
        val compact = head.replace(" ", "")
        val classOnly = lastWord in CLASS_CONTEXT || compact.endsWith("catch(") ||
            (lastWord == "use" && head.trimStart().let { it == "use" || head.lastIndexOf('\n') < 0 && it.startsWith("use") } &&
                !head.contains("function"))
        val interfaceOnly = lastWord == "implements"

        val out = LinkedHashMap<String, Suggestion>()

        if (prefix.startsWith("$") || (prefix.isEmpty() && manual && !classOnly)) {
            if (!classOnly) addVariables(out, prefix)
            if (prefix.startsWith("$")) return SuggestResult(prefix.length, out.values.toList())
        }

        val leadingSlash = prefix.startsWith("\\")
        val bare = prefix.removePrefix("\\")
        fun accept(name: String) = bare.isEmpty() || Scan.isSubsequence(bare, name)
        fun label(name: String) = if (leadingSlash) "\\$name" else name

        // classes, interfaces, traits, enums
        for (c in classes) {
            if (!accept(c.name) || c.name in out) continue
            if (interfaceOnly && c.kind != "interface") continue
            out[c.name] = Suggestion(
                label = label(c.name),
                kind = kindOfClass(c.kind),
                detail = "${c.kind} ${c.name}",
                sortText = SuggestFactory.sortKey("11", c.name),
            )
        }
        for (c in externalClasses) {
            if (!accept(c.name) || c.name in out) continue
            if (interfaceOnly && c.kind != "interface") continue
            out[c.name] = Suggestion(
                label = label(c.name),
                kind = kindOfClass(c.kind),
                detail = "${c.kind} ${c.name}",
                sortText = SuggestFactory.sortKey("11", c.name),
            )
        }
        for (name in importedNames()) {
            if (!accept(name) || name in out) continue
            if (interfaceOnly) continue
            out[name] = Suggestion(label(name), SuggestKind.CLASS, detail = "class $name", sortText = SuggestFactory.sortKey("12", name))
        }
        for (g in data.globals) {
            if (g.kind != SuggestKind.CLASS && g.kind != SuggestKind.INTERFACE) {
                if (classOnly || interfaceOnly) continue
                if (leadingSlash && g.kind == SuggestKind.KEYWORD) continue
            } else if (interfaceOnly && g.kind != SuggestKind.INTERFACE) continue
            if (g.kind == SuggestKind.VARIABLE) continue
            if (!accept(g.name) || g.name in out) continue
            out[g.name] = fromGlobal(g, label(g.name))
        }
        if (!classOnly && !interfaceOnly) {
            for (f in fns) {
                if (f.name.isEmpty() || !accept(f.name) || f.name in out || insideClass(f.bodyStart)) continue
                out[f.name] = Suggestion(
                    label(f.name), SuggestKind.FUNCTION,
                    detail = "function ${f.name}(${f.params.replace(safeRegex("""\s+"""), " ").trim()})",
                    sortText = SuggestFactory.sortKey("11", f.name),
                )
            }
            for (e in externalFns) {
                val f = e.fn
                if (f.name.isEmpty() || !accept(f.name) || f.name in out) continue
                out[f.name] = Suggestion(
                    label(f.name), SuggestKind.FUNCTION,
                    detail = "function ${f.name}(${f.params.replace(safeRegex("""\s+"""), " ").trim()})",
                    sortText = SuggestFactory.sortKey("11", f.name),
                )
            }
            for (name in declaredConstants() + externalConstants) {
                if (!accept(name) || name in out) continue
                out[name] = Suggestion(label(name), SuggestKind.CONSTANT, detail = "const $name", sortText = SuggestFactory.sortKey("11", name))
            }
        }
        val result = ArrayList<Suggestion>(out.values)
        if (!classOnly && !interfaceOnly && !leadingSlash) {
            for (s in data.snippets) if (accept(s.name)) result.add(SuggestFactory.fromSnippet(s))
        }
        return SuggestResult(prefix.length, result)
    }

    private fun kindOfClass(kind: String) = when (kind) {
        "interface" -> SuggestKind.INTERFACE
        "enum" -> SuggestKind.ENUM
        else -> SuggestKind.CLASS
    }

    private fun fromGlobal(g: Entry, label: String): Suggestion {
        val detail = when (g.kind) {
            SuggestKind.FUNCTION -> "function ${g.name}${g.sig ?: "()"}"
            SuggestKind.CLASS -> "class ${g.name}"
            SuggestKind.INTERFACE -> "interface ${g.name}"
            SuggestKind.CONSTANT -> "const ${g.name}" + (g.sig?.let { ": $it" } ?: "")
            else -> null
        }
        return Suggestion(
            label = label,
            kind = g.kind,
            detail = detail,
            documentation = g.doc,
            sortText = SuggestFactory.sortKey("15", g.name),
            deprecated = g.deprecated,
        )
    }

    private fun addVariables(out: MutableMap<String, Suggestion>, prefix: String) {
        val names = LinkedHashSet<String>()
        val fn = enclosingFn()
        if (fn != null) {
            for (m in RE_VAR.findAll(fn.params)) names.add(m.value)
            for (m in RE_VAR.findAll(code.substring(fn.bodyStart, minOf(fn.bodyEnd, code.length)))) names.add(m.value)
            if (enclosingClass() != null) names.add("\$this")
        } else {
            for (m in RE_VAR.findAll(code)) {
                if (fns.any { m.range.first > it.bodyStart && m.range.first < it.bodyEnd }) continue
                names.add(m.value)
            }
        }
        for (g in data.globals) if (g.kind == SuggestKind.VARIABLE) names.add(g.name)
        for (n in names) {
            if (prefix.isNotEmpty() && !Scan.isSubsequence(prefix, n)) continue
            if (n == prefix && occurrences(n) <= 1) continue
            val builtin = data.global(n)
            out[n] = Suggestion(
                label = n,
                kind = SuggestKind.VARIABLE,
                detail = if (builtin != null) "${builtin.sig ?: "array"} $n" else "(variable) $n",
                documentation = builtin?.doc,
                sortText = SuggestFactory.sortKey(if (builtin != null) "15" else "11", n),
            )
        }
    }

    private fun occurrences(name: String): Int {
        var count = 0
        var from = 0
        while (true) {
            val i = code.indexOf(name, from)
            if (i < 0) break
            val a = i + name.length >= code.length || !isIdentChar(code[i + name.length])
            if (a) count++
            from = i + name.length
        }
        return count
    }

    private fun importedNames(): List<String> {
        val result = ArrayList<String>()
        for (m in RE_USE.findAll(code)) {
            val body = m.groupValues[1]
            if (body.startsWith("function ") || body.startsWith("const ")) continue
            for (part in body.split(',')) {
                val p = part.trim()
                if (p.contains('{')) continue
                val alias = if (p.contains(" as ")) p.substringAfter(" as ").trim() else p.substringAfterLast('\\').trim()
                if (alias.isNotEmpty() && alias.all { isIdentChar(it) }) result.add(alias)
            }
        }
        return result
    }

    private fun declaredConstants(): List<String> {
        val result = ArrayList<String>()
        for (m in RE_DEFINE.findAll(raw)) result.add(m.groupValues[1])
        for (m in RE_TOP_CONST.findAll(code)) {
            if (!insideClass(m.range.first)) result.add(m.groupValues[1])
        }
        return result
    }

    // ---------------------------------------------------------------------------------------------
    // receivers and type inference
    // ---------------------------------------------------------------------------------------------

    private fun extractReceiver(s: String, opStart: Int): String {
        var i = opStart - 1
        val stop = i + 1
        while (i >= 0 && s[i] == ' ') i--
        val end = i + 1
        while (i >= 0) {
            val c = s[i]
            if (c == ')' || c == ']') {
                val open = matchBackward(s, i)
                if (open < 0) return ""
                i = open - 1
                if (i >= 0 && (isIdentChar(s[i]) || s[i] == '\\')) continue
                break
            } else if (isIdentChar(c) || c == '\\') {
                while (i >= 0 && (isIdentChar(s[i]) || s[i] == '\\')) i--
                var j = i
                while (j >= 0 && s[j] == ' ') j--
                if (j >= 2 && s.startsWith("?->", j - 2)) {
                    i = j - 3
                } else if (j >= 1 && s.startsWith("->", j - 1)) {
                    i = j - 2
                } else if (j >= 1 && s.startsWith("::", j - 1)) {
                    i = j - 2
                } else {
                    if (j >= 2 && s.regionMatches(j - 2, "new", 0, 3) && (j - 3 < 0 || !isIdentChar(s[j - 3]))) i = j - 3
                    break
                }
                while (i >= 0 && s[i] == ' ') i--
            } else {
                break
            }
        }
        return s.substring(i + 1, minOf(end, stop)).trim()
    }

    private fun matchBackward(s: String, close: Int): Int {
        val cl = s[close]
        val op = if (cl == ')') '(' else '['
        var depth = 0
        var i = close
        while (i >= 0) {
            val c = s[i]
            if (c == cl) depth++
            else if (c == op) {
                depth--
                if (depth == 0) return i
            }
            i--
        }
        return -1
    }

    private fun skipWs(e: String, from: Int): Int {
        var i = from
        while (i < e.length && e[i].isWhitespace()) i++
        return i
    }

    private fun typeOfExpr(exprRaw: String, asClassRef: Boolean = false): PTy? {
        if (evalDepth > 6) return null
        val e = exprRaw.trim()
        if (e.isEmpty()) return null
        evalDepth++
        try {
            return chainType(e, asClassRef)
        } finally {
            evalDepth--
        }
    }

    private fun chainType(e: String, asClassRef: Boolean): PTy? {
        val n = e.length
        var i = 0
        var cur: PTy?
        val c = e[0]
        when {
            c == '(' -> {
                val close = Scan.findMatching(e, 0)
                if (close < 0) return null
                cur = typeOfExpr(e.substring(1, close))
                i = close + 1
            }
            e.startsWith("new ") -> {
                var j = skipWs(e, 4)
                val s0 = j
                while (j < n && (isIdentChar(e[j]) || e[j] == '\\')) j++
                val name = resolveSelf(e.substring(s0, j).substringAfterLast('\\'))
                j = skipWs(e, j)
                if (j < n && e[j] == '(') {
                    val close = Scan.findMatching(e, j)
                    if (close < 0) return null
                    j = close + 1
                }
                i = j
                cur = if (name != null && isKnownClass(name)) PInst(name) else null
            }
            c == '$' -> {
                var j = 1
                while (j < n && isIdentChar(e[j]) && e[j] != '$') j++
                val v = e.substring(0, j)
                i = j
                cur = variableType(v)
            }
            isIdentChar(c) || c == '\\' -> {
                var j = 0
                while (j < n && (isIdentChar(e[j]) || e[j] == '\\')) j++
                val name = e.substring(0, j)
                val simple = name.substringAfterLast('\\')
                val k = skipWs(e, j)
                if (k < n && e[k] == '(') {
                    val close = Scan.findMatching(e, k)
                    if (close < 0) return null
                    i = close + 1
                    cur = functionReturn(simple)
                } else {
                    i = j
                    val resolved = resolveSelf(simple)
                    cur = if (resolved != null && (asClassRef || e.startsWith("::", skipWs(e, j)))) {
                        PStatic(resolved)
                    } else null
                    if (cur == null && resolved != null && isKnownClass(resolved)) cur = PStatic(resolved)
                }
            }
            else -> return null
        }

        while (i < n && cur != null) {
            i = skipWs(e, i)
            if (i >= n) break
            val isNullsafe = e.startsWith("?->", i)
            val isArrow = isNullsafe || e.startsWith("->", i)
            val isStatic = e.startsWith("::", i)
            if (!isArrow && !isStatic) {
                if (e[i] == '[') {
                    val close = Scan.findMatching(e, i)
                    if (close < 0) return null
                    i = close + 1
                    cur = null
                    continue
                }
                return null
            }
            i += if (isNullsafe) 3 else 2
            i = skipWs(e, i)
            var j = i
            if (j < n && e[j] == '$') j++
            while (j < n && isIdentChar(e[j]) && e[j] != '$') j++
            if (j == i) return null
            val name = e.substring(i, j).removePrefix("$")
            val k = skipWs(e, j)
            var isCall = false
            var next = j
            if (k < n && e[k] == '(') {
                val close = Scan.findMatching(e, k)
                if (close < 0) return null
                isCall = true
                next = close + 1
            }
            i = next
            val owner = when (val cc = cur) {
                is PInst -> cc.name
                is PStatic -> cc.name
                else -> return null
            }
            val entry = membersOf(owner, isStatic && cur is PStatic).firstOrNull { it.name == name }
                ?: membersOf(owner, !(isStatic && cur is PStatic)).firstOrNull { it.name == name }
                ?: return null
            cur = if (entry.kind == SuggestKind.ENUM_MEMBER) {
                PInst(owner)
            } else if (isCall) {
                if (entry.kind == SuggestKind.METHOD) entryReturn(entry, owner) else null
            } else if (entry.kind == SuggestKind.METHOD) null else entryReturn(entry, owner)
        }
        return cur
    }

    private fun resolveSelf(name: String): String? {
        return when (name.lowercase()) {
            "self", "static" -> enclosingClass()?.name
            "parent" -> enclosingClass()?.parents?.firstOrNull()?.substringAfterLast('\\')
            else -> name
        }
    }

    private fun isKnownClass(name: String): Boolean {
        return classNamed(name) != null || data.instances.containsKey(name) || data.statics.containsKey(name)
    }

    private fun functionReturn(name: String): PTy? {
        val f = fns.firstOrNull { it.name == name }
        if (f != null) {
            val ret = headerReturnType(f)
            return ret?.let { tyFromString(it, null) }
        }
        val ext = externalFns.firstOrNull { it.fn.name == name }
        if (ext != null) {
            return ext.owner.headerReturnType(ext.fn)?.let { tyFromString(it, null) }
        }
        val g = data.global(name) ?: return null
        if (g.kind != SuggestKind.FUNCTION) return null
        return g.sig?.let { sigReturn(it)?.let { r -> tyFromString(r, null) } }
    }

    private fun headerReturnType(f: Fn): String? {
        val afterParams = code.indexOf('(', maxOf(0, f.bodyStart - f.params.length - 64))
        // look at the text between ')' and '{' of the header
        val headerEnd = f.bodyStart
        val closeParen = code.lastIndexOf(')', headerEnd)
        if (closeParen < 0 || afterParams < 0) return null
        val m = safeRegex(""":\s*(\??[\w\\|]+)""").find(code.substring(closeParen, headerEnd))
        return m?.groupValues?.get(1)
    }

    private fun sigReturn(sig: String): String? {
        if (!sig.startsWith("(")) return sig
        val close = Scan.findMatching(sig, 0)
        if (close < 0) return null
        val rest = sig.substring(close + 1).trim().removePrefix(":").trim()
        return rest.ifEmpty { null }
    }

    private fun entryReturn(e: Entry, owner: String): PTy? {
        val declared = e.ret ?: if (e.kind == SuggestKind.METHOD) e.sig?.let { sigReturn(it) } else e.sig
        if (declared != null) tyFromString(declared, owner)?.let { return it }
        return e.typeExpr?.let { typeOfExpr(it) }
    }

    private fun tyFromString(rawType: String, owner: String?): PTy? {
        var s = rawType.trim().removePrefix("?")
        val parts = s.split('|').map { it.trim().removePrefix("?") }.filter { it.isNotEmpty() }
        var chosen: String? = null
        for (p in parts) {
            val lower = p.lowercase()
            if (lower in NON_CLASS_TYPES) continue
            chosen = p
            break
        }
        s = chosen ?: return null
        s = s.removePrefix("\\").substringAfterLast('\\')
        if (s.endsWith("[]")) return null
        val resolved = when (s.lowercase()) {
            "self", "static", "\$this" -> owner ?: enclosingClass()?.name
            else -> s
        } ?: return null
        return if (isKnownClass(resolved)) PInst(resolved) else null
    }

    private fun variableType(v: String): PTy? {
        if (v == "\$this") return enclosingClass()?.let { PInst(it.name) }
        val name = Regex.escape(v)

        // latest assignment before the cursor
        val limit = minOf(cursor, code.length)
        var lastAssign: MatchResult? = null
        for (m in safeRegex("""$name\s*=(?![=>])""").findAll(code.substring(0, limit))) lastAssign = m
        if (lastAssign != null) {
            val expr = Scan.readExpression(code, lastAssign.range.last + 1)
            typeOfExpr(expr)?.let { return it }
        }
        // typed parameter / catch variable
        var typed: PTy? = null
        for (m in safeRegex("""(?<![\w\$])([A-Za-z_\\?][\w\\|?]*)\s+&?(?:\.\.\.)?$name\b""").findAll(code)) {
            val ty = tyFromString(m.groupValues[1], null)
            if (ty != null && m.range.first <= cursor) typed = ty
        }
        if (typed != null) return typed
        // @var Type $name
        val doc = safeRegex("""@(?:var|param)\s+([\w\\|?]+)\s+$name\b""").find(raw)
        if (doc != null) return tyFromString(doc.groupValues[1], null)
        return null
    }

    // ---------------------------------------------------------------------------------------------
    // document model
    // ---------------------------------------------------------------------------------------------

    private fun classNamed(name: String): Cls? {
        return classes.firstOrNull { it.name == name } ?: externalClasses.firstOrNull { it.name == name }
    }

    private fun enclosingClass(): Cls? {
        return classes.filter { cursor > it.bodyStart && cursor <= it.bodyEnd }.maxByOrNull { it.bodyStart }
    }

    private fun insideClass(offset: Int): Boolean = classes.any { offset > it.bodyStart && offset < it.bodyEnd }

    private fun enclosingFn(): Fn? {
        return fns.filter { cursor > it.bodyStart && cursor <= it.bodyEnd }.maxByOrNull { it.bodyStart }
    }

    private fun parseFns(): List<Fn> {
        val result = ArrayList<Fn>()
        for (m in RE_FUNCTION.findAll(code)) {
            val open = m.range.last
            val close = Scan.findMatching(code, open)
            if (close < 0) continue
            var p = skipWs(code, close + 1)
            if (code.startsWith("use", p)) {
                val uo = code.indexOf('(', p)
                if (uo < 0) continue
                val uc = Scan.findMatching(code, uo)
                if (uc < 0) continue
                p = skipWs(code, uc + 1)
            }
            if (p < code.length && code[p] == ':') {
                var q = p + 1
                while (q < code.length && code[q] != '{' && code[q] != ';') q++
                p = q
            }
            if (p >= code.length || code[p] != '{') continue
            val end = Scan.findMatching(code, p).let { if (it < 0) code.length else it }
            result.add(Fn(m.groupValues[1], code.substring(open + 1, close), p, end))
        }
        return result
    }

    private fun parseClasses(): List<Cls> {
        val result = ArrayList<Cls>()
        for (m in RE_CLASS.findAll(code)) {
            val kind = m.groupValues[1]
            val name = m.groupValues[2]
            val extends = splitNames(m.groupValues[3])
            val implements = splitNames(m.groupValues[4])
            val open = m.range.last
            val close = Scan.findMatching(code, open).let { if (it < 0) code.length else it }
            val traits = ArrayList<String>()
            val members = classMembersOf(open, close, kind, name, traits)
            result.add(Cls(name, kind, extends + implements, open, close, members, traits))
        }
        return result
    }

    private fun splitNames(s: String): List<String> {
        return s.split(',').map { it.trim().substringAfterLast('\\') }.filter { it.isNotEmpty() }
    }

    private fun classMembersOf(open: Int, close: Int, kind: String, owner: String, traits: MutableList<String>): List<Entry> {
        val top = Scan.topLevelOnly(code, open + 1, close)
        val base = open + 1
        val out = LinkedHashMap<String, Entry>()
        val assigned = HashMap<String, String>()
        val body = code.substring(base, minOf(close, code.length))
        for (m in RE_THIS_ASSIGN.findAll(body)) {
            assigned.putIfAbsent(m.groupValues[1], Scan.readExpression(code, base + m.range.last + 1))
        }

        for (m in RE_MEMBER_METHOD.findAll(top)) {
            val mods = m.groupValues[1]
            val name = m.groupValues[2]
            val open2 = m.range.last
            val close2 = Scan.findMatching(top, open2)
            if (close2 < 0) continue
            val params = top.substring(open2 + 1, close2).replace(safeRegex("""\s+"""), " ").trim()
            val retMatch = safeRegex("""^\s*:\s*(\??[\w\\|]+)""").find(top.substring(close2 + 1))
            val ret = retMatch?.groupValues?.get(1) ?: docTagBefore(base + m.range.first, "return")
            out["m:$name"] = Entry(
                SuggestKind.METHOD, name, sig = "($params)", ret = ret,
                visibility = visibilityOf(mods), isStatic = mods.contains("static"),
            )
            if (name == "__construct") {
                for (pm in RE_PROMOTED.findAll(top.substring(open2 + 1, close2))) {
                    val pn = pm.groupValues[3]
                    out["p:$pn"] = Entry(
                        SuggestKind.FIELD, pn, ret = pm.groupValues[2].ifEmpty { null },
                        visibility = visibilityOf(pm.groupValues[1]),
                    )
                }
            }
        }
        for (m in RE_MEMBER_PROP.findAll(top)) {
            val mods = m.groupValues[1]
            val type = m.groupValues[2].ifEmpty { null } ?: docTagBefore(base + m.range.first, "var")
            val name = m.groupValues[3]
            out.putIfAbsent(
                "p:$name",
                Entry(
                    SuggestKind.FIELD, name, ret = type, typeExpr = assigned[name],
                    visibility = visibilityOf(mods), isStatic = mods.contains("static"),
                ),
            )
        }
        for (m in RE_MEMBER_CONST.findAll(top)) {
            val name = m.groupValues[2]
            out.putIfAbsent("p:$name", Entry(SuggestKind.CONSTANT, name, visibility = visibilityOf(m.groupValues[1]), isStatic = true))
        }
        if (kind == "enum") {
            for (m in RE_ENUM_CASE.findAll(top)) {
                out.putIfAbsent("p:${m.groupValues[1]}", Entry(SuggestKind.ENUM_MEMBER, m.groupValues[1], isStatic = true))
            }
        }
        for (m in RE_TRAIT_USE.findAll(top)) traits.addAll(splitNames(m.groupValues[1]))
        return out.values.toList()
    }

    private fun visibilityOf(mods: String): Int = when {
        mods.contains("private") -> 2
        mods.contains("protected") -> 1
        else -> 0
    }

    private fun docTagBefore(offset: Int, tag: String): String? {
        var i = offset - 1
        while (i >= 0 && raw[i].isWhitespace()) i--
        if (i < 1 || raw[i] != '/' || raw[i - 1] != '*') return null
        val start = raw.lastIndexOf("/**", i)
        if (start < 0) return null
        val m = safeRegex("""@$tag\s+([^\s*]+)""").find(raw.substring(start, i))
        return m?.groupValues?.get(1)
    }

    private companion object {
        val DECLARATION_WORDS = setOf(
            "function", "class", "interface", "trait", "enum", "const", "namespace", "fn", "case", "as",
        )
        val CLASS_CONTEXT = setOf("new", "extends", "instanceof")
        val NON_CLASS_TYPES = setOf(
            "null", "void", "mixed", "never", "int", "float", "string", "bool", "boolean", "array", "object",
            "callable", "iterable", "false", "true", "integer", "double", "resource", "numeric",
        )

        val RE_VAR = safeRegex("""\$[A-Za-z_]\w*""")
        val RE_FUNCTION = safeRegex("""\bfunction\b\s*&?\s*(\w*)\s*\(""")
        val RE_CLASS = safeRegex(
            """\b(?:(?:abstract|final|readonly)\s+)*(class|interface|trait|enum)\s+(\w+)(?:\s*:\s*\w+)?""" +
                """(?:\s+extends\s+([\w\\]+(?:\s*,\s*[\w\\]+)*))?(?:\s+implements\s+([\w\\]+(?:\s*,\s*[\w\\]+)*))?\s*\{""",
        )
        val RE_USE = safeRegex("""(?m)^\s*use\s+([^;\{]+);""")
        val RE_DEFINE = safeRegex("""\bdefine\s*\(\s*['"](\w+)['"]""")
        val RE_TOP_CONST = safeRegex("""(?m)^\s*const\s+(\w+)\s*=""")
        val RE_THIS_ASSIGN = safeRegex("""[$]this->(\w+)\s*=(?![=>])""")

        val RE_MEMBER_METHOD = safeRegex(
            """((?:(?:public|protected|private|static|abstract|final)\s+)*)function\s+&?\s*(\w+)\s*\(""",
        )
        val RE_MEMBER_PROP = safeRegex(
            """((?:(?:public|protected|private|static|readonly|var)\s+)+)(?:(\??[\w\\|]+)\s+)?\$(\w+)""",
        )
        val RE_PROMOTED = safeRegex("""(public|protected|private)\s+(?:readonly\s+)?(?:(\??[\w\\|]+)\s+)?\$(\w+)""")
        val RE_MEMBER_CONST = safeRegex("""((?:(?:public|protected|private|final)\s+)*)const\s+(?:[\w\\?]+\s+)?(\w+)\s*=""")
        val RE_ENUM_CASE = safeRegex("""\bcase\s+(\w+)""")
        val RE_TRAIT_USE = safeRegex("""(?m)^\s*use\s+([\w\\,\s]+);""")
    }
}
