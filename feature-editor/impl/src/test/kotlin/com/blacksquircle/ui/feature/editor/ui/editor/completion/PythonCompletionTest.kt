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

/** Behaviour checks of [PythonProvider]. The cursor is written as `|` in the sample sources. */
class PythonCompletionTest {

    private val failures = ArrayList<String>()

    private fun check(name: String, condition: Boolean, extra: String = "") {
        if (!condition) failures += "$name $extra"
    }

    private val provider: PythonProvider by lazy {
        val file = listOf(
            "src/main/assets/completion/python.txt",
            "feature-editor/impl/src/main/assets/completion/python.txt",
        ).map(::File).first { it.exists() }
        PythonProvider(CompletionData.parse(file.readText()))
    }

    private fun result(src: String, manual: Boolean = false, words: WordSource? = null): SuggestResult {
        val marker = src.indexOf('|')
        val i = if (marker < 0) src.length else marker
        val text = if (marker < 0) src else src.removeRange(i, i + 1)
        val before = text.substring(0, i)
        val line = before.count { it == '\n' }
        val col = i - (before.lastIndexOf('\n') + 1)
        return provider.suggest(ListDocView(text), line, col, manual, words)
    }

    private fun labels(src: String, manual: Boolean = false): List<String> = result(src, manual).items.map { it.label }

    @Test
    fun `keywords, built-ins and snippets`() {
        var r = labels("pri|")
        check("print", "print" in r, r.toString())
        r = labels("ret|")
        check("keyword", "return" in r, r.toString())
        r = labels("Val|")
        check("exception class", "ValueError" in r, r.toString())
        r = labels("mai|")
        check("snippet", "main" in r, r.toString())
        r = labels("")
        check("nothing without prefix", r.isEmpty())
        r = labels("|", manual = true)
        check("manual trigger offers everything", "print" in r && "def" in r)
        check("prefix length", result("pri|").prefixLength == 3)
        val print = result("pri|").items.first { it.label == "print" }
        check("function detail is a signature", print.detail?.startsWith("def print(") == true, print.detail.orEmpty())
        assertNoFailures()
    }

    @Test
    fun `comments and strings are ignored`() {
        check("comment", labels("# pri|").isEmpty())
        check("string", labels("x = 'pri|'").isEmpty())
        check("double quoted", labels("x = \"pri|\"").isEmpty())
        check("f-string", labels("x = f'pri|'").isEmpty())
        check("triple quoted", labels("x = '''\nfirst\npri|\n'''").isEmpty())
        check("docstring", labels("def f():\n    \"\"\"pri|\"\"\"").isEmpty())
        check("after a closed string", "print" in labels("x = 'abc'\npri|"))
        check("after a closed triple string", "print" in labels("x = '''a\nb'''\npri|"))
        check("hash inside a string is not a comment", "print" in labels("x = '#'; pri|"))
        check("escaped quote", labels("x = 'it\\'s pri|'").isEmpty())
        assertNoFailures()
    }

    @Test
    fun `names in scope`() {
        var r = labels("counter = 1\ncou|")
        check("module variable", "counter" in r, r.toString())
        r = labels("def f(alpha, beta=2):\n    al|")
        check("parameter", "alpha" in r, r.toString())
        r = labels("def f(alpha):\n    total = 0\n    for item in alpha:\n        to|")
        check("local variable", "total" in r, r.toString())
        r = labels("def f(alpha):\n    for item in alpha:\n        it|")
        check("loop variable", "item" in r, r.toString())
        r = labels("def f():\n    secret = 1\n\ndef g():\n    sec|")
        check("variable of another function is hidden", "secret" !in r, r.toString())
        r = labels("def helper(a):\n    return a\n\nhel|")
        check("function", "helper" in r, r.toString())
        r = labels("class Widget:\n    pass\n\nWid|")
        check("class", "Widget" in r, r.toString())
        r = labels("import numpy as np\nn|")
        check("import alias", "np" in r, r.toString())
        r = labels("from os import path as p\n\np|")
        check("from import alias", "p" in r && "print" in r, r.toString())
        r = labels("with open('a') as handle:\n    han|")
        check("with ... as", "handle" in r, r.toString())
        r = labels("try:\n    pass\nexcept ValueError as err:\n    er|")
        check("except ... as", "err" in r, r.toString())
        r = labels("xyz|")
        check("the word being typed alone is not offered", "xyz" !in r, r.toString())
        r = labels("class A:\n    attr = 1\n    def m(self):\n        att|")
        check("class attribute is not a bare name inside a method", "attr" !in r, r.toString())
        assertNoFailures()
    }

