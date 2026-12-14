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

/**
 * Colour group of a completion icon. Mirrors the `symbolIcon.*Foreground` theme colours of VS Code.
 */
internal enum class IconTone { METHOD, VARIABLE, CLASS, DEFAULT }

/**
 * Completion item kinds (same set as `CompletionItemKind` in VS Code).
 *
 * [glyph] is the code point of the matching icon inside `codicon.ttf`.
 */
internal enum class SuggestKind(val glyph: Int, val tone: IconTone) {
    TEXT(0xeb8d, IconTone.DEFAULT),                 // symbol-string
    METHOD(0xea8c, IconTone.METHOD),                // symbol-method
    FUNCTION(0xea8c, IconTone.METHOD),              // symbol-method
    CONSTRUCTOR(0xea8c, IconTone.METHOD),           // symbol-method
    FIELD(0xeb5f, IconTone.VARIABLE),               // symbol-field
    VARIABLE(0xea88, IconTone.VARIABLE),            // symbol-variable
    CLASS(0xeb5b, IconTone.CLASS),                  // symbol-class
    STRUCT(0xea91, IconTone.DEFAULT),               // symbol-structure
    INTERFACE(0xeb61, IconTone.VARIABLE),           // symbol-interface
    MODULE(0xea8b, IconTone.DEFAULT),               // symbol-namespace
    PROPERTY(0xeb65, IconTone.DEFAULT),             // symbol-property
    EVENT(0xea86, IconTone.CLASS),                  // symbol-event
    OPERATOR(0xeb64, IconTone.DEFAULT),             // symbol-operator
    UNIT(0xea96, IconTone.DEFAULT),                 // symbol-ruler
    VALUE(0xea95, IconTone.DEFAULT),                // symbol-enum
    CONSTANT(0xeb5d, IconTone.DEFAULT),             // symbol-constant
    ENUM(0xea95, IconTone.CLASS),                   // symbol-enum
    ENUM_MEMBER(0xeb5e, IconTone.VARIABLE),         // symbol-enum-member
    KEYWORD(0xeb62, IconTone.DEFAULT),              // symbol-keyword
    SNIPPET(0xeb66, IconTone.DEFAULT),              // symbol-snippet
    COLOR(0xeb5c, IconTone.DEFAULT),                // symbol-color
    FILE(0xeb60, IconTone.DEFAULT),                 // symbol-file
    REFERENCE(0xeb63, IconTone.DEFAULT),            // symbol-misc
    FOLDER(0xea83, IconTone.DEFAULT),               // folder
    TYPE_PARAMETER(0xea92, IconTone.DEFAULT),       // symbol-parameter

    // File flavours used by path completion (same font, same colours as the kinds above).
    FILE_CODE(0xeae9, IconTone.DEFAULT),            // file-code
    FILE_MEDIA(0xeaea, IconTone.DEFAULT),           // file-media
    FILE_PDF(0xeaeb, IconTone.DEFAULT),             // file-pdf
    FILE_ZIP(0xeaef, IconTone.DEFAULT),             // file-zip
    FILE_BINARY(0xeae8, IconTone.DEFAULT);          // file-binary

    val glyphString: String get() = String(Character.toChars(glyph))
}

/**
 * A single completion proposal produced by a language provider.
 * Deliberately free of Android / Sora types so providers can be unit tested on the JVM.
 */
internal class Suggestion(
    val label: String,
    val kind: SuggestKind,
    val insertText: String = label,
    val isSnippet: Boolean = false,
    /** Dimmed text right after the label, e.g. `(a, b)` or ` from 'x'`. */
    val labelDetail: String? = null,
    /** Signature shown on the right of the focused row and on top of the docs pane. */
    val detail: String? = null,
    val documentation: String? = null,
    val sortText: String? = null,
    val filterText: String? = null,
    val deprecated: Boolean = false,
    /**
     * Set for path suggestions: the separator of the path that is being completed (`/` or `.`).
     * Accepting such an item also replaces the rest of the path segment after the cursor.
     */
    val pathSeparator: Char? = null,
    /** Reopen the suggest widget after the item was accepted (directories: keep navigating). */
    val retrigger: Boolean = false,
    /** Insert the label as it is, never as a call: names in an `import` line are not called. */
    val plainInsert: Boolean = false,
)

/** A raw entry of the bundled completion data (or a symbol found in the edited document). */
internal class Entry(
    val kind: SuggestKind,
    val name: String,
    /** Method/function: `(args): ret`. Property/variable: its type. Snippet: description. */
    val sig: String? = null,
    val doc: String? = null,
    /** Snippet body. */
    val body: String? = null,
    val deprecated: Boolean = false,
    /** Source expression to infer a type from (symbols found in the document only). */
    val typeExpr: String? = null,
    /** Visibility for PHP members: 0 = public, 1 = protected, 2 = private. */
    val visibility: Int = 0,
    val isStatic: Boolean = false,
    /** Declared (or documented) type of a document symbol: return type of a method, type of a property. */
    val ret: String? = null,
)

internal class TypeInfo(val name: String) {
    var parents: List<String> = emptyList()
    val members = LinkedHashMap<String, Entry>()
}

/**
 * Parsed form of `assets/completion/<language>.txt`.
 *
 * ```
 * [global]            unqualified names
 * [ns:Math]           members reachable as `Math.x` / `Foo::x`
 * [inst:String]       members reachable on an instance (`"".x` / `$foo->x`)
 * @extends Parent     inheritance for the current section
 * K|name              keyword            F|name|sig|doc   function
 * M|name|sig|doc      method             P|name|type|doc  property
 * C|name|sig|doc      class              I|name|sig|doc   interface
 * V|name|type|doc     variable           c|name|type|doc  constant
 * E|name|sig|doc      enum               e|name|type|doc  enum member
 * N|name|sig|doc      module/namespace   S|trigger|description|body   snippet
 * ```
 * A trailing `!` on the kind letter marks the entry as deprecated.
 */
