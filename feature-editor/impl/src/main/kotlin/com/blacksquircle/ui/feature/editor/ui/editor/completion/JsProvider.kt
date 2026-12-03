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

/**
 * JavaScript suggestions: keywords, globals, snippets, symbols declared in the document
 * and member completion driven by a small, best-effort type inference.
 *
 * This is not a TypeScript language service; it understands literals, `new X()`,
 * variables initialised with those, JSDoc types, class members, object literals and the
 * return types listed in the bundled data, which covers the common `foo.bar().` chains.
 */
internal class JsProvider(private val data: CompletionData) : ScriptProvider {

    override fun suggest(
        doc: DocView,
        line: Int,
        column: Int,
        manual: Boolean,
        words: WordSource?,
    ): SuggestResult {
        val text = DocText.build(doc, line, column, Syntax.JS)
        if (text.state != LexState.CODE) return SuggestResult.NONE
        return JsSession(data, text, words).run(manual)
    }
}

private sealed class Ty
private class Inst(val name: String, val arg: String? = null) : Ty()
private class Static(val name: String) : Ty()
private class Obj(val members: List<Entry>) : Ty()

private class JsSession(
    private val data: CompletionData,
    private val t: DocText,
    private val words: WordSource?,
) {

    private val code = t.code
    private val cursor = t.cursor

    private class Fn(val params: String, val bodyStart: Int, val bodyEnd: Int)

    private class Cls(
        val name: String,
        val parent: String?,
        val bodyStart: Int,
        val bodyEnd: Int,
        val members: List<Entry>,
    )

    private class Sym(
        val name: String,
        val kind: SuggestKind,
        val declKw: String?,
        val typeExpr: String?,
        val typeStr: String?,
        val sig: String?,
        val offset: Int,
    )

    private val fns by lazy { parseFns() }
    private val classes by lazy { parseClasses() }
    private val symbols by lazy { parseSymbols() }
    private var evalDepth = 0

    // ---------------------------------------------------------------------------------------------
    // entry point
    // ---------------------------------------------------------------------------------------------

    fun run(manual: Boolean): SuggestResult {
        val before = t.codeLineBefore
        var start = before.length
        while (start > 0 && isIdentChar(before[start - 1])) start--
        var prefix = before.substring(start)

        var hashed = false
        var j = start - 1
        if (j >= 0 && before[j] == '#') {
            hashed = true
            j--
        }
        var k = j
        while (k >= 0 && (before[k] == ' ' || before[k] == '\t')) k--
        val isMember = k >= 0 && before[k] == '.' && !(k >= 2 && before[k - 1] == '.' && before[k - 2] == '.')

        if (prefix.isNotEmpty() && prefix[0].isDigit()) return SuggestResult.NONE
        if (hashed) {
            if (!isMember) return SuggestResult.NONE
            prefix = "#$prefix"
        }
        return if (isMember) member(before, k, prefix) else global(before, start, prefix, manual)
    }

    // ---------------------------------------------------------------------------------------------
    // member completion
    // ---------------------------------------------------------------------------------------------

    private fun member(before: String, dot: Int, prefix: String): SuggestResult {
        var end = dot
        if (end > 0 && before[end - 1] == '?') end--
        val receiver = extractReceiver(before, end)
        if (receiver.isEmpty() || receiver.all { it.isDigit() }) return SuggestResult.NONE

        val ty = typeOfExpr(receiver)
        val out = ArrayList<Suggestion>()
        if (ty != null) {
            val owner = when (ty) {
                is Inst -> ty.name
                is Static -> ty.name
                is Obj -> null
            }
            for (e in membersOf(ty)) {
                if (prefix.isNotEmpty() && !Scan.isSubsequence(prefix, e.name)) continue
                out.add(fromMember(e, owner))
            }
        } else if (prefix.isNotEmpty()) {
            // Unknown receiver: fall back to words from the document, as VS Code does.
            val seen = HashSet<String>()
            for (w in words?.words(prefix).orEmpty()) {
                if (seen.add(w)) out.add(Suggestion(w, SuggestKind.TEXT, sortText = SuggestFactory.sortKey("20", w)))
            }
        }
        return SuggestResult(prefix.length, out)
    }

    private fun membersOf(ty: Ty): List<Entry> {
        return when (ty) {
            is Obj -> ty.members
            is Static -> {
                val cls = classNamed(ty.name)
                if (cls != null) classMembers(cls, true, 0) else data.membersOf(ty.name, true)
            }
            is Inst -> {
                val cls = classNamed(ty.name)
                if (cls != null) classMembers(cls, false, 0)
                else data.membersOf(ty.name, false) + if (ty.name != "Object") data.membersOf("Object", false) else emptyList()
            }
        }
    }

    private fun classMembers(cls: Cls, static: Boolean, depth: Int): List<Entry> {
        val result = LinkedHashMap<String, Entry>()
        for (m in cls.members) if (m.isStatic == static) result.putIfAbsent(m.name, m)
        val parent = cls.parent?.substringAfterLast('.')
        if (parent != null && depth < 8) {
            val pc = classNamed(parent)
            val inherited = if (pc != null) classMembers(pc, static, depth + 1)
            else data.membersOf(parent, static) + if (!static) data.membersOf("Object", false) else emptyList()
            for (m in inherited) result.putIfAbsent(m.name, m)
        } else if (!static) {
            for (m in data.membersOf("Object", false)) result.putIfAbsent(m.name, m)
        }
        return result.values.toList()
    }

    private fun fromMember(e: Entry, owner: String?): Suggestion {
        val qualified = if (owner != null) "$owner." else ""
        val detail = when (e.kind) {
            SuggestKind.METHOD, SuggestKind.FUNCTION -> "(method) $qualified${e.name}${e.sig ?: "()"}"
            else -> "(property) $qualified${e.name}: ${e.sig ?: typeName(e.typeExpr?.let { typeOfExpr(it) })}"
        }
        return Suggestion(
            label = e.name,
            kind = e.kind,
            detail = detail,
            documentation = e.doc,
            sortText = SuggestFactory.sortKey("11", e.name),
            deprecated = e.deprecated,
        )
    }

    // ---------------------------------------------------------------------------------------------
    // global (unqualified) completion
    // ---------------------------------------------------------------------------------------------

    private fun global(before: String, start: Int, prefix: String, manual: Boolean): SuggestResult {
        if (prefix.isEmpty() && !manual) return SuggestResult.NONE

        val head = before.substring(0, start).trimEnd()
        val lastWord = head.takeLastWhile { isIdentChar(it) }
        if (lastWord in DECLARATION_WORDS) return SuggestResult.NONE
        val afterNew = lastWord == "new" || lastWord == "extends"

        val out = LinkedHashMap<String, Suggestion>()
        fun accept(name: String) = prefix.isEmpty() || Scan.isSubsequence(prefix, name)

        for (s in visibleSymbols()) {
            if (!accept(s.name) || s.name in out) continue
            if (afterNew && s.kind != SuggestKind.CLASS) continue
            if (s.name == prefix && occurrences(s.name) <= 1) continue
            out[s.name] = fromSymbol(s)
        }
        for (g in data.globals) {
            if (!accept(g.name) || g.name in out) continue
            if (afterNew && g.kind != SuggestKind.CLASS) continue
            out[g.name] = fromGlobal(g)
        }
        val result = ArrayList<Suggestion>(out.values)
        if (!afterNew) {
            for (s in data.snippets) if (accept(s.name)) result.add(SuggestFactory.fromSnippet(s))
        }
        return SuggestResult(prefix.length, result)
    }

    private fun fromGlobal(g: Entry): Suggestion {
        val detail = when (g.kind) {
            SuggestKind.FUNCTION -> "function ${g.name}${g.sig ?: "()"}"
            SuggestKind.CLASS -> "class ${g.name}"
            SuggestKind.INTERFACE -> "interface ${g.name}"
            SuggestKind.MODULE -> "namespace ${g.name}"
            SuggestKind.CONSTANT -> "const ${g.name}: ${g.sig ?: "any"}"
            SuggestKind.VARIABLE -> "var ${g.name}: ${g.sig ?: "any"}"
            else -> null
        }
        return Suggestion(
            label = g.name,
            kind = g.kind,
            detail = detail,
            documentation = g.doc,
            sortText = SuggestFactory.sortKey("15", g.name),
            deprecated = g.deprecated,
        )
    }

    private fun fromSymbol(s: Sym): Suggestion {
        val detail = when (s.kind) {
            SuggestKind.FUNCTION -> "function ${s.name}${s.sig ?: "()"}"
            SuggestKind.CLASS -> "class ${s.name}"
            else -> "${s.declKw ?: "var"} ${s.name}: ${typeName(symbolType(s))}"
        }
        return Suggestion(
            label = s.name,
            kind = s.kind,
            detail = detail,
            sortText = SuggestFactory.sortKey("11", s.name),
        )
    }

    private fun occurrences(name: String): Int {
        var count = 0
        var from = 0
        while (true) {
            val i = code.indexOf(name, from)
            if (i < 0) break
            val b = i == 0 || !isIdentChar(code[i - 1])
            val a = i + name.length >= code.length || !isIdentChar(code[i + name.length])
            if (b && a) count++
            from = i + name.length
        }
        return count
    }

    // ---------------------------------------------------------------------------------------------
    // receiver extraction & type inference
    // ---------------------------------------------------------------------------------------------

    /** Extracts the expression that precedes the dot at index [end] (exclusive). */
    private fun extractReceiver(s: String, end: Int): String {
        var i = end - 1
        while (i >= 0 && (s[i] == ' ' || s[i] == '\t')) i--
        val stop = i + 1
        while (i >= 0) {
            val c = s[i]
            if (isIdentChar(c)) {
                while (i >= 0 && isIdentChar(s[i])) i--
                var j = i
                while (j >= 0 && s[j] == ' ') j--
                if (j >= 1 && s[j] == '.' && s[j - 1] == '?') {
                    i = j - 2
                } else if (j >= 0 && s[j] == '.' && !(j >= 1 && s[j - 1] == '.')) {
                    i = j - 1
                } else {
                    // `new Foo()` keeps its keyword
                    if (j >= 2 && s.regionMatches(j - 2, "new", 0, 3) && (j - 3 < 0 || !isIdentChar(s[j - 3]))) {
                        i = j - 3
                    }
                    break
                }
                while (i >= 0 && s[i] == ' ') i--
            } else if (c == ')' || c == ']') {
                val open = matchBackward(s, i)
                if (open < 0) return ""
                i = open - 1
                while (i >= 0 && s[i] == ' ') i--
                if (i >= 0 && (isIdentChar(s[i]) || s[i] == ')' || s[i] == ']')) continue
                break
            } else if (c == '\'' || c == '"' || c == '`') {
                val k = s.lastIndexOf(c, i - 1)
                if (k < 0) return ""
                i = k - 1
                break
            } else {
                break
            }
        }
        return s.substring(i + 1, stop).trim()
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

    private fun typeOfExpr(exprRaw: String): Ty? {
        if (evalDepth > 6) return null
        var e = exprRaw.trim()
        if (e.isEmpty()) return null
        evalDepth++
        try {
            var awaited = false
            if (e.startsWith("await ")) {
                awaited = true
                e = e.substring(6).trim()
            }
            var ty = chainType(e)
            if (awaited) ty = unwrapPromise(ty)
            return ty
        } finally {
            evalDepth--
        }
    }

    private fun unwrapPromise(ty: Ty?): Ty? {
        if (ty is Inst && ty.name == "Promise") return ty.arg?.let { tyFromString(it) }
        return ty
    }

    private fun skipWs(e: String, from: Int): Int {
        var i = from
        while (i < e.length && e[i].isWhitespace()) i++
        return i
    }

    private fun chainType(e: String): Ty? {
        val n = e.length
        var i = 0
        var cur: Ty?
        val c = e[0]
        when {
            c == '\'' || c == '"' || c == '`' -> {
                val close = e.indexOf(c, 1)
                if (close < 0) return null
                i = close + 1
                cur = Inst("String")
            }
            c.isDigit() -> {
                while (i < n && (e[i].isLetterOrDigit() || e[i] == '_' ||
                        (e[i] == '.' && i + 1 < n && e[i + 1].isDigit()))
                ) i++
                cur = Inst("Number")
            }
            c == '[' -> {
                val close = Scan.findMatching(e, 0)
                if (close < 0) return null
                i = close + 1
                cur = Inst("Array")
            }
            c == '{' -> {
                val close = Scan.findMatching(e, 0)
                if (close < 0) return null
                i = close + 1
                cur = Obj(objectLiteralMembers(e, 0, close))
            }
            c == '(' -> {
                val close = Scan.findMatching(e, 0)
                if (close < 0) return null
                i = close + 1
                val after = skipWs(e, i)
                if (e.startsWith("=>", after)) return Inst("Function")
                cur = typeOfExpr(e.substring(1, close))
            }
            c == '/' -> {
                val close = e.indexOf('/', 1)
                if (close < 0) return null
                i = close + 1
                while (i < n && e[i].isLetter()) i++
                cur = Inst("RegExp")
            }
            e.startsWith("new ") -> {
                var j = skipWs(e, 4)
                val nameStart = j
                while (j < n && (isIdentChar(e[j]) || e[j] == '.')) j++
                val last = e.substring(nameStart, j).substringAfterLast('.')
                j = skipWs(e, j)
                if (j < n && e[j] == '(') {
                    val close = Scan.findMatching(e, j)
                    if (close < 0) return null
                    j = close + 1
                }
                i = j
                cur = if (isKnownType(last)) Inst(last) else null
            }
            (e.startsWith("function") && (e.length == 8 || !isIdentChar(e[8]))) ||
                e.startsWith("async ") || ARROW_START.containsMatchIn(e) -> {
                return Inst("Function")
            }
            isIdentChar(c) -> {
                var j = 0
                while (j < n && isIdentChar(e[j])) j++
                val name = e.substring(0, j)
                j = skipWs(e, j)
                var isCall = false
                if (j < n && e[j] == '(') {
                    val close = Scan.findMatching(e, j)
                    if (close < 0) return null
                    isCall = true
                    j = close + 1
                }
                i = j
                cur = identType(name, isCall)
            }
            else -> return null
        }

        while (i < n && cur != null) {
            i = skipWs(e, i)
            if (i >= n) break
            var ch = e[i]
            if (ch == '?' && e.startsWith("?.", i)) {
                i++
                ch = '.'
            }
            if (ch == '.') {
                i = skipWs(e, i + 1)
                var j = i
                if (j < n && e[j] == '#') j++
                while (j < n && isIdentChar(e[j])) j++
                if (j == i) return null
                val name = e.substring(i, j)
                j = skipWs(e, j)
                var isCall = false
                if (j < n && e[j] == '(') {
                    val close = Scan.findMatching(e, j)
                    if (close < 0) return null
                    isCall = true
                    j = close + 1
                }
                i = j
                val entry = membersOf(cur).firstOrNull { it.name == name } ?: return null
                cur = entryType(entry, isCall)
            } else if (ch == '[') {
                val close = Scan.findMatching(e, i)
                if (close < 0) return null
                i = close + 1
                val arr = cur as? Inst
                cur = if (arr != null && arr.name == "Array") arr.arg?.let { tyFromString(it) } else null
            } else {
                return null
            }
        }
        return cur
    }

    private fun entryType(e: Entry, isCall: Boolean): Ty? {
        return when (e.kind) {
            SuggestKind.METHOD, SuggestKind.FUNCTION ->
                if (isCall) e.sig?.let { parseReturn(it) } else Inst("Function")
            else ->
                if (isCall) null
                else e.sig?.let { tyFromString(it) } ?: e.typeExpr?.let { typeOfExpr(it) }
        }
    }

    private fun parseReturn(sig: String): Ty? {
        if (!sig.startsWith("(")) return tyFromString(sig)
        val close = Scan.findMatching(sig, 0)
        if (close < 0) return null
        val rest = sig.substring(close + 1).trim().removePrefix(":").trim()
        return if (rest.isEmpty()) null else tyFromString(rest)
    }

    private fun identType(name: String, isCall: Boolean): Ty? {
        if (name == "this") return enclosingClass()?.let { Inst(it.name) }
        if (name == "super") return enclosingClass()?.parent?.let { Inst(it.substringAfterLast('.')) }

        val sym = findSymbol(name)
        if (sym != null) {
            return when (sym.kind) {
                SuggestKind.CLASS -> if (isCall) null else Static(sym.name)
                SuggestKind.FUNCTION -> null
                else -> if (isCall) null else symbolType(sym)
            }
        }
        if (classNamed(name) != null) return if (isCall) null else Static(name)

        val g = data.global(name) ?: return null
        return when (g.kind) {
            SuggestKind.VARIABLE, SuggestKind.CONSTANT -> if (isCall) null else g.sig?.let { tyFromString(it) }
            SuggestKind.CLASS -> if (isCall) Inst(name) else Static(name)
            SuggestKind.MODULE -> Static(name)
            SuggestKind.FUNCTION -> if (isCall) g.sig?.let { parseReturn(it) } else Inst("Function")
            else -> null
        }
    }

    private fun symbolType(sym: Sym): Ty? {
        sym.typeStr?.let { tyFromString(it) }?.let { return it }
        sym.typeExpr?.let { typeOfExpr(it) }?.let { return it }
        val n = Regex.escape(sym.name)
        val param = safeRegex("""@param\s*\{([^\}]+)\}\s*\[?\s*$n\b""").find(t.raw)
        if (param != null) return tyFromString(param.groupValues[1])
        val typed = safeRegex("""@type\s*\{([^\}]+)\}\s*\*/\s*(?:export\s+)?(?:const|let|var)\s+$n\b""").find(t.raw)
        if (typed != null) return tyFromString(typed.groupValues[1])
        return null
    }

    private fun isKnownType(name: String): Boolean = data.hasType(name) || classNamed(name) != null

    /** Converts a TypeScript/JSDoc style type string into a [Ty]. */
    private fun tyFromString(raw: String): Ty? {
        var s = raw.trim().removeSuffix("?").trim()
        if (s.isEmpty()) return null
        val parts = Scan.splitTopLevel(s.replace('|', ','))
        if (parts.size > 1) {
            for (p in parts) {
                val r = tyFromString(p)
                if (r != null) return r
            }
            return null
        }
        s = parts.firstOrNull() ?: return null
        if (s.endsWith("[]")) return Inst("Array", s.removeSuffix("[]"))
        var arg: String? = null
        val lt = s.indexOf('<')
        if (lt > 0 && s.endsWith(">")) {
            arg = s.substring(lt + 1, s.length - 1)
            s = s.substring(0, lt)
        }
        val name = when (s) {
            "string" -> "String"
            "number" -> "Number"
            "boolean" -> "Boolean"
            "bigint" -> "BigInt"
            "symbol" -> "Symbol"
            "object", "Record" -> "Object"
            "function" -> "Function"
            "any", "unknown", "void", "never", "null", "undefined", "this" -> return null
            else -> s
        }
        if (name == "Array" && arg != null && arg.contains(',')) arg = null
        return if (isKnownType(name)) Inst(name, arg) else null
    }

    private fun typeName(ty: Ty?): String = when (ty) {
        null -> "any"
        is Inst -> if (ty.arg != null) "${ty.name}<${ty.arg}>" else ty.name
        is Static -> "typeof ${ty.name}"
        is Obj -> "{ ${ty.members.take(3).joinToString("; ") { it.name }}${if (ty.members.size > 3) "; …" else ""} }"
    }

    // ---------------------------------------------------------------------------------------------
    // document model
    // ---------------------------------------------------------------------------------------------

    private fun classNamed(name: String): Cls? = classes.firstOrNull { it.name == name }

    private fun enclosingClass(): Cls? {
        return classes.filter { cursor > it.bodyStart && cursor <= it.bodyEnd }.maxByOrNull { it.bodyStart }
    }

    private fun findSymbol(name: String): Sym? {
        val all = visibleSymbols().filter { it.name == name }
        if (all.isEmpty()) return null
        return all.lastOrNull { it.offset <= cursor } ?: all.first()
    }

    private fun visibleSymbols(): List<Sym> {
        val result = ArrayList<Sym>(symbols)
        for (fn in fns) {
            if (cursor > fn.bodyStart && cursor <= fn.bodyEnd) {
                for ((name, type) in paramNames(fn.params)) {
                    result.add(Sym(name, SuggestKind.VARIABLE, "(parameter)", null, type, null, fn.bodyStart))
                }
            }
        }
        return result
    }

    private fun paramNames(params: String): List<Pair<String, String?>> {
        val out = ArrayList<Pair<String, String?>>()
        for (raw in Scan.splitTopLevel(params)) {
            var p = raw.removePrefix("...").trim()
            if (p.startsWith("{") || p.startsWith("[")) {
                for (m in IDENT.findAll(p)) out.add(m.value to null)
                continue
            }
            val eq = p.indexOf('=')
            if (eq >= 0) p = p.substring(0, eq).trim()
            val colon = p.indexOf(':')
            val type = if (colon >= 0) p.substring(colon + 1).trim() else null
            val name = if (colon >= 0) p.substring(0, colon) else p
            val ident = name.trim().removeSuffix("?")
            if (ident.isNotEmpty() && ident.all { isIdentChar(it) }) out.add(ident to type)
        }
        return out
    }

    private fun parseFns(): List<Fn> {
        val result = ArrayList<Fn>()
        val seen = HashSet<Int>()

        fun add(openParen: Int) {
            val closeParen = Scan.findMatching(code, openParen)
            if (closeParen < 0) return
            var p = skipWs(code, closeParen + 1)
            if (p < code.length && code[p] == ':') {
                // return type annotation
                val brace = code.indexOf('{', p)
                if (brace < 0) return
                p = brace
            }
            if (p >= code.length || code[p] != '{') return
            if (!seen.add(p)) return
            val end = Scan.findMatching(code, p).let { if (it < 0) code.length else it }
            result.add(Fn(code.substring(openParen + 1, closeParen), p, end))
        }

        for (m in RE_FUNCTION.findAll(code)) add(m.range.last)
        for (m in RE_METHOD.findAll(code)) {
            val name = m.groupValues[1]
            if (name !in NOT_METHOD) add(m.range.last)
        }
        for (m in RE_ARROW.findAll(code)) {
            val params = m.groupValues[1]
            val brace = m.range.last
            if (!seen.add(brace)) continue
            val end = Scan.findMatching(code, brace).let { if (it < 0) code.length else it }
            result.add(Fn(params.removePrefix("(").removeSuffix(")"), brace, end))
        }
        return result
    }

    private fun parseClasses(): List<Cls> {
        val result = ArrayList<Cls>()
        for (m in RE_CLASS.findAll(code)) {
            val name = m.groupValues[1]
            val parent = m.groupValues[2].ifEmpty { null }
            val open = m.range.last
            val close = Scan.findMatching(code, open).let { if (it < 0) code.length else it }
            result.add(Cls(name, parent, open, close, classMembersOf(open, close)))
        }
        return result
    }

    private fun classMembersOf(open: Int, close: Int): List<Entry> {
        val top = Scan.topLevelOnly(code, open + 1, close)
        val base = open + 1
        val out = LinkedHashMap<String, Entry>()

        for (m in RE_CLASS_METHOD.findAll(top)) {
            val isStatic = m.groupValues[1].isNotEmpty()
            val accessor = m.groupValues[2]
            val name = m.groupValues[3]
            if (name == "constructor" || name in NOT_METHOD) continue
            val params = m.groupValues[4].replace(safeRegex("""\s+"""), " ").trim()
            val key = (if (isStatic) "static " else "") + name
            if (accessor.isNotEmpty()) {
                out.putIfAbsent(key, Entry(SuggestKind.FIELD, name, isStatic = isStatic))
            } else {
                out[key] = Entry(SuggestKind.METHOD, name, sig = "($params)", isStatic = isStatic)
            }
        }
        for (m in RE_CLASS_FIELD.findAll(top)) {
            val isStatic = m.groupValues[1].isNotEmpty()
            val name = m.groupValues[2]
            if (name in NOT_METHOD || name == "static" || name == "async" || name == "get" || name == "set") continue
            val key = (if (isStatic) "static " else "") + name
            var expr: String? = null
            if (m.value.trimEnd().endsWith("=")) {
                expr = Scan.readExpression(code, base + m.range.last + 1)
            }
            out.putIfAbsent(key, Entry(SuggestKind.FIELD, name, typeExpr = expr, isStatic = isStatic))
        }
        for (m in RE_THIS_ASSIGN.findAll(code.substring(base, minOf(close, code.length)))) {
            val name = m.groupValues[1]
            val expr = Scan.readExpression(code, base + m.range.last + 1)
            out.putIfAbsent(name, Entry(SuggestKind.FIELD, name, typeExpr = expr))
        }
        return out.values.toList()
    }

    private fun objectLiteralMembers(src: String, open: Int, close: Int): List<Entry> {
        val top = Scan.topLevelOnly(src, open + 1, close)
        val base = open + 1
        val out = LinkedHashMap<String, Entry>()
        for (m in RE_OBJ_METHOD.findAll(top)) {
            val name = m.groupValues[1]
            if (name in NOT_METHOD) continue
            val params = m.groupValues[2].replace(safeRegex("""\s+"""), " ").trim()
            out[name] = Entry(SuggestKind.METHOD, name, sig = "($params)")
        }
        for (m in RE_OBJ_PROP.findAll(top)) {
            val name = m.groupValues[1]
            if (name in out) continue
            val expr = Scan.readExpression(src, base + m.range.last + 1)
            val isFn = expr.startsWith("function") || ARROW_START.containsMatchIn(expr)
            out[name] = if (isFn) Entry(SuggestKind.METHOD, name, sig = "()")
            else Entry(SuggestKind.PROPERTY, name, typeExpr = expr)
        }
        for (m in RE_OBJ_SHORT.findAll("$top,")) {
            val name = m.groupValues[1]
            if (name !in out) out[name] = Entry(SuggestKind.PROPERTY, name, typeExpr = name)
        }
        return out.values.toList()
    }

    private fun parseSymbols(): List<Sym> {
        val out = ArrayList<Sym>()

        for (m in RE_FUNCTION.findAll(code)) {
            val name = m.groupValues[1]
            if (name.isEmpty()) continue
            val open = m.range.last
            val close = Scan.findMatching(code, open)
            val sig = if (close > 0) "(" + code.substring(open + 1, close).replace(safeRegex("""\s+"""), " ").trim() + ")" else null
            out.add(Sym(name, SuggestKind.FUNCTION, null, null, null, sig, m.range.first))
        }
        for (c in classes) out.add(Sym(c.name, SuggestKind.CLASS, null, null, null, null, c.bodyStart))

        for (m in RE_DECL.findAll(code)) {
            val kw = m.groupValues[1]
            val name = m.groupValues[2]
            var p = m.range.last + 1
            while (p < code.length && (code[p] == ' ' || code[p] == '\t')) p++
            var typeStr: String? = null
            if (p < code.length && code[p] == ':') {
                var q = p + 1
                while (q < code.length && code[q] != '=' && code[q] != ';' && code[q] != '\n') q++
                typeStr = code.substring(p + 1, q).trim()
                p = q
            }
            var expr: String? = null
            if (p < code.length && code[p] == '=' && p + 1 < code.length && code[p + 1] != '=' && code[p + 1] != '>') {
                expr = Scan.readExpression(code, p + 1)
            }
            var kind = SuggestKind.VARIABLE
            var sig: String? = null
            if (expr != null) {
                if (expr.startsWith("function") || ARROW_START.containsMatchIn(expr)) {
                    kind = SuggestKind.FUNCTION
                    val open = expr.indexOf('(')
                    if (open >= 0) {
                        val close = Scan.findMatching(expr, open)
                        if (close > 0) sig = "(" + expr.substring(open + 1, close).replace(safeRegex("""\s+"""), " ").trim() + ")"
                    }
                } else if (expr.startsWith("class")) {
                    kind = SuggestKind.CLASS
                }
            }
            out.add(Sym(name, kind, kw, if (kind == SuggestKind.VARIABLE) expr else null, typeStr, sig, m.range.first))
        }
        for (m in RE_DESTR.findAll(code)) {
            val open = m.range.last
            val close = Scan.findMatching(code, open)
            if (close < 0) continue
            for (part in Scan.splitTopLevel(code.substring(open + 1, close))) {
                var p = part.removePrefix("...").trim()
                val eq = p.indexOf('=')
                if (eq >= 0) p = p.substring(0, eq).trim()
                val colon = p.indexOf(':')
                if (colon >= 0) p = p.substring(colon + 1).trim()
                if (p.isNotEmpty() && p.all { isIdentChar(it) }) {
                    out.add(Sym(p, SuggestKind.VARIABLE, "const", null, null, null, m.range.first))
                }
            }
        }
        for (m in RE_IMPORT.findAll(code)) {
            val def = m.groupValues[1]
            val ns = m.groupValues[2]
            val named = m.groupValues[3]
            if (def.isNotEmpty()) out.add(Sym(def, SuggestKind.VARIABLE, "import", null, null, null, m.range.first))
            if (ns.isNotEmpty()) out.add(Sym(ns, SuggestKind.MODULE, "import", null, null, null, m.range.first))
            for (part in named.split(',')) {
                val nm = part.trim().substringAfter(" as ").trim()
                if (nm.isNotEmpty() && nm.all { isIdentChar(it) }) {
                    out.add(Sym(nm, SuggestKind.VARIABLE, "import", null, null, null, m.range.first))
                }
            }
        }
        return out
    }

    private companion object {
        val DECLARATION_WORDS = setOf("function", "class", "const", "let", "var")

        val NOT_METHOD = setOf(
            "if", "for", "while", "switch", "function", "return", "typeof", "with", "else", "do",
            "new", "delete", "void", "throw", "in", "of", "await", "yield", "case", "super",
        )

        val IDENT = safeRegex("""[A-Za-z_\$][\w\$]*""")
        val ARROW_START = safeRegex("""^(?:async\s+)?(?:\((?:[^()]|\([^()]*\))*\)|[A-Za-z_\$][\w\$]*)\s*=>""")

        val RE_FUNCTION = safeRegex("""\bfunction\b\s*\*?\s*([A-Za-z_\$][\w\$]*)?\s*\(""")
        val RE_ARROW = safeRegex("""(\((?:[^()]|\([^()]*\))*\)|[A-Za-z_\$][\w\$]*)\s*=>\s*\{""")
        val RE_METHOD = safeRegex(
            """(?:^|[\s;,\{\}])(?:(?:static|async|get|set)\s+)*\*?\s*(#?[A-Za-z_\$][\w\$]*)\s*\(""",
            RegexOption.MULTILINE,
        )
        val RE_CLASS = safeRegex("""\bclass\s+([A-Za-z_\$][\w\$]*)(?:\s+extends\s+([A-Za-z_\$][\w\$.]*))?\s*\{""")
        val RE_DECL = safeRegex("""\b(const|let|var)\s+([A-Za-z_\$][\w\$]*)""")
        val RE_DESTR = safeRegex("""\b(?:const|let|var)\s*([\[\{])""")
        val RE_IMPORT = safeRegex(
            """\bimport\s+(?:([A-Za-z_\$][\w\$]*)\s*(?:,\s*)?)?(?:\*\s*as\s+([A-Za-z_\$][\w\$]*)|\{([^\}]*)\})?\s*from\b""",
        )

        val RE_CLASS_METHOD = safeRegex(
            """(?:^|[;\}\s])(static\s+)?(?:async\s+)?(?:(get|set)\s+)?\*?\s*(#?[A-Za-z_\$][\w\$]*)\s*\(([^)]*)\)\s*\{""",
        )
        val RE_CLASS_FIELD = safeRegex(
            """^[ \t]*(static\s+)?(#?[A-Za-z_\$][\w\$]*)[ \t]*(?:=|;|$)""",
            RegexOption.MULTILINE,
        )
        val RE_THIS_ASSIGN = safeRegex("""\bthis\.(#?[A-Za-z_\$][\w\$]*)\s*=(?![=>])""")

        val RE_OBJ_METHOD = safeRegex(
            """(?:^|[,\{])\s*(?:(?:async|get|set)\s+)*\*?\s*([A-Za-z_\$][\w\$]*)\s*\(([^)]*)\)\s*\{""",
        )
        val RE_OBJ_PROP = safeRegex("""(?:^|[,\{])\s*([A-Za-z_\$][\w\$]*)\s*:""")
        val RE_OBJ_SHORT = safeRegex("""(?:^|[,\{])\s*([A-Za-z_\$][\w\$]*)\s*(?=[,\}])""")
    }
}
