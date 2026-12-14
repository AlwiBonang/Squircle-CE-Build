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

import java.util.IdentityHashMap

/**
 * Python suggestions: keywords, built-ins, snippets, names in scope, symbols declared in the document,
 * member completion after `.` (built-in types, standard library modules, classes of the document)
 * and `import` / `from ... import` completion.
 *
 * Comments and strings are ignored.
 */
internal class PythonProvider(
    private val data: CompletionData,
    project: (() -> ProjectRoot?)? = null,
) : ScriptProvider {

    /** Files of the project that `from module import ...` can name. */
    private val modules = PythonModules(project)

    override fun suggest(
        doc: DocView,
        line: Int,
        column: Int,
        manual: Boolean,
        words: WordSource?,
    ): SuggestResult {
        val text = DocText.build(doc, line, column, Syntax.PYTHON)
        if (text.state != LexState.CODE) return SuggestResult.NONE
        return PySession(data, text, words, modules).run(manual)
    }
}

private val IMPORT_LINE = safeRegex("""^[ \t]*(?:import|from)[ \t]""")

/** True when the text before the cursor is (the start of) an `import` / `from ... import` statement. */
internal fun isPythonImportLine(before: String): Boolean = IMPORT_LINE.containsMatchIn(before)

private sealed class PyTy
private class PyInst(val name: String) : PyTy()
private class PyClassRef(val name: String) : PyTy()
private class PyModule(val name: String) : PyTy()

private class PyLine(val start: Int, val end: Int, val indent: Int, val blank: Boolean) {
    var fn: PyFn? = null
    var cls: PyClass? = null
}

private class PyFn(
    val name: String,
    val params: String,
    val ret: String?,
    val lineStart: Int,
    val bodyStart: Int,
    val bodyEnd: Int,
    val indent: Int,
)

private class PyClass(
    val name: String,
    val bases: List<String>,
    val bodyStart: Int,
    val bodyEnd: Int,
    val indent: Int,
    val members: List<Entry>,
)