    @Test
    fun `members of built-in types`() {
        var r = labels("name = 'abc'\nname.|")
        check("str", "upper" in r && "split" in r, r.toString())
        r = labels("name = 'abc'\nname.sp|")
        check("str filtered", "split" in r && "upper" !in r, r.toString())
        r = labels("items = []\nitems.|")
        check("list", "append" in r && "sort" in r, r.toString())
        r = labels("d = {}\nd.|")
        check("dict", "items" in r && "get" in r, r.toString())
        r = labels("s = {1, 2}\ns.|")
        check("set", "union" in r, r.toString())
        r = labels("'abc'.|")
        check("str literal", "upper" in r, r.toString())
        r = labels("\"a,b\".split(',').|")
        check("result of a call", "append" in r, r.toString())
        r = labels("[1, 2].|")
        check("list literal", "append" in r, r.toString())
        r = labels("f = open('a.txt')\nf.|")
        check("open()", "read" in r && "write" in r, r.toString())
        r = labels("with open(path) as f:\n    f.|")
        check("with open", "readlines" in r, r.toString())
        r = labels("n = 5\nn.|")
        check("int", "bit_length" in r, r.toString())
        r = labels("x = float(a)\nx.|")
        check("float()", "is_integer" in r, r.toString())
        r = labels("x = str(a)\nx.|")
        check("str()", "strip" in r, r.toString())
        r = labels("def f(x: str):\n    x.|")
        check("annotated parameter", "upper" in r, r.toString())
        r = labels("def f(x: list[int]):\n    x.|")
        check("generic annotation", "append" in r, r.toString())
        r = labels("def f(x: Optional[str] = None):\n    x.|")
        check("optional annotation", "upper" in r, r.toString())
        r = labels("def f(x=''):\n    x.|")
        check("default value", "upper" in r, r.toString())
        r = labels("x: dict = load()\nx.|")
        check("annotated variable", "items" in r, r.toString())
        r = labels("try:\n    pass\nexcept ValueError as e:\n    e.|")
        check("exception", "args" in r && "with_traceback" in r, r.toString())
        r = labels("try:\n    pass\nexcept FileNotFoundError as e:\n    e.|")
        check("inherited exception members", "filename" in r && "args" in r, r.toString())
        r = labels("unknown.|")
        check("unknown receiver", r.isEmpty(), r.toString())
        r = labels("1.|")
        check("number literal", r.isEmpty(), r.toString())
        r = labels("x = ...\n...|")
        check("ellipsis", r.isEmpty(), r.toString())
        assertNoFailures()
    }

    @Test
    fun `classes of the document`() {
        var r = labels("class A:\n    def __init__(self):\n        self.name = 'x'\n        self.items = []\n    def go(self):\n        self.|")
        check("self members", r.containsAll(listOf("name", "items", "go")), r.toString())
        r = labels("class A:\n    def __init__(self):\n        self.name = 'x'\n        self.items = []\n    def go(self):\n        self.items.|")
        check("self.attr type", "append" in r, r.toString())
        r = labels("class A:\n    def __init__(self):\n        self.name = 'x'\n    def go(self):\n        self.name.|")
        check("self.attr str", "upper" in r, r.toString())
        r = labels("class A:\n    def __init__(self, n: int):\n        self.n: int = n\n    def go(self):\n        self.n.|")
        check("self.attr annotation", "bit_length" in r, r.toString())
        r = labels("class A:\n    def hi(self) -> str:\n        return 'x'\n\nA().|")
        check("instance", "hi" in r, r.toString())
        r = labels("class A:\n    def hi(self) -> str:\n        return 'x'\n\na = A()\na.|")
        check("variable holding an instance", "hi" in r, r.toString())
        r = labels("class A:\n    def hi(self) -> str:\n        return 'x'\n\nA().hi().|")
        check("method return annotation", "upper" in r, r.toString())
        r = labels("class A:\n    LIMIT = 3\n    def hi(self):\n        pass\n\nA.|")
        check("class object", "LIMIT" in r && "hi" in r, r.toString())
        r = labels("class A:\n    def a1(self): pass\n\nclass B(A):\n    def b1(self): pass\n\nB().|")
        check("inherited", "a1" in r && "b1" in r, r.toString())
        r = labels("class A:\n    def a1(self): pass\n\nclass B(A):\n    def b1(self):\n        super().|")
        check("super()", "a1" in r, r.toString())
        r = labels("class MyErr(ValueError):\n    pass\n\ntry:\n    pass\nexcept MyErr as e:\n    e.|")
        check("subclass of a built-in", "args" in r, r.toString())
        r = labels("class A:\n    @property\n    def size(self) -> int:\n        return 1\n\nA().|")
        check("property", "size" in r, r.toString())
        val size = result("class A:\n    @property\n    def size(self) -> int:\n        return 1\n\nA().|").items.first { it.label == "size" }
        check("property kind", size.kind == SuggestKind.PROPERTY)
        r = labels("class A:\n    def __init__(self):\n        self._x = 1\n        self.y = 2\n\nA().|")
        check("private names are hidden", "y" in r && "_x" !in r, r.toString())
        r = labels("class A:\n    def __init__(self):\n        self._x = 1\n\nA()._|")
        check("private names on request", "_x" in r, r.toString())
        val method = result("class A:\n    def go(self, a, b=1):\n        pass\n\nA().go|").items.first { it.label == "go" }
        check("method detail drops self", method.detail == "def go(a, b=1)", method.detail.orEmpty())
        r = labels("class A:\n    def m(self):\n        pass\n    def n(self):\n        self.m().|")
        check("unknown return type", r.isEmpty(), r.toString())
        assertNoFailures()
    }

