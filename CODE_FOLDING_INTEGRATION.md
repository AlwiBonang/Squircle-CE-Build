# Code Folding integration

- Restores the bundled `sora-editor` composite build containing the Nullij folding engine.
- Enables native folding on the Squircle CE editor view via `setCodeFoldingEnabled(true)`.
- Keeps the current optimized Compose `CodeEditor` implementation and the rest of the latest project source unchanged.

The folding engine exposes `FoldingManager`, `FoldingProvider`, fold-region mapping, and gutter indicators.
Foldable regions are supplied by language analyzer code blocks and/or registered providers.

Build verification was not run in this environment. Run:
`./gradlew :feature-editor:impl:compileReleaseKotlin`
then test folding interactions in the app.

- Adds a persistent Code Folding switch under Settings > Editor, backed by SettingsManager and applied to the native editor.
