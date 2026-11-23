package com.skripsi.orbiter.ui

data class ChatMessage(
    val isUser: Boolean,
    val text: String,
    val telemetry: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)

