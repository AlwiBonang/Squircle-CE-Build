package com.blacksquircle.ui.feature.editor.api.model

/** A navigable symbol extracted from the currently active editor document. */
data class EditorOutlineItem(
    val name: String,
    val kind: String,
    val line: Int,
)