    @Test
    fun `standard library modules`() {
        var r = labels("import os\nos.|")
        check("os", "getcwd" in r && "path" in r && "environ" in r, r.toString())
        r = labels("import os\nos.path.|")
        check("os.path", "join" in r && "exists" in r, r.toString())
        r = labels("import os.path\nos.path.ex|")
        check("import os.path", "exists" in r, r.toString())
        r = labels("import json as j\nj.|")
        check("alias", "loads" in r && "dumps" in r, r.toString())
        r = labels("from os import path\npath.|")
        check("from os import path", "join" in r, r.toString())
        r = labels("from os import getcwd\ngetcwd().|")
        check("function result", "upper" in r, r.toString())
        r = labels("import os\nos.getcwd().|")
        check("os.getcwd() -> str", "upper" in r, r.toString())
        r = labels("import os\nos.environ.|")
        check("os.environ is a dict", "get" in r, r.toString())
        r = labels("import math\nmath.sq|")
        check("math", "sqrt" in r, r.toString())
        r = labels("import somethingunknown as np\nnp.|")
        check("unknown module", r.isEmpty(), r.toString())
        r = labels("import sys\nimport time\nsys.|")
        check("sys members", "argv" in r && "exit" in r, r.toString())
        r = labels("import time\ntime.|")
        check("time members", "sleep" in r, r.toString())
        r = labels("import requests\nres = requests.get('x')\nres.|")
        check("requests response", "status_code" in r && "json" in r, r.toString())
        r = labels("import requests\nrequests.|")
        check("requests module", "get" in r && "post" in r && "Session" in r, r.toString())
        r = labels("import numpy as np\nnp.|")
        check("numpy", "array" in r && "zeros" in r && "random" in r, r.toString())
        r = labels("import numpy as np\nnp.random.|")
        check("numpy.random", "randint" in r, r.toString())
        r = labels("import numpy as np\na = np.zeros(3)\na.|")
        check("ndarray", "shape" in r && "reshape" in r, r.toString())
        r = labels("import pandas as pd\ndf = pd.read_csv('a.csv')\ndf.|")
        check("DataFrame", "head" in r && "groupby" in r, r.toString())
        r = labels("import sys.|")
        check("no submodules of sys", r.isEmpty(), r.toString())
        r = labels("import datetime\ndatetime.datetime.now().|")
        check("datetime.datetime.now()", "strftime" in r && "year" in r, r.toString())
        r = labels("from datetime import datetime\nd = datetime.now()\nd.|")
        check("datetime", "isoformat" in r, r.toString())
        r = labels("from datetime import datetime, timedelta\nd = datetime.now() - timedelta(days=1)\nd.|")
        check("expression with an operator is unknown", r.isEmpty(), r.toString())
        r = labels("from datetime import timedelta\nt = timedelta(days=1)\nt.|")
        check("timedelta", "total_seconds" in r, r.toString())
        r = labels("from pathlib import Path\np = Path('.')\np.|")
        check("Path", "exists" in r && "read_text" in r, r.toString())
        r = labels("from pathlib import Path\nPath('.').parent.|")
        check("Path.parent", "name" in r, r.toString())
        r = labels("from pathlib import Path\nPath.|")
        check("Path class", "cwd" in r, r.toString())
        r = labels("import re\nm = re.match('a', 'b')\nm.|")
        check("re.Match", "group" in r, r.toString())
        r = labels("import re\nrx = re.compile('a')\nrx.|")
        check("re.Pattern", "findall" in r, r.toString())
        r = labels("import subprocess\nr = subprocess.run(['ls'])\nr.|")
        check("subprocess.run", "returncode" in r, r.toString())
        r = labels("import argparse\nap = argparse.ArgumentParser()\nap.|")
        check("argparse", "add_argument" in r, r.toString())
        r = labels("import collections\nc = collections.Counter()\nc.|")
        check("Counter", "most_common" in r && "items" in r, r.toString())
        r = labels("import logging\nlog = logging.getLogger(__name__)\nlog.|")
        check("logging", "info" in r, r.toString())
        assertNoFailures()
    }

