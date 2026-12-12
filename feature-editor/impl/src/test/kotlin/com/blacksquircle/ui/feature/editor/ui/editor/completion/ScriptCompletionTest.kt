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

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Behaviour checks of the VS Code style providers. They only touch the Android-free core
 * (model, lexer, providers) and read the bundled data files straight from `src/main/assets`.
 */
class ScriptCompletionTest {

    private val failures = ArrayList<String>()

    private fun check(name: String, condition: Boolean, extra: String = "") {
        if (!condition) failures += "$name $extra"
    }

    private fun data(name: String): CompletionData {
        val file = listOf("src/main/assets/completion/$name.txt", "feature-editor/impl/src/main/assets/completion/$name.txt")
            .map(::File).first { it.exists() }
        return CompletionData.parse(file.readText())
    }

    private fun lineCol(src: String): Triple<String, Int, Int> {
        val i = src.indexOf('|')
        val text = src.removeRange(i, i + 1)
        val before = text.substring(0, i)
        val line = before.count { it == '\n' }
        val col = i - (before.lastIndexOf('\n') + 1)
        return Triple(text, line, col)
    }

    private fun labels(p: ScriptProvider, src: String, manual: Boolean = false): List<String> {
        return result(p, src, manual).items.map { it.label }
    }

    private fun result(p: ScriptProvider, src: String, manual: Boolean = false): SuggestResult {
        val (t, l, c) = lineCol(src)
        return p.suggest(ListDocView(t), l, c, manual, null)
    }

    private fun assertNoFailures() {
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }


    @Test
    fun `callable completions become navigable snippets`() {
        val function = SnippetCompletionFactory.enrich(
            Suggestion(
                label = "str_replace",
                kind = SuggestKind.FUNCTION,
                detail = "function str_replace(search, replace, subject)",
            ),
        )
        check("function is snippet", function.isSnippet)
        check(
            "function inserts only empty parentheses",
            function.insertText == "str_replace(\${0})",
            function.insertText,
        )

        val method = SnippetCompletionFactory.enrich(
            Suggestion(
                label = "map",
                kind = SuggestKind.METHOD,
                detail = "(method) Array.map(callback: (value, index) => Result, thisArg?: any)",
            ),
        )
        check("method is snippet", method.isSnippet)
        check(
            "method has callable delimiters",
            method.insertText == "map(\${0})",
            method.insertText,
        )

        val zeroArgument = SnippetCompletionFactory.enrich(
            Suggestion(label = "toString", kind = SuggestKind.METHOD, detail = "(method) Object.toString()"),
        )
        check("zero argument callable", zeroArgument.insertText == "toString(\${0})", zeroArgument.insertText)
        assertNoFailures()
    }

    @Test
    fun `parameter hints follow the argument being typed`() {
        check("first argument", ParameterHints.countArgument("") == 0)
        check("second argument", ParameterHints.countArgument("a, ") == 1)
        check("nested call commas are skipped", ParameterHints.countArgument("f(a, b), ") == 1)
        check("commas in strings are skipped", ParameterHints.countArgument("\"a,b\", ") == 1)
        check("closed call ends the hint", ParameterHints.countArgument("a)") == -1)

        val parsed = SnippetCompletionFactory.parseSignature("function str_replace(search, replace, subject)")
        check("parsed signature", parsed != null && parsed.parameters.size == 3)
        val second = parsed!!.parameters[1]
        check("second range", parsed.text.substring(second.first, second.last + 1) == "replace", parsed.text)
        check("no parameter list", SnippetCompletionFactory.parseSignature("string") == null)
        assertNoFailures()
    }

