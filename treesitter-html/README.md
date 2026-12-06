# treesitter-html

Tree-sitter HTML highlighting, code folding and bracket matching for the editor.

- Grammar: tree-sitter-html **v0.23.2** (ABI 14), vendored in `src/main/cpp`. android-tree-sitter 4.3.2
  only accepts grammar ABI 13-14, so do not bump it blindly.
- Queries: `src/main/assets/tree-sitter-queries/html/`. sora-editor only evaluates `#match?`.
- `TsHtmlLanguage` delegates completion, auto-indent and auto-close pairs to the TextMate language.
  If the native library or a query fails to load, `HtmlLanguageSpec.create()` returns `null` and
  the editor stays on TextMate.
- Colors come from the active TextMate theme (see `HtmlTheme.kt`).
- Content of `<script>` / `<style>` is a single `raw_text` node (no injection), so it is not colored.
