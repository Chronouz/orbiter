package com.skripsi.orbiter.model

data class ActionCommand(
    val action: String,
    val elementId: String? = null,
    val coordinates: List<Int>? = null,
    val box2d: List<Int>? = null,
    val text: String? = null,
    val targetPackage: String? = null,
    val thought: String? = null,
    val direction: String? = null // for scroll: "down", "up", "left", "right"
)

data class PrunedNode(
    val id: String,
    val act: List<String>,
    val txt: String? = null,
    val desc: String? = null,
    val bounds: List<Int>? = null,
    val className: String? = null,
    val isScrollable: Boolean = false,
    val isEditable: Boolean = false,
    val ch: List<PrunedNode>? = null
)