    @Test
    fun `javascript suggestions`() {
        val js = JsProvider(data("javascript"))
        val d = data("javascript")

        // member completion on builtin namespaces
        var r = labels(js, "console.|")
        check("console. has log", "log" in r && "error" in r && r.size > 10, r.toString())
        r = labels(js, "console.lo|")
        check("console.lo filters to log", r.contains("log") && !r.contains("error"), r.toString())
        check("prefix length", result(js, "console.lo|").prefixLength == 2)
        r = labels(js, "Math.fl|")
        check("Math.fl -> floor", r == listOf("floor"), r.toString())
        r = labels(js, "JSON.|")
        check("JSON.", r.toSet() == setOf("parse", "stringify"), r.toString())

        // literals & chains
        r = labels(js, "'abc'.|")
        check("string literal members", "toUpperCase" in r && "map" !in r, r.take(5).toString())
        r = labels(js, "[1,2].|")
        check("array literal members", "map" in r && "push" in r)
        r = labels(js, "const s = 'x';\ns.tri|")
        check("var inferred string", r.contains("trim") && r.contains("trimStart"), r.toString())
        r = labels(js, "const parts = 'a,b'.split(',');\nparts.|")
        check("split() returns Array", "filter" in r && "length" in r, r.take(5).toString())
        r = labels(js, "const n = 5;\nn.toFi|")
        check("number var", r == listOf("toFixed"), r.toString())
        r = labels(js, "const m = new Map();\nm.|")
        check("new Map()", "set" in r && "has" in r && "size" in r)
        r = labels(js, "const el = document.getElementById('x');\nel.classList.|")
        check("chain getElementById().classList", "add" in r && "toggle" in r, r.toString())
        r = labels(js, "async function f() {\n  const res = await fetch('/x');\n  res.|\n}")
        check("await fetch -> Response", "json" in r && "ok" in r, r.take(5).toString())
        r = labels(js, "async function f() {\n  const res = await fetch('/x');\n  const d = await res.json();\n  (await fetch('y')).js|\n}")
        check("paren await", r == listOf("json"), r.toString())
        r = labels(js, "document.querySelector('a').|")
        check("call chain on document", "addEventListener" in r && "classList" in r)
        r = labels(js, "Promise.resolve(1).|")
        check("Promise.resolve().then", "then" in r && "catch" in r)

        // doc classes / objects
        val cls = """class Animal {
      static create() { return new Animal(); }
      constructor(name) { this.name = name; this.legs = 4; }
      speak() { return 1; }
      get label() { return this.name; }
    }
    class Dog extends Animal {
      bark() {}
      run() { this.| }
    }
    const d = new Dog('x');
    d.|
    Animal.|
    """
        fun only(marker: String): String {
            // keep only the requested '|' marker
            var t = cls
            val all = Regex("\\|").findAll(cls).map { it.range.first }.toList()
            val keep = cls.indexOf(marker) + marker.indexOf('|')
            for (p in all.reversed()) if (p != keep) t = t.removeRange(p, p + 1)
            // recompute keep after removals before it
            val removedBefore = all.count { it < keep && it != keep }
            return t.substring(0, keep - removedBefore) + "|" + t.substring(keep - removedBefore)
        }
        r = labels(js, only("this.|"))
        check("this. inside class", "bark" in r && "speak" in r && "name" in r && "legs" in r && "label" in r, r.toString())
        r = labels(js, only("d.|"))
        check("instance of Dog", "bark" in r && "speak" in r && "name" in r, r.toString())
        r = labels(js, only("Animal.|"))
        check("static members", r.contains("create") && !r.contains("speak"), r.toString())

        r = labels(js, "const cfg = { host: 'x', port: 80, start() {}, tls };\ncfg.|")
        check("object literal", r.containsAll(listOf("host", "port", "start", "tls")), r.toString())
        r = labels(js, "const cfg = { name: 'x', nested: { a: 1 } };\ncfg.name.|")
        check("object literal prop type", "toUpperCase" in r, r.take(4).toString())

        // globals
        r = labels(js, "con|")
        check("global con", "console" in r && "const" in r && "continue" in r, r.toString())
        check("no empty-prefix globals", labels(js, "|").isEmpty())
        check("manual empty-prefix", labels(js, "|", manual = true).size > 100)
        r = labels(js, "function helper(a, b) {}\nconst value = 1;\nhel|")
        check("doc function", "helper" in r, r.toString())
        r = labels(js, "function helper(alpha, beta) {\n  alp|\n}")
        check("param visible inside fn", "alpha" in r, r.toString())
        r = labels(js, "function helper(alpha, beta) {}\nalp|")
        check("param hidden outside fn", "alpha" !in r, r.toString())
        r = labels(js, "const { aa, bb: cc } = obj;\nc|")
        check("destructured", "cc" in r, r.toString())
        r = labels(js, "import fs, { readFile as rf } from 'fs';\nr|")
        check("import alias", "rf" in r, r.toString())
        r = labels(js, "class Foo {}\nnew |", manual = true)
        check("after new only classes", r.contains("Foo") && r.contains("Map") && !r.contains("function") && !r.contains("console"), r.take(8).toString())
        r = labels(js, "const fo|")
        check("declaration name: nothing", r.isEmpty(), r.toString())
        r = labels(js, "log|")
        check("snippet log", r.contains("log"), r.toString())
        val sn = js.suggest(ListDocView("log"), 0, 3, false, null).items.first { it.kind == SuggestKind.SNIPPET }
        check("snippet marked", sn.isSnippet && sn.insertText.contains("console.log"))

        // lexical context
        check("in line comment", labels(js, "// con|").isEmpty())
        check("in block comment", labels(js, "/* hello\n con| */").isEmpty())
        check("in string", labels(js, "const a = 'con|';").isEmpty())
        check("in template text", labels(js, "const a = `con| x`;").isEmpty())
        r = labels(js, "const a = `x \${con|}`;")
        check("in template expr", "console" in r, r.toString())
        check("in regex", labels(js, "const a = /con|/g;").isEmpty())
        check("after number", labels(js, "const a = 1.|").isEmpty())
        r = labels(js, "const s = 'a';\n// s.|\n")
        check("commented member", r.isEmpty())
        r = labels(js, "let x = 1; // old\nlet y = `a`;\nco|")
        check("code after comment/template", "console" in r, r.toString())
        r = labels(js, "arr?.|")
        check("optional chaining, unknown receiver => none", r.isEmpty())
        r = labels(js, "const s = 'a';\ns?.|")
        check("optional chaining", "trim" in r)
        r = labels(js, "...|")
        check("spread not member", r.isEmpty())

        assertNoFailures()
    }

