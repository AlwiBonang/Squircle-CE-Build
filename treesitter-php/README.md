# treesitter-php

Tree-sitter PHP highlighting, code folding and bracket matching for the editor.

- Grammar: tree-sitter-php **v0.23.11** (`php` variant, mixed HTML + PHP), vendored in `src/main/cpp`.
  Do not bump it blindly: android-tree-sitter 4.3.2 only accepts grammar ABI 13-14, and newer
  tree-sitter-php releases are ABI 15.
- Queries: `src/main/assets/tree-sitter-queries/php/`. sora-editor only evaluates `#match?`
  (other predicates are silently ignored), and there is intentionally no `(ERROR)` capture.
- `TsPhpLanguage` delegates completion, auto-indent and auto-close pairs to the TextMate language.
  If the native library or a query fails to load, `PhpLanguageSpec.create()` returns `null` and
  the editor stays on TextMate.
- Colors come from the active TextMate theme (see `PhpTheme.kt`).
- Inline HTML is a single `text` node, so it is not colored (no HTML grammar is bundled).
- Syntax errors are reported by `PhpAnalyzeManager`: a warning icon in the gutter and a wavy
  underline (diagnostic), not a colored background. It relies on the `onTreeParsed` hook added to
  `sora-editor/language-treesitter/.../TsAnalyzeManager.kt`. To show errors as red instead of
  amber, change `SEVERITY_WARNING` to `SEVERITY_ERROR` and the color in
  `res/drawable/ic_syntax_warning.xml`.
