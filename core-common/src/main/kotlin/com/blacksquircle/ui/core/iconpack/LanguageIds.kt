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

package com.blacksquircle.ui.core.iconpack

/**
 * Maps file names to VS Code language ids, so the `languageIds` section of VS Code icon themes
 * (Material Icon Theme relies on it for Markdown, shell scripts, .env and many others) can be used.
 * Only the most common languages are listed; all names must be lower-cased.
 */
internal object LanguageIds {

    private val fileNames = mapOf(
        ".env" to "dotenv",
        ".htaccess" to "apacheconf",
        "httpd.conf" to "apacheconf",
        ".gitignore" to "ignore",
        ".dockerignore" to "ignore",
        ".npmignore" to "ignore",
        "dockerfile" to "dockerfile",
        "makefile" to "makefile",
        "cmakelists.txt" to "cmake",
        ".bashrc" to "shellscript",
        ".bash_profile" to "shellscript",
        ".zshrc" to "shellscript",
        ".profile" to "shellscript",
        ".editorconfig" to "properties",
        ".gitconfig" to "properties",
        ".gitattributes" to "properties",
    )

    private val extensions = mapOf(
        "md" to "markdown", "markdown" to "markdown", "mdown" to "markdown", "mkd" to "markdown",
        "sh" to "shellscript", "bash" to "shellscript", "zsh" to "shellscript", "ksh" to "shellscript",
        "bat" to "bat", "cmd" to "bat",
        "ps1" to "powershell", "psm1" to "powershell",
        "json" to "json", "jsonc" to "jsonc", "json5" to "json5",
        "js" to "javascript", "mjs" to "javascript", "cjs" to "javascript",
        "jsx" to "javascriptreact",
        "ts" to "typescript", "mts" to "typescript", "cts" to "typescript",
        "tsx" to "typescriptreact",
        "html" to "html", "htm" to "html", "xhtml" to "html",
        "css" to "css", "scss" to "scss", "sass" to "sass", "less" to "less",
        "xml" to "xml", "xsd" to "xml", "xsl" to "xml", "svg" to "xml", "plist" to "xml",
        "yaml" to "yaml", "yml" to "yaml",
        "toml" to "toml", "ini" to "ini", "properties" to "properties", "conf" to "properties",
        "env" to "dotenv",
        "py" to "python", "pyw" to "python",
        "rb" to "ruby", "php" to "php", "java" to "java",
        "kt" to "kotlin", "kts" to "kotlin",
        "c" to "c", "h" to "c",
        "cpp" to "cpp", "cc" to "cpp", "cxx" to "cpp", "hpp" to "cpp", "hh" to "cpp", "hxx" to "cpp",
        "cs" to "csharp", "go" to "go", "rs" to "rust", "swift" to "swift", "lua" to "lua",
        "pl" to "perl", "pm" to "perl", "r" to "r", "sql" to "sql", "dart" to "dart",
        "groovy" to "groovy", "gradle" to "groovy", "scala" to "scala", "clj" to "clojure",
        "ex" to "elixir", "exs" to "elixir", "hs" to "haskell", "fs" to "fsharp", "vb" to "vb",
        "tex" to "latex", "zig" to "zig", "tf" to "terraform",
        "vue" to "vue", "svelte" to "svelte",
        "graphql" to "graphql", "gql" to "graphql",
        "txt" to "plaintext", "log" to "log", "csv" to "csv",
        "diff" to "diff", "patch" to "diff",
        "dockerfile" to "dockerfile", "mk" to "makefile",
    )

    /** @return the language id for [lowerName] (a lower-cased file name) or `null` if unknown. */
    fun guess(lowerName: String): String? {
        fileNames[lowerName]?.let { return it }
        // .env.example, .env.local, ...
        if (lowerName.startsWith(".env.")) return "dotenv"
        if (lowerName.startsWith("dockerfile.")) return "dockerfile"

        val dot = lowerName.lastIndexOf('.')
        if (dot == -1 || dot == lowerName.length - 1) return null
        return extensions[lowerName.substring(dot + 1)]
    }
}