    @Test
    fun `import statements`() {
        var r = labels("import o|")
        check("module names", "os" in r, r.toString())
        r = labels("import os, sy|")
        check("second module", "sys" in r, r.toString())
        r = labels("import os.pa|")
        check("dotted module", "os.path" in r, r.toString())
        check("dotted prefix length", result("import os.pa|").prefixLength == 5)
        r = labels("from coll|")
        check("from module", "collections" in r, r.toString())
        r = labels("from os import |")
        check("from os import", "getcwd" in r && "path" in r, r.toString())
        r = labels("from os.path import j|")
        check("from os.path import", "join" in r && "getcwd" !in r, r.toString())
        r = labels("from os import path, ge|")
        check("after a comma", "getcwd" in r, r.toString())
        r = labels("from unknown_pkg import |")
        check("unknown module", r.isEmpty(), r.toString())
        r = labels("import os as |")
        check("alias name", r.isEmpty(), r.toString())
        assertNoFailures()
    }

    @Test
    fun `import line detection`() {
        check("import", isPythonImportLine("import sy"))
        check("indented import", isPythonImportLine("    import "))
        check("from", isPythonImportLine("from os import "))
        check("assignment", !isPythonImportLine("imported = 1"))
        check("call", !isPythonImportLine("print('import ')"))
        check("variable named from_x", !isPythonImportLine("from_x = 1"))
        check("sys is offered for 'import sy'", "sys" in labels("import sy|"))
        check("sys is offered for 'import sys'", "sys" in labels("import sys|"))
        check("nothing named system", "sys" !in labels("import system|"))
        assertNoFailures()
    }

    @Test
    fun `contexts`() {
        check("def name", labels("def pri|").isEmpty())
        check("class name", labels("class Fo|").isEmpty())
        var r = labels("try:\n    pass\nexcept Va|")
        check("except offers classes only", "ValueError" in r && "print" !in r, r.toString())
        r = labels("raise Va|")
        check("raise offers classes only", "ValueError" in r && "print" !in r, r.toString())
        r = labels("class A(Excep|")
        check("base classes", "Exception" in r && "print" !in r, r.toString())
        r = labels("class Base:\n    pass\n\nclass A(Ba|")
        check("document class as base", "Base" in r, r.toString())
        r = labels("@pro|")
        check("decorator", "property" in r, r.toString())
        r = labels("def deco(f):\n    return f\n\n@de|")
        check("document decorator", "deco" in r, r.toString())
        r = labels("print(le|")
        check("inside a call", "len" in r, r.toString())
        val words = WordSource { listOf("alphabet", "alpine") }
        val withWords = result("thing.alp|", words = words).items.map { it.label }
        check("unknown receiver falls back to words", withWords == listOf("alphabet", "alpine"), withWords.toString())
        assertNoFailures()
    }

    @Test
    fun `robustness`() {
        val broken = listOf(
            "def (", "class", "x = (", "x = [", "x = {", "def f(a,\n", "from import |", "import |",
            "x = 'unterminated\npri|", "\"\"\"never closed\npri|", "@|", "a.b.c.d.e.|", "f()()().|", "x[0].|",
            "def f(:\n    x.|", "class A(:\n    self.|", "x = y = z = 1\nz.|", "a = a\na.|",
        )
        for (src in broken) {
            try {
                result(src, manual = true)
            } catch (e: Throwable) {
                failures += "crash on <$src>: $e"
            }
        }
        // self-referential assignments must not loop forever
        var r = labels("a = b\nb = a\na.|")
        check("cycle", r.isEmpty(), r.toString())
        r = labels("class A:\n    def __init__(self):\n        self.a = self.b\n        self.b = self.a\n    def go(self):\n        self.a.|")
        check("attribute cycle", r.isEmpty(), r.toString())
        r = labels("class A:\n    def __init__(self):\n        self.a = A()\n    def go(self):\n        self.a.a.a.a.a.|")
        check("deep attribute chain", "go" in r, r.toString())

        val big = buildString {
            for (i in 0 until 20_000) append("value_$i = $i\n")
            append("val|")
        }
        val started = System.nanoTime()
        val labels = labels(big)
        val ms = (System.nanoTime() - started) / 1_000_000
        check("large file", labels.isNotEmpty())
        check("large file is fast enough", ms < 3_000, "took $ms ms")
        assertNoFailures()
    }

    private fun assertNoFailures() {
        assertTrue(failures.joinToString("\n"), failures.isEmpty())
    }
}
