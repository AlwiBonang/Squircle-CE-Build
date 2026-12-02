package com.blacksquircle.ui.feature.themes.api.model

data class ImportedTheme(
    val id: String,
    val name: String,
    val author: String,
    val textColor: Int,
    val backgroundColor: Int,
    val numberColor: Int,
    val operatorColor: Int,
    val keywordColor: Int,
    val variableColor: Int,
    val functionColor: Int,
    val stringColor: Int,
    val commentColor: Int,
)