private class PySession(
    private val data: CompletionData,
    private val t: DocText,
    private val words: WordSource?,
    private val modules: PythonModules? = null,
) {

    private val code = t.code
    private val cursor = t.cursor
    private val entryAt = IdentityHashMap<Entry, Int>()

    private val lines: List<PyLine> by lazy { splitLines() }
    private val fns: List<PyFn> by lazy { parseFns() }
    private val classes: List<PyClass> by lazy { parseClasses() }
    private val bindings: Imports by lazy { parseImports() }

    // ---------------------------------------------------------------------------------------------
    // entry point
    // ---------------------------------------------------------------------------------------------

    fun run(manual: Boolean): SuggestResult {
        val before = t.codeLineBefore
        importContext(before)?.let { return it }

        var start = before.length
        while (start > 0 && isIdent(before[start - 1])) start--
        val prefix = before.substring(start)
        if (prefix.firstOrNull()?.isDigit() == true) return SuggestResult.NONE
        val head = before.substring(0, start)

        if (head.endsWith(".")) {
            if (head.endsWith("..")) return SuggestResult.NONE
            return member(head, head.length - 1, prefix)
        }
        if (head.trimStart().startsWith("@")) return decorator(prefix)
        return global(head, prefix, manual)
    }

    private fun isIdent(c: Char) = c == '_' || c.isLetterOrDigit()

    // ---------------------------------------------------------------------------------------------
    // import / from ... import
    // ---------------------------------------------------------------------------------------------

    private fun importContext(before: String): SuggestResult? {
        RE_FROM_IMPORT.matchEntire(before)?.let { m ->
            val module = m.groupValues[1]
            val typed = m.groupValues[2]
            val out = ArrayList<Suggestion>()
            // A file of the project comes before a standard library module of the same name, like at run time.
            val local = modules?.lookup(module)
            if (local != null) {
                for (e in local.entries) {
                    if (e.name.startsWith("_") && !typed.startsWith("_")) continue
                    if (typed.isNotEmpty() && !Scan.isSubsequence(typed, e.name)) continue
                    out.add(fromEntry(e, "10", " from ${local.fileName}", plain = true))
                }
                return SuggestResult(typed.length, out)
            }
            val owner = resolveModuleKey(module) ?: return SuggestResult.NONE
            for (e in data.statics[owner]?.members?.values.orEmpty()) {
                if (typed.isNotEmpty() && !Scan.isSubsequence(typed, e.name)) continue
                out.add(fromEntry(e, "15", plain = true))
            }
            return SuggestResult(typed.length, out)
        }
        RE_IMPORT_NAME.matchEntire(before)?.let { m ->
            val typed = m.groupValues[1]
            val out = ArrayList<Suggestion>()
            for (e in data.statics[MODULES]?.members?.values.orEmpty()) {
                val ok = if (typed.contains('.')) e.name.startsWith(typed, ignoreCase = true)
                else typed.isEmpty() || Scan.isSubsequence(typed, e.name)
                if (!ok) continue
                out.add(
                    Suggestion(
                        label = e.name,
                        kind = SuggestKind.MODULE,
                        detail = "(module) ${e.name}",
                        documentation = e.doc,
                        sortText = SuggestFactory.sortKey("15", e.name),
                    ),
                )
            }
            return SuggestResult(typed.length, out)
        }
        return null
    }

    /** `from . import x` and friends are resolved through the local imports, the rest is a module name. */
    private fun resolveModuleKey(module: String): String? {
        if (data.statics.containsKey(module)) return module
        return null
    }

    // ---------------------------------------------------------------------------------------------
    // decorators
    // ---------------------------------------------------------------------------------------------

    private fun decorator(prefix: String): SuggestResult {
        val out = LinkedHashMap<String, Suggestion>()
        for (name in DECORATORS) {
            if (prefix.isEmpty() || Scan.isSubsequence(prefix, name)) {
                out[name] = Suggestion(name, SuggestKind.FUNCTION, detail = "@$name", sortText = SuggestFactory.sortKey("11", name))
            }
        }
        for (f in fns) {
            if (f.name in out || (prefix.isNotEmpty() && !Scan.isSubsequence(prefix, f.name))) continue
            out[f.name] = Suggestion(f.name, SuggestKind.FUNCTION, detail = "def ${f.name}(${clean(f.params)})", sortText = SuggestFactory.sortKey("12", f.name))
        }
        return SuggestResult(prefix.length, out.values.toList())
    }

    // ---------------------------------------------------------------------------------------------
    // members
    // ---------------------------------------------------------------------------------------------

    private fun member(head: String, dot: Int, prefix: String): SuggestResult {
        val receiver = extractReceiver(head, dot)
        if (receiver.isEmpty()) return SuggestResult.NONE
        if (receiver.first().isDigit()) return SuggestResult.NONE
        val ty = typeOfExpr(receiver, cursor)
        val out = LinkedHashMap<String, Suggestion>()
        when (ty) {
            is PyModule -> {
                for (e in data.statics[ty.name]?.members?.values.orEmpty()) addMember(out, e, prefix)
            }
            is PyInst, is PyClassRef -> {
                val name = if (ty is PyInst) ty.name else (ty as PyClassRef).name
                val internal = receiver == "self" || receiver == "cls" || receiver.startsWith("super(")
                for (e in membersOf(name, ty is PyClassRef)) {
                    if (e.name.startsWith("_") && !prefix.startsWith("_") && !internal) continue
                    addMember(out, e, prefix)
                }
            }
            null -> {
                if (prefix.isNotEmpty()) {
                    for (w in words?.words(prefix).orEmpty()) {
                        if (w !in out) out[w] = Suggestion(w, SuggestKind.TEXT, sortText = SuggestFactory.sortKey("20", w))
                    }
                }
            }
        }
        return SuggestResult(prefix.length, out.values.toList())
    }

    private fun addMember(out: MutableMap<String, Suggestion>, e: Entry, prefix: String) {
        if (prefix.isNotEmpty() && !Scan.isSubsequence(prefix, e.name)) return
        if (e.name in out) return
        out[e.name] = fromEntry(e, "11")
    }

    private fun fromEntry(e: Entry, order: String, labelDetail: String? = null, plain: Boolean = false): Suggestion {
        val detail = when (e.kind) {
            SuggestKind.METHOD, SuggestKind.FUNCTION -> "def ${e.name}${e.sig ?: "()"}"
            SuggestKind.CLASS -> "class ${e.name}"
            SuggestKind.MODULE -> "(module) ${e.name}"
            SuggestKind.CONSTANT -> "${e.name}: ${e.sig ?: e.ret ?: "Any"}"
            else -> "(${if (e.kind == SuggestKind.PROPERTY) "property" else "variable"}) ${e.name}: ${e.sig ?: e.ret ?: "Any"}"
        }
        val sortOrder = if (e.name.startsWith("_")) "9" + order else order
        return Suggestion(
            label = e.name,
            kind = e.kind,
            labelDetail = labelDetail,
            detail = detail,
            documentation = e.doc,
            sortText = SuggestFactory.sortKey(sortOrder, e.name),
            deprecated = e.deprecated,
            plainInsert = plain,
        )
    }

    /** Members of a built-in type or of a class declared in the document, inherited ones included. */
    private fun membersOf(name: String, classObject: Boolean): List<Entry> {
        val result = LinkedHashMap<String, Entry>()
        val visited = HashSet<String>()
        fun walk(n: String, depth: Int) {
            if (depth > 8 || !visited.add(n)) return
            val c = classByName(n)
            if (c != null) {
                for (m in c.members) result.putIfAbsent(m.name, m)
                for (b in c.bases) walk(b.substringBefore('['), depth + 1)
            } else {
                if (classObject) for (m in data.statics[n]?.members?.values.orEmpty()) result.putIfAbsent(m.name, m)
                for (m in data.membersOf(n, false)) result.putIfAbsent(m.name, m)
            }
        }
        walk(name, 0)
        return result.values.toList()
    }

    private fun lookupMember(typeName: String, member: String, classObject: Boolean): Entry? {
        return membersOf(typeName, classObject).firstOrNull { it.name == member }
    }

    /** Reads the expression that ends right before the `.` at [dot]: `self.items`, `os.path`, `foo(1).bar`, `"x"`. */
    private fun extractReceiver(head: String, dot: Int): String {
        var i = dot
        while (i > 0) {
            val c = head[i - 1]
            when {
                isIdent(c) || c == '.' -> i--
                c == ')' || c == ']' || c == '}' -> {
                    val open = matchBackwards(head, i - 1)
                    if (open < 0) break
                    i = open
                    // keep consuming the name in front of the call / subscript
                    if (i > 0 && (isIdent(head[i - 1]) || head[i - 1] == ')' || head[i - 1] == ']')) continue
                    break
                }
                c == '"' || c == '\'' -> {
                    val open = head.lastIndexOf(c, i - 2)
                    if (open < 0) break
                    i = open
                    break
                }
                else -> break
            }
        }
        return head.substring(i, dot).trim()
    }

    private fun matchBackwards(s: String, close: Int): Int {
        val closeCh = s[close]
        val openCh = when (closeCh) {
            ')' -> '('
            ']' -> '['
            else -> '{'
        }
        var depth = 0
        var i = close
        while (i >= 0) {
            val c = s[i]
            if (c == closeCh) depth++
            else if (c == openCh) {
                depth--
                if (depth == 0) return i
            }
            i--
        }
        return -1
    }

    // ---------------------------------------------------------------------------------------------
    // type inference
    // ---------------------------------------------------------------------------------------------

    private class Seg(val name: String, val calls: Int, val subscripted: Boolean)

    private var evalDepth = 0

    private fun typeOfExpr(expr: String, at: Int, depth: Int = 0): PyTy? {
        // `self.a = self.b` / `self.b = self.a` must not recurse forever
        if (evalDepth >= MAX_EVAL_DEPTH) return null
        evalDepth++
        try {
            return inferType(expr, at, depth)
        } finally {
            evalDepth--
        }
    }

    private fun inferType(expr: String, at: Int, depth: Int): PyTy? {
        val e = expr.trim()
        if (e.isEmpty() || depth > 6) return null
        val c = e[0]
        var base: PyTy? = null
        var rest = ""
        when {
            c == '"' || c == '\'' -> {
                val close = e.indexOf(c, 1)
                if (close < 0) return null
                base = PyInst("str"); rest = e.substring(close + 1)
            }
            c == '[' || c == '{' || c == '(' -> {
                val close = Scan.findMatching(e, 0)
                if (close < 0) return null
                val inner = e.substring(1, close).trim()
                rest = e.substring(close + 1)
                base = when (c) {
                    '[' -> PyInst("list")
                    '{' -> if (inner.isEmpty() || inner.contains(':')) PyInst("dict") else PyInst("set")
                    else -> if (inner.isEmpty() || Scan.splitTopLevel(inner).size > 1 || inner.endsWith(",")) PyInst("tuple")
                    else return typeOfExpr(inner + rest, at, depth + 1)
                }
            }
            c.isDigit() -> {
                val m = RE_NUMBER.find(e) ?: return null
                if (m.value.length != e.length) return null
                return PyInst(if (m.value.contains('.') || m.value.contains('e', true) && !m.value.startsWith("0x")) "float" else "int")
            }
            else -> {
                val segs = parseChain(e) ?: return null
                var cur = rootType(segs[0], at, depth) ?: return null
                for (k in 1 until segs.size) cur = memberType(cur, segs[k]) ?: return null
                return cur
            }
        }
        if (rest.isBlank()) return base
        val segs = parseChain(rest.trimStart('.')) ?: return null
        if (!rest.startsWith(".")) return null
        var cur: PyTy = base ?: return null
        for (s in segs) cur = memberType(cur, s) ?: return null
        return cur
    }

    private fun parseChain(expr: String): List<Seg>? {
        val segs = ArrayList<Seg>()
        var i = 0
        while (i < expr.length) {
            val start = i
            while (i < expr.length && isIdent(expr[i])) i++
            if (i == start) return null
            val name = expr.substring(start, i)
            var calls = 0
            var sub = false
            while (i < expr.length && (expr[i] == '(' || expr[i] == '[')) {
                val close = Scan.findMatching(expr, i)
                if (close < 0) return null
                if (expr[i] == '(') calls++ else sub = true
                i = close + 1
            }
            segs.add(Seg(name, calls, sub))
            if (i >= expr.length) break
            if (expr[i] != '.') return null
            i++
        }
        return segs.takeIf { it.isNotEmpty() }
    }

    private fun rootType(seg: Seg, at: Int, depth: Int): PyTy? {
        if (seg.subscripted) return null
        val name = seg.name
        val calls = seg.calls
        val enclosing = classAt(at)

        if (name == "super" && calls >= 1) {
            val base = enclosing?.bases?.firstOrNull()?.substringBefore('[') ?: "object"
            return PyInst(base)
        }
        if (calls == 0 && enclosing != null) {
            if (name == "self") return PyInst(enclosing.name)
            if (name == "cls") return PyClassRef(enclosing.name)
        }
        if (calls == 0) {
            bindings.modules[name]?.let { return PyModule(it) }
            bindings.names[name]?.let { (module, member) ->
                val key = "$module.$member"
                if (data.instances.containsKey(key)) return PyClassRef(key)
                if (data.statics.containsKey(key)) return PyModule(key)
                return data.statics[module]?.members?.get(member)?.let { entryType(it, 0) }
            }
        } else {
            bindings.names[name]?.let { (module, member) ->
                val key = "$module.$member"
                if (data.instances.containsKey(key)) return if (calls == 1) PyInst(key) else null
                return data.statics[module]?.members?.get(member)?.let { entryType(it, calls) }
            }
        }
        classByName(name)?.let { return if (calls == 0) PyClassRef(name) else if (calls == 1) PyInst(name) else null }
        fns.firstOrNull { it.name == name }?.let { fn ->
            return if (calls == 1) typeFromAnnotation(fn.ret) else null
        }
        if (calls == 0) variableType(name, at, depth)?.let { return it }
        val g = data.global(name) ?: return null
        return when (g.kind) {
            SuggestKind.CLASS -> when {
                !data.instances.containsKey(name) -> null
                calls == 0 -> PyClassRef(name)
                calls == 1 -> PyInst(name)
                else -> null
            }
            SuggestKind.FUNCTION -> if (calls == 1) retType(g) else null
            SuggestKind.CONSTANT, SuggestKind.VARIABLE -> if (calls == 0) typeFromAnnotation(g.sig) else null
            else -> null
        }
    }

    private fun memberType(cur: PyTy, seg: Seg): PyTy? {
        if (seg.subscripted) return null
        when (cur) {
            is PyModule -> {
                val key = cur.name + "." + seg.name
                if (data.instances.containsKey(key)) {
                    return when (seg.calls) {
                        0 -> PyClassRef(key)
                        1 -> PyInst(key)
                        else -> null
                    }
                }
                if (data.statics.containsKey(key)) return if (seg.calls == 0) PyModule(key) else null
                val e = data.statics[cur.name]?.members?.get(seg.name) ?: return null
                return entryType(e, seg.calls)
            }
            is PyInst -> {
                val e = lookupMember(cur.name, seg.name, false) ?: return null
                return entryType(e, seg.calls)
            }
            is PyClassRef -> {
                val e = lookupMember(cur.name, seg.name, true) ?: return null
                return entryType(e, seg.calls)
            }
        }
    }

    private fun entryType(e: Entry, calls: Int): PyTy? {
        val callable = e.kind == SuggestKind.METHOD || e.kind == SuggestKind.FUNCTION
        return when {
            callable && calls == 1 -> retType(e)
            callable || calls > 0 -> null
            else -> declaredType(e)
        }
    }

    private fun retType(e: Entry): PyTy? {
        return typeFromAnnotation(e.ret) ?: typeFromAnnotation(e.sig?.substringAfter("->", "")?.trim())
    }

    private fun declaredType(e: Entry): PyTy? {
        typeFromAnnotation(e.ret)?.let { return it }
        val expr = e.typeExpr
        if (expr != null) return typeOfExpr(expr, entryAt[e] ?: cursor, 3)
        return typeFromAnnotation(e.sig)
    }

    private fun typeFromAnnotation(raw: String?): PyTy? {
        var a = raw?.trim()?.trim('"', '\'')?.trim() ?: return null
        if (a.isEmpty()) return null
        if (a.startsWith("Optional[") && a.endsWith("]")) a = a.substring(9, a.length - 1).trim()
        if (a.contains('|')) a = a.split('|').map { it.trim() }.firstOrNull { it != "None" } ?: return null
        val base = a.substringBefore('[').trim()
        val name = TYPING_ALIASES[base] ?: base
        return nameToInst(name)
    }

    private fun nameToInst(name: String): PyTy? {
        if (name.isEmpty()) return null
        if (classByName(name) != null) return PyInst(name)
        if (data.instances.containsKey(name)) return PyInst(name)
        bindings.names[name]?.let { (m, n) ->
            val key = "$m.$n"
            if (data.instances.containsKey(key)) return PyInst(key)
        }
        if (name.contains('.')) {
            val head = name.substringBefore('.')
            val mod = bindings.modules[head] ?: head
            val key = mod + "." + name.substringAfter('.')
            if (data.instances.containsKey(key)) return PyInst(key)
        }
        return null
    }

    // variables ------------------------------------------------------------------------------------

    private fun variableType(name: String, at: Int, depth: Int): PyTy? {
        val chain = fnChainAt(at)
        for (fn in chain) {
            paramType(fn, name)?.let { return it }
            candidateIn(fn, name, at, depth)?.let { return it.ty }
        }
        return candidateIn(null, name, at, depth)?.ty
    }

    private class Found(val ty: PyTy?)

    private fun paramType(fn: PyFn, name: String): PyTy? {
        for (p in Scan.splitTopLevel(fn.params)) {
            val pn = p.trimStart('*').substringBefore(':').substringBefore('=').trim()
            if (pn != name) continue
            val ann = p.substringAfter(':', "").substringBefore('=').trim()
            if (ann.isNotEmpty()) return typeFromAnnotation(ann)
            val def = p.substringAfter('=', "").trim()
            if (def.isNotEmpty()) return typeOfExpr(def, fn.bodyStart, 4)
            return null
        }
        return null
    }

    /** The last assignment / `with ... as` / `except ... as` of [name] before [at] in the scope of [fn] (null: module). */
    private fun candidateIn(fn: PyFn?, name: String, at: Int, depth: Int): Found? {
        val assign = Regex("""^[ \t]*$name[ \t]*(?::[ \t]*([^=\n]+?))?[ \t]*=(?!=)[ \t]*""")
        val declare = Regex("""^[ \t]*$name[ \t]*:[ \t]*([^=\n]+?)[ \t]*$""")
        val with = Regex("""\bwith[ \t]+(.+?)[ \t]+as[ \t]+$name\b""")
        val except = Regex("""\bexcept[ \t]+([\w.]+)[^\n]*?\bas[ \t]+$name\b""")
        var best: Found? = null
        classes // assigns the owning class of every line
        val atModuleLevel = fnChainAt(at).isEmpty()
        for (ln in lines) {
            if (ln.start >= at && (fn != null || atModuleLevel)) break
            if (ln.blank) continue
            if (fn == null) {
                if (ln.fn != null || ln.cls != null) continue
            } else if (ln.fn !== fn) continue
            val text = code.substring(ln.start, ln.end)
            val a = assign.find(text)
            if (a != null) {
                val ann = a.groupValues[1]
                best = if (ann.isNotEmpty()) Found(typeFromAnnotation(ann))
                else Found(typeOfExpr(Scan.readExpression(code, ln.start + a.range.last + 1), ln.start, depth + 1))
                continue
            }
            declare.find(text)?.let { best = Found(typeFromAnnotation(it.groupValues[1])); return@let }
            with.find(text)?.let { m ->
                val expr = Scan.splitTopLevel(m.groupValues[1]).lastOrNull().orEmpty()
                best = Found(typeOfExpr(expr, ln.start, depth + 1))
            }
            except.find(text)?.let { m -> best = Found(typeFromAnnotation(m.groupValues[1])) }
        }
        return best
    }

    // ---------------------------------------------------------------------------------------------
    // global completion
    // ---------------------------------------------------------------------------------------------

    private fun global(head: String, prefix: String, manual: Boolean): SuggestResult {
        if (prefix.isEmpty() && !manual) return SuggestResult.NONE

        val previous = Regex("""(\w+)[ \t]+$""").find(head)?.groupValues?.get(1) ?: ""
        if (previous == "def" || previous == "class" || previous == "as" || previous == "import") return SuggestResult.NONE
        val classOnly = previous == "except" || previous == "raise" ||
            Regex("""\bclass[ \t]+\w+[ \t]*\([^)]*$""").containsMatchIn(head)

        val out = LinkedHashMap<String, Suggestion>()
        fun accept(name: String) = prefix.isEmpty() || Scan.isSubsequence(prefix, name)

        for (c in classes) {
            if (!accept(c.name) || c.name in out) continue
            out[c.name] = Suggestion(
                c.name, SuggestKind.CLASS,
                detail = "class ${c.name}" + if (c.bases.isEmpty()) "" else "(${c.bases.joinToString(", ")})",
                sortText = SuggestFactory.sortKey("11", c.name),
            )
        }
        if (!classOnly) {
            for (f in fns) {
                if (!accept(f.name) || f.name in out || !visibleFn(f)) continue
                out[f.name] = Suggestion(
                    f.name, SuggestKind.FUNCTION,
                    detail = "def ${f.name}(${clean(f.params)})" + (f.ret?.let { " -> $it" } ?: ""),
                    sortText = SuggestFactory.sortKey("11", f.name),
                )
            }
            addVariables(out, prefix)
        }
        for (g in data.globals) {
            if (classOnly && g.kind != SuggestKind.CLASS) continue
            if (!accept(g.name) || g.name in out) continue
            out[g.name] = fromGlobal(g)
        }
        val result = ArrayList<Suggestion>(out.values)
        if (!classOnly) for (s in data.snippets) if (accept(s.name)) result.add(SuggestFactory.fromSnippet(s))
        return SuggestResult(prefix.length, result)
    }

    private fun fromGlobal(g: Entry): Suggestion {
        val detail = when (g.kind) {
            SuggestKind.FUNCTION -> "def ${g.name}${g.sig ?: "()"}"
            SuggestKind.CLASS -> "class ${g.name}"
            SuggestKind.CONSTANT -> g.name + (g.sig?.let { ": $it" } ?: "")
            else -> null
        }
        return Suggestion(
            label = g.name,
            kind = g.kind,
            detail = detail,
            documentation = g.doc,
            sortText = SuggestFactory.sortKey(if (g.kind == SuggestKind.KEYWORD) "16" else "15", g.name),
            deprecated = g.deprecated,
        )
    }

    /** A function is visible by its bare name at module level, and from inside the function that declares it. */
    private fun visibleFn(f: PyFn): Boolean {
        val owner = lines.firstOrNull { it.start == f.lineStart } ?: return true
        if (owner.cls != null) return classAt(cursor) === owner.cls && fnChainAt(cursor).isEmpty()
        val ownerFn = owner.fn ?: return true
        return fnChainAt(cursor).any { it === ownerFn }
    }

    private fun addVariables(out: MutableMap<String, Suggestion>, prefix: String) {
        val names = LinkedHashMap<String, String>()
        val chain = fnChainAt(cursor)
        for (fn in chain) {
            for (p in Scan.splitTopLevel(fn.params)) {
                val n = p.trimStart('*').substringBefore(':').substringBefore('=').trim()
                if (n.isNotEmpty() && n != "/" && n.all { isIdent(it) }) names.putIfAbsent(n, "(parameter)")
            }
        }
        val currentClass = if (chain.isEmpty()) classAt(cursor) else null // also assigns the owning class of every line
        for (ln in lines) {
            if (ln.blank) continue
            val visible = when {
                ln.fn != null -> chain.any { it === ln.fn }
                ln.cls != null -> ln.cls === currentClass
                else -> true
            }
            if (!visible) continue
            val text = code.substring(ln.start, ln.end)
            collectNames(text, names)
        }
        for ((n, _) in bindings.modules) names.putIfAbsent(n, "(module)")
        for ((n, _) in bindings.names) names.putIfAbsent(n, "(import)")

        for ((n, kind) in names) {
            if (prefix.isNotEmpty() && !Scan.isSubsequence(prefix, n)) continue
            if (n in out || n == prefix && occurrences(n) <= 1) continue
            if (data.global(n)?.kind == SuggestKind.KEYWORD) continue
            val k = if (kind == "(module)") SuggestKind.MODULE else SuggestKind.VARIABLE
            out[n] = Suggestion(n, k, detail = "$kind $n", sortText = SuggestFactory.sortKey("11", n))
        }
    }

    private fun collectNames(text: String, out: MutableMap<String, String>) {
        RE_ASSIGN.find(text)?.let { m ->
            for (n in m.groupValues[1].split(',')) {
                val name = n.trim()
                if (name.isNotEmpty()) out.putIfAbsent(name, "(variable)")
            }
        }
        for (m in RE_FOR.findAll(text)) {
            for (n in m.groupValues[1].split(',', '(', ')', ' ', '\t')) {
                val name = n.trim()
                if (name.isNotEmpty() && name.all { isIdent(it) }) out.putIfAbsent(name, "(variable)")
            }
        }
        for (m in RE_AS.findAll(text)) out.putIfAbsent(m.groupValues[1], "(variable)")
        for (m in RE_WALRUS.findAll(text)) out.putIfAbsent(m.groupValues[1], "(variable)")
    }

    private fun occurrences(name: String): Int {
        var count = 0
        var i = code.indexOf(name)
        while (i >= 0) {
            val before = if (i > 0) code[i - 1] else ' '
            val after = if (i + name.length < code.length) code[i + name.length] else ' '
            if (!isIdent(before) && !isIdent(after)) count++
            i = code.indexOf(name, i + name.length)
        }
        return count
    }

    private fun clean(params: String): String = params.replace(WHITESPACE, " ").trim()

    // ---------------------------------------------------------------------------------------------
    // document structure
    // ---------------------------------------------------------------------------------------------

    private fun splitLines(): List<PyLine> {
        val result = ArrayList<PyLine>()
        var start = 0
        while (start <= code.length) {
            var end = code.indexOf('\n', start)
            if (end < 0) end = code.length
            var indent = 0
            while (start + indent < end && (code[start + indent] == ' ' || code[start + indent] == '\t')) indent++
            result.add(PyLine(start, end, indent, blank = start + indent >= end))
            if (end >= code.length) break
            start = end + 1
        }
        return result
    }

    /** Offset where the block that starts after [from] ends: the first non blank line indented at most [indent]. */
    private fun blockEnd(from: Int, indent: Int): Int {
        for (ln in lines) {
            if (ln.start <= from || ln.blank) continue
            if (ln.indent <= indent) return ln.start
        }
        return code.length
    }

    /** Position of the `:` that ends a `def` / `class` header, starting the search at [from]. */
    private fun headerColon(from: Int): Int {
        var depth = 0
        var i = from
        while (i < code.length) {
            val c = code[i]
            if (c == '(' || c == '[' || c == '{') depth++
            else if (c == ')' || c == ']' || c == '}') depth--
            else if (c == ':' && depth <= 0) return i
            else if (c == '\n' && depth <= 0) return -1
            i++
        }
        return -1
    }

    private fun parseFns(): List<PyFn> {
        val result = ArrayList<PyFn>()
        for (ln in lines) {
            if (ln.blank) continue
            val text = code.substring(ln.start, ln.end)
            val m = RE_DEF.find(text) ?: continue
            val open = ln.start + m.range.last
            val close = Scan.findMatching(code, open)
            if (close < 0) continue
            val colon = headerColon(close + 1)
            if (colon < 0) continue
            val ret = code.substring(close + 1, colon).substringAfter("->", "").trim().ifEmpty { null }
            val nl = code.indexOf('\n', colon).let { if (it < 0) code.length else it }
            result.add(
                PyFn(
                    name = m.groupValues[1],
                    params = code.substring(open + 1, close),
                    ret = ret,
                    lineStart = ln.start,
                    bodyStart = nl,
                    bodyEnd = blockEnd(nl, ln.indent),
                    indent = ln.indent,
                ),
            )
        }
        for (ln in lines) {
            ln.fn = result.filter { ln.start > it.bodyStart && ln.start < it.bodyEnd }.maxByOrNull { it.bodyStart }
        }
        return result
    }

    private fun parseClasses(): List<PyClass> {
        fns // assigns the owning function of every line
        val result = ArrayList<PyClass>()
        for (ln in lines) {
            if (ln.blank) continue
            val text = code.substring(ln.start, ln.end)
            val m = RE_CLASS.find(text) ?: continue
            var cursorPos = ln.start + m.range.last + 1
            var bases = emptyList<String>()
            if (cursorPos < code.length && code[cursorPos] == '(') {
                val close = Scan.findMatching(code, cursorPos)
                if (close < 0) continue
                bases = Scan.splitTopLevel(code.substring(cursorPos + 1, close))
                    .filter { !it.contains('=') && !it.startsWith("*") }
                cursorPos = close + 1
            }
            val colon = headerColon(cursorPos)
            if (colon < 0) continue
            val nl = code.indexOf('\n', colon).let { if (it < 0) code.length else it }
            val end = blockEnd(nl, ln.indent)
            result.add(PyClass(m.groupValues[1], bases, nl, end, ln.indent, emptyList()))
        }
        val withMembers = result.map { c -> PyClass(c.name, c.bases, c.bodyStart, c.bodyEnd, c.indent, membersOfClass(c)) }
        for (ln in lines) {
            ln.cls = withMembers.filter { ln.start > it.bodyStart && ln.start < it.bodyEnd }.maxByOrNull { it.bodyStart }
        }
        return withMembers
    }

    private fun membersOfClass(c: PyClass): List<Entry> {
        val members = LinkedHashMap<String, Entry>()
        val body = lines.filter { it.start > c.bodyStart && it.start < c.bodyEnd && !it.blank }
        val memberIndent = body.firstOrNull { it.indent > c.indent }?.indent ?: return emptyList()
        var decorators = ArrayList<String>()
        for (ln in body) {
            if (ln.indent != memberIndent) continue
            val text = code.substring(ln.start, ln.end)
            val trimmed = text.trim()
            if (trimmed.startsWith("@")) {
                decorators.add(trimmed.substring(1).takeWhile { isIdent(it) || it == '.' }.substringAfterLast('.'))
                continue
            }
            val def = RE_DEF.find(text)
            if (def != null) {
                val fn = fns.firstOrNull { it.lineStart == ln.start }
                val name = def.groupValues[1]
                if (fn != null && name !in members) {
                    val staticLike = "staticmethod" in decorators || "classmethod" in decorators
                    val isProperty = "property" in decorators || "cached_property" in decorators
                    val all = Scan.splitTopLevel(fn.params)
                    val params = if ("staticmethod" in decorators || all.isEmpty()) all else all.drop(1)
                    val sig = "(" + params.joinToString(", ") + ")" + (fn.ret?.let { " -> $it" } ?: "")
                    members[name] = Entry(
                        kind = if (isProperty) SuggestKind.PROPERTY else SuggestKind.METHOD,
                        name = name,
                        sig = if (isProperty) fn.ret else sig,
                        ret = fn.ret,
                        isStatic = staticLike,
                    )
                }
                decorators = ArrayList()
                continue
            }
            decorators = ArrayList()
            val typed = RE_CLASS_ATTR_TYPED.find(text)
            val plain = RE_CLASS_ATTR.find(text)
            when {
                typed != null && typed.groupValues[1] !in members -> {
                    val e = Entry(SuggestKind.FIELD, typed.groupValues[1], sig = typed.groupValues[2].trim(), ret = typed.groupValues[2].trim())
                    members[e.name] = e
                }
                plain != null && plain.groupValues[1] !in members -> {
                    val e = Entry(
                        SuggestKind.FIELD, plain.groupValues[1],
                        typeExpr = Scan.readExpression(code, ln.start + plain.range.last + 1),
                    )
                    entryAt[e] = ln.start
                    members[e.name] = e
                }
            }
        }
        val bodyText = code.substring(minOf(c.bodyStart, code.length), minOf(c.bodyEnd, code.length))
        for (m in RE_SELF_ATTR.findAll(bodyText)) {
            val name = m.groupValues[1]
            if (name in members) continue
            val abs = c.bodyStart + m.range.last + 1
            val ann = m.groupValues[2].trim()
            val e = if (ann.isNotEmpty()) Entry(SuggestKind.FIELD, name, sig = ann, ret = ann)
            else Entry(SuggestKind.FIELD, name, typeExpr = Scan.readExpression(code, abs))
            entryAt[e] = abs
            members[name] = e
        }
        return members.values.toList()
    }

    private fun classByName(name: String): PyClass? = classes.firstOrNull { it.name == name }

    private fun classAt(offset: Int): PyClass? =
        classes.filter { offset > it.bodyStart && offset <= it.bodyEnd }.maxByOrNull { it.bodyStart }

    private fun fnChainAt(offset: Int): List<PyFn> =
        fns.filter { offset > it.bodyStart && offset <= it.bodyEnd }.sortedByDescending { it.bodyStart }

    // ---------------------------------------------------------------------------------------------
    // imports
    // ---------------------------------------------------------------------------------------------

    private class Imports(
        /** local name -> module (`import numpy as np` => np -> numpy) */
        val modules: Map<String, String>,
        /** local name -> (module, member) for `from module import member as name` */
        val names: Map<String, Pair<String, String>>,
    )

    private fun parseImports(): Imports {
        val modules = LinkedHashMap<String, String>()
        val names = LinkedHashMap<String, Pair<String, String>>()
        for (ln in lines) {
            if (ln.blank) continue
            val text = code.substring(ln.start, ln.end)
            RE_IMPORT_STMT.find(text)?.let { m ->
                for (item in m.groupValues[1].split(',')) {
                    val parts = item.trim().split(Regex("""\s+as\s+"""))
                    val module = parts[0].trim()
                    if (module.isEmpty()) continue
                    if (parts.size > 1) modules[parts[1].trim()] = module
                    else modules[module.substringBefore('.')] = module.substringBefore('.')
                }
            }
            RE_FROM_STMT.find(text)?.let { m ->
                val module = m.groupValues[1]
                var list = m.groupValues[2]
                if (list.trim().startsWith("(")) {
                    val open = ln.start + text.indexOf('(', m.range.first + m.groupValues[0].indexOf(list.trim()))
                    val close = Scan.findMatching(code, open)
                    list = if (close > open) code.substring(open + 1, close) else list.trim().removePrefix("(")
                }
                for (item in list.replace('\n', ' ').split(',')) {
                    val parts = item.trim().trim('(', ')').trim().split(Regex("""\s+as\s+"""))
                    val member = parts[0].trim()
                    if (member.isEmpty() || member == "*") continue
                    names[parts.getOrElse(1) { member }.trim()] = module to member
                }
            }
        }
        return Imports(modules, names)
    }

    private companion object {

        const val MODULES = "__modules__"
        const val MAX_EVAL_DEPTH = 12

        val WHITESPACE = safeRegex("""\s+""")
        val RE_NUMBER = safeRegex("""^(?:0[xXbBoO][0-9a-fA-F_]+|\d[\d_]*(?:\.\d*)?(?:[eE][+-]?\d+)?)""")
        val RE_DEF = safeRegex("""^[ \t]*(?:async[ \t]+)?def[ \t]+([A-Za-z_]\w*)[ \t]*\(""")
        val RE_CLASS = safeRegex("""^[ \t]*class[ \t]+([A-Za-z_]\w*)[ \t]*""")
        val RE_CLASS_ATTR_TYPED = safeRegex("""^[ \t]*([A-Za-z_]\w*)[ \t]*:[ \t]*([^=\n]+?)[ \t]*(?:=(?!=).*)?${'$'}""")
        val RE_CLASS_ATTR = safeRegex("""^[ \t]*([A-Za-z_]\w*)[ \t]*=(?!=)[ \t]*""")
        val RE_SELF_ATTR = safeRegex("""\bself\.([A-Za-z_]\w*)[ \t]*(?::[ \t]*([^=\n]+?))?[ \t]*=(?!=)[ \t]*""")
        val RE_ASSIGN = safeRegex("""^[ \t]*([A-Za-z_]\w*(?:[ \t]*,[ \t]*[A-Za-z_]\w*)*)[ \t]*(?::[^=\n]*)?(?:=(?!=)|[-+*/%&|^@]=|//=|\*\*=|>>=|<<=)""")
        val RE_FOR = safeRegex("""\bfor[ \t]+([\w,\t ()]+?)[ \t]+in\b""")
        val RE_AS = safeRegex("""\bas[ \t]+([A-Za-z_]\w*)""")
        val RE_WALRUS = safeRegex("""\b([A-Za-z_]\w*)[ \t]*:=""")
        val RE_IMPORT_STMT = safeRegex("""^[ \t]*import[ \t]+([^#\n]+)""")
        val RE_FROM_STMT = safeRegex("""^[ \t]*from[ \t]+([.\w]+)[ \t]+import[ \t]+([^#\n]*)""")
        val RE_FROM_IMPORT = safeRegex("""^[ \t]*from[ \t]+([.\w]+)[ \t]+import[ \t]+(?:\(?[\w, \t]*[ ,(])?(\w*)""")
        val RE_IMPORT_NAME = safeRegex("""^[ \t]*(?:import|from)[ \t]+(?:[\w.]+[ \t]*,[ \t]*)*([\w.]*)""")

        val DECORATORS = listOf("property", "staticmethod", "classmethod", "abstractmethod", "dataclass", "cached_property", "wraps", "lru_cache", "cache")

        val TYPING_ALIASES = mapOf(
            "List" to "list", "Dict" to "dict", "Set" to "set", "FrozenSet" to "frozenset", "Tuple" to "tuple",
            "Text" to "str", "Sequence" to "list", "MutableMapping" to "dict", "Mapping" to "dict",
            "Iterable" to "list", "DefaultDict" to "dict",
        )
    }
}