internal class CompletionData(
    val globals: List<Entry>,
    val statics: Map<String, TypeInfo>,
    val instances: Map<String, TypeInfo>,
    val snippets: List<Entry>,
) {

    private val globalIndex: Map<String, Entry> = globals.associateBy { it.name }

    fun global(name: String): Entry? = globalIndex[name]

    fun hasType(name: String): Boolean = instances.containsKey(name)

    /** Members of [type] including inherited ones. */
    fun membersOf(type: String, static: Boolean): List<Entry> {
        val table = if (static) statics else instances
        val result = LinkedHashMap<String, Entry>()
        val visited = HashSet<String>()
        fun walk(name: String, depth: Int) {
            if (depth > 8 || !visited.add(name)) return
            val info = table[name] ?: return
            for ((k, v) in info.members) result.putIfAbsent(k, v)
            for (parent in info.parents) walk(parent, depth + 1)
        }
        walk(type, 0)
        return result.values.toList()
    }

    fun member(type: String, static: Boolean, name: String): Entry? {
        return membersOf(type, static).firstOrNull { it.name == name }
    }

    companion object {

        val EMPTY = CompletionData(emptyList(), emptyMap(), emptyMap(), emptyList())

        /** Combines several data files; the first file wins when two define the same member. */
        fun merge(vararg parts: CompletionData): CompletionData {
            val globals = ArrayList<Entry>()
            val snippets = ArrayList<Entry>()
            val statics = LinkedHashMap<String, TypeInfo>()
            val instances = LinkedHashMap<String, TypeInfo>()

            fun mergeTypes(target: MutableMap<String, TypeInfo>, source: Map<String, TypeInfo>) {
                for ((name, info) in source) {
                    val merged = target.getOrPut(name) { TypeInfo(name) }
                    merged.parents = (merged.parents + info.parents).distinct()
                    for ((key, entry) in info.members) merged.members.putIfAbsent(key, entry)
                }
            }

            for (part in parts) {
                globals.addAll(part.globals)
                snippets.addAll(part.snippets)
                mergeTypes(statics, part.statics)
                mergeTypes(instances, part.instances)
            }
            return CompletionData(globals, statics, instances, snippets)
        }

        private val COLUMN_SEPARATOR = safeRegex("""(?<! )\|(?! )""")

        fun parse(text: String): CompletionData {
            val globals = ArrayList<Entry>()
            val snippets = ArrayList<Entry>()
            val statics = LinkedHashMap<String, TypeInfo>()
            val instances = LinkedHashMap<String, TypeInfo>()
            var section: String? = "global"
            var current: TypeInfo? = null

            for (rawLine in text.lineSequence()) {
                val line = rawLine.trimEnd()
                if (line.isEmpty() || line.startsWith("#")) continue
                if (line.startsWith("[")) {
                    val header = line.removePrefix("[").removeSuffix("]")
                    when {
                        header == "global" -> {
                            section = "global"
                            current = null
                        }
                        header.startsWith("ns:") -> {
                            val name = header.substring(3)
                            current = statics.getOrPut(name) { TypeInfo(name) }
                            section = "type"
                        }
                        header.startsWith("inst:") -> {
                            val name = header.substring(5)
                            current = instances.getOrPut(name) { TypeInfo(name) }
                            section = "type"
                        }
                    }
                    continue
                }
                if (line.startsWith("@extends")) {
                    current?.parents = line.removePrefix("@extends").split(',')
                        .map { it.trim() }.filter { it.isNotEmpty() }
                    continue
                }
                val entry = parseEntry(line) ?: continue
                when {
                    entry.kind == SuggestKind.SNIPPET -> snippets.add(entry)
                    section == "global" -> globals.add(entry)
                    else -> current?.members?.put(entry.name, entry)
                }
            }
            return CompletionData(globals, statics, instances, snippets)
        }

        private fun parseEntry(line: String): Entry? {
            // Columns are separated by a bare `|`; union types such as `string | number` contain
            // spaces around the bar and therefore stay inside their column.
            val parts = COLUMN_SEPARATOR.split(line, 4)
            if (parts.size < 2) return null
            var letter = parts[0].trim()
            val deprecated = letter.endsWith("!")
            if (deprecated) letter = letter.dropLast(1)
            val kind = when (letter) {
                "K" -> SuggestKind.KEYWORD
                "F" -> SuggestKind.FUNCTION
                "M" -> SuggestKind.METHOD
                "P" -> SuggestKind.PROPERTY
                "C" -> SuggestKind.CLASS
                "I" -> SuggestKind.INTERFACE
                "V" -> SuggestKind.VARIABLE
                "c" -> SuggestKind.CONSTANT
                "E" -> SuggestKind.ENUM
                "e" -> SuggestKind.ENUM_MEMBER
                "N" -> SuggestKind.MODULE
                "S" -> SuggestKind.SNIPPET
                else -> return null
            }
            val name = parts[1].trim()
            if (name.isEmpty()) return null
            val a = parts.getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() }
            val b = parts.getOrNull(3)?.trim()?.takeIf { it.isNotEmpty() }
            return if (kind == SuggestKind.SNIPPET) {
                Entry(
                    kind = kind,
                    name = name,
                    sig = a,
                    body = b?.replace("\\n", "\n")?.replace("\\t", "\t"),
                )
            } else {
                Entry(kind = kind, name = name, sig = a, doc = b, deprecated = deprecated)
            }
        }
    }
}
