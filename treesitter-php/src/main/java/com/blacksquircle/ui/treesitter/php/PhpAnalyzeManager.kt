package com.blacksquircle.ui.treesitter.php

import com.itsaky.androidide.treesitter.TSNode
import io.github.rosemoe.sora.editor.ts.TsAnalyzeManager
import io.github.rosemoe.sora.editor.ts.TsLanguageSpec
import io.github.rosemoe.sora.editor.ts.TsTheme
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticDetail
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticRegion
import io.github.rosemoe.sora.lang.diagnostic.DiagnosticsContainer

/**
 * Reports syntax errors found by tree-sitter as a wavy underline under the broken code only
 * (no gutter icon, no background), so the syntax colors of the code stay untouched.
 */
internal class PhpAnalyzeManager(
    spec: TsLanguageSpec,
    theme: TsTheme,
) : TsAnalyzeManager(spec, theme) {

    private class Spot(val node: TSNode, val missing: Boolean)

    override fun onTreeParsed(root: TSNode): (() -> Unit)? {
        val spots = ArrayList<Spot>()
        collect(root, spots)

        val content = reference
        val regions = ArrayList<DiagnosticRegion>()
        for ((i, spot) in spots.withIndex()) {
            val node = spot.node
            val row = node.startPoint.row
            if (content == null) continue
            runCatching {
                val lineStart = content.getCharIndex(row, 0)
                val lineEnd = lineStart + content.getColumnCount(row)
                if (lineEnd <= lineStart) return@runCatching
                var start = (node.startByte / 2).coerceIn(lineStart, lineEnd)
                var end = if (node.endPoint.row == row) node.endByte / 2 else lineEnd
                end = end.coerceIn(start, lineEnd)
                if (end == start) {
                    // zero-width (missing token): underline the character before it
                    if (start > lineStart) start-- else end++
                }
                val message = if (spot.missing) "Missing \"${node.type}\"" else "Syntax error"
                regions += DiagnosticRegion(
                    start, end, DiagnosticRegion.SEVERITY_WARNING, i.toLong(),
                    DiagnosticDetail(message),
                )
            }
        }

        val container = DiagnosticsContainer().apply { addDiagnostics(regions) }
        currentReceiver?.setDiagnostics(this, container)

        return null
    }

    private fun collect(node: TSNode, out: MutableList<Spot>) {
        if (out.size >= MAX_SPOTS) return
        when {
            node.isMissing -> out += Spot(node, true)
            node.isError -> out += Spot(node, false)
            node.hasErrors() -> for (i in 0 until node.childCount) collect(node.getChild(i), out)
        }
    }

    private companion object {
        const val MAX_SPOTS = 50
    }
}