    @Test
    fun `php suggestions`() {
        val pd = data("php")

        val php = PhpProvider(pd)
        var r = labels(php, "<?php\n\$foo = 1;\n\$fo|")
        check("php variable", r.contains("\$foo"), r.toString())
        r = labels(php, "<?php\nstr_re|")
        check("php function", r.contains("str_replace") && r.contains("str_repeat"), r.toString())
        r = labels(php, "<html>\n<p>str|</p>")
        check("php html suppressed", r.isEmpty(), r.toString())
        r = labels(php, "<?php // str|\n")
        check("php comment suppressed", r.isEmpty(), r.toString())
        r = labels(php, "<?php \$a = 'str|';")
        check("php string suppressed", r.isEmpty(), r.toString())
        r = labels(php, "<?php ?>\n<p>x</p>\n<?php str|")
        check("php reopened", r.contains("strlen"), r.toString())
        r = labels(php, "<?php\nclass A {\n  public \$name; private int \$age = 3;\n  public function hi(): string { return 'x'; }\n  public function t() { \$this->| }\n}")
        check("this-> members", r.containsAll(listOf("name", "age", "hi", "t")), r.toString())
        r = labels(php, "<?php\nclass A { public function hi(): string {} public static function make(): static {} const X = 1; }\nA::|")
        check("A:: static", r.contains("make") && r.contains("X") && r.contains("class") && !r.contains("hi"), r.toString())
        r = labels(php, "<?php\nclass P { public function __construct() {} }\nclass C extends P { function __construct() { parent::| } }")
        check("parent::__construct", r.contains("__construct"), r.toString())
        r = labels(php, "<?php\nclass A { public function go(): int {} }\n\$a = new A();\n\$a->|")
        check("new A -> members", r.contains("go"), r.toString())
        r = labels(php, "<?php\n\$d = new DateTime();\n\$d->for|")
        check("DateTime format", r == listOf("format"), r.toString())
        r = labels(php, "<?php\n\$d = new DateTime();\n\$d->|")
        check("DateTime inherits interface", r.containsAll(listOf("format", "modify", "getTimestamp")), r.toString())
        r = labels(php, "<?php\nfunction f(PDO \$db) { \$db->|")
        check("typed param", r.contains("prepare") && r.contains("query"), r.toString())
        r = labels(php, "<?php\n/** @var PDOStatement \$st */\n\$st->|")
        check("@var", r.contains("execute") && r.contains("fetch"), r.toString())
        r = labels(php, "<?php\n\$db = new PDO('x');\n\$st = \$db->prepare('q');\n\$st->|")
        check("method return type chain", r.contains("execute"), r.toString())
        r = labels(php, "<?php\nenum Suit { case Hearts; case Spades; }\nSuit::|")
        check("enum cases", r.contains("Hearts") && r.contains("Spades"), r.toString())
        r = labels(php, "<?php\nconst MAX_X = 1;\ndefine('MIN_Y', 2);\nMAX|")
        check("const", r.contains("MAX_X"), r.toString())
        r = labels(php, "<?php\ndefine('MIN_Y', 2);\nMIN|")
        check("define", r.contains("MIN_Y"), r.toString())
        r = labels(php, "<?php\nuse App\\Models\\User;\nnew Us|")
        check("import class", r.contains("User"), r.toString())
        r = labels(php, "<?php\n\\str|")
        check("leading backslash", r.contains("\\strlen"), r.toString())
        r = labels(php, "<?php\nthrow new |", true)
        check("new -> classes", r.contains("Exception") && !r.contains("strlen"), r.toString())
        r = labels(php, "<?php\ntry {} catch (Ex|")
        check("catch classes", r.contains("Exception"), r.toString())
        r = labels(php, "<?php\nclass A implements |", true)
        check("implements interfaces", r.contains("Countable") && !r.contains("Exception"), r.toString())
        r = labels(php, "<?php\nclass Fo|")
        check("declaration name none", r.isEmpty(), r.toString())
        r = labels(php, "<?php\n\$_PO|")
        check("superglobal", r.contains("\$_POST"), r.toString())
        r = labels(php, "<?php\nclass A { public function __construct(private string \$title) {} function t() { \$this->| } }")
        check("promoted ctor", r.contains("title"), r.toString())
        r = labels(php, "<?php\n\$e = new Exception('x');\n\$e->get|")
        check("exception inherited", r.contains("getMessage") && r.contains("getCode"), r.toString())
        r = labels(php, "<?php\n\$x = 1;\n\$x->|")
        check("scalar arrow none", r.isEmpty(), r.toString())
        r = labels(php, "<?php\nif|")
        check("if snippet+keyword", r.count { it == "if" } == 2, r.toString())
        r = labels(php, "<?php\nclass A { public ?A \$next; function f() { \$this->next?->| } }")
        check("nullsafe", r.contains("next"), r.toString())
        r = labels(php, "<?php\n#[Attr]\nfun|")
        check("attribute not comment", r.contains("function") || r.contains("fun"), r.toString())
        r = labels(php, "<?php\n\$s = <<<EOT\nhello str|\nEOT;\n")
        check("heredoc suppressed", r.isEmpty(), r.toString())

        assertNoFailures()
    }
}
