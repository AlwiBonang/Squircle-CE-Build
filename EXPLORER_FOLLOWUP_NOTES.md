# Explorer follow-up changes

- The Create and Refresh actions retain their selection-gated behavior. They are intended to be available only when the appropriate file or folder selection exists; no change was made to that interaction rule.
- The Outline section now observes the active editor document and extracts navigable symbol metadata (symbol name, kind, and source line) from its current text. It refreshes after document loads and edits. Current extraction is lightweight and language-pattern based rather than a full language-server/AST symbol provider.
- Recent Files now observes files successfully loaded by the editor, de-duplicates by URI, keeps the latest 20 in the current app process, and allows tapping an entry to reopen it. Rename and delete events update the in-memory list.
- Recent Files currently uses in-memory history; it is not persisted across process restarts.
