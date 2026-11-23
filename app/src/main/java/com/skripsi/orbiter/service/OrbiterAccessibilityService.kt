package com.skripsi.orbiter.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.res.Resources
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

class OrbiterAccessibilityService : AccessibilityService() {

    companion object {
        var instance: OrbiterAccessibilityService? = null
            private set

        fun isRunning(): Boolean = instance != null
    }

    private val tag = "OrbiterA11yService"

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        Log.i(tag, "OrbiterAccessibilityService Connected and Ready.")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Track window changes or events if needed
    }

    override fun onInterrupt() {
        Log.w(tag, "OrbiterAccessibilityService Interrupted.")
    }

    override fun onDestroy() {
        super.onDestroy()
        if (instance == this) {
            instance = null
        }
        Log.i(tag, "OrbiterAccessibilityService Destroyed.")
    }

    fun getCurrentRootNode(): AccessibilityNodeInfo? {
        return rootInActiveWindow
    }

    fun executeClickAt(x: Float, y: Float, onComplete: ((Boolean) -> Unit)? = null) {
        val clickPath = Path().apply {
            moveTo(x, y)
        }
        val stroke = GestureDescription.StrokeDescription(clickPath, 0, 50)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()

        dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                Log.d(tag, "Click completed at ($x, $y)")
                onComplete?.invoke(true)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                Log.w(tag, "Click cancelled at ($x, $y)")
                onComplete?.invoke(false)
            }
        }, null)
    }

    fun executeScroll(direction: String = "down", onComplete: ((Boolean) -> Unit)? = null) {
        val displayMetrics = Resources.getSystem().displayMetrics
        val screenWidth = displayMetrics.widthPixels.toFloat()
        val screenHeight = displayMetrics.heightPixels.toFloat()

        val startX: Float
        val startY: Float
        val endX: Float
        val endY: Float

        when (direction.lowercase()) {
            "up" -> {
                startX = screenWidth / 2f
                endX = screenWidth / 2f
                startY = screenHeight * 0.30f
                endY = screenHeight * 0.75f
            }
            "left" -> {
                startX = screenWidth * 0.80f
                endX = screenWidth * 0.20f
                startY = screenHeight / 2f
                endY = screenHeight / 2f
            }
            "right" -> {
                startX = screenWidth * 0.20f
                endX = screenWidth * 0.80f
                startY = screenHeight / 2f
                endY = screenHeight / 2f
            }
            else -> { // "down"
                startX = screenWidth / 2f
                endX = screenWidth / 2f
                startY = screenHeight * 0.70f
                endY = screenHeight * 0.25f
            }
        }

        val scrollPath = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(scrollPath, 0, 350)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()

        dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(gestureDescription: GestureDescription?) {
                Log.d(tag, "Scroll $direction completed ($startX,$startY -> $endX,$endY)")
                onComplete?.invoke(true)
            }

            override fun onCancelled(gestureDescription: GestureDescription?) {
                Log.w(tag, "Scroll $direction cancelled")
                onComplete?.invoke(false)
            }
        }, null)
    }

    fun executeInputText(targetIdOrText: String, textToInput: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val node = searchNode(root, targetIdOrText)
        if (node != null) {
            val arguments = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, textToInput)
            }
            val success = node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments)
            if (success) {
                Log.i(tag, "Successfully set text '$textToInput' on node '$targetIdOrText'")
                return true
            }
        }
        Log.w(tag, "Could not set text on node '$targetIdOrText'")
        return false
    }

    fun findAndClick(targetIdOrText: String, onComplete: ((Boolean) -> Unit)? = null): Boolean {
        val root = rootInActiveWindow ?: run {
            onComplete?.invoke(false)
            return false
        }
        val found = searchNode(root, targetIdOrText)
        if (found != null) {
            var curr: AccessibilityNodeInfo? = found
            while (curr != null) {
                if (curr.isClickable) {
                    val clicked = curr.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                    if (clicked) {
                        onComplete?.invoke(true)
                        return true
                    }
                }
                curr = curr.parent
            }
            // If direct action didn't succeed, click physical coordinates
            val rect = Rect()
            found.getBoundsInScreen(rect)
            executeClickAt(rect.centerX().toFloat(), rect.centerY().toFloat(), onComplete)
            return true
        }
        onComplete?.invoke(false)
        return false
    }

    fun findNodeCoordinates(targetIdOrText: String): Pair<Float, Float>? {
        val root = rootInActiveWindow ?: return null
        val found = searchNode(root, targetIdOrText) ?: return null
        val rect = Rect()
        found.getBoundsInScreen(rect)
        return Pair(rect.centerX().toFloat(), rect.centerY().toFloat())
    }

    private fun searchNode(node: AccessibilityNodeInfo, target: String): AccessibilityNodeInfo? {
        val targetLower = target.lowercase().trim()
        return searchNodeExact(node, targetLower)
            ?: searchNodeTokenMatch(node, targetLower)
            ?: searchNodeFuzzy(node, targetLower)
    }

    private fun searchNodeExact(node: AccessibilityNodeInfo, targetLower: String): AccessibilityNodeInfo? {
        val text = node.text?.toString()?.lowercase()?.trim()
        val desc = node.contentDescription?.toString()?.lowercase()?.trim()
        val viewId = node.viewIdResourceName?.substringAfterLast("/")?.lowercase()
        val targetSpaced = targetLower.replace('_', ' ')

        if (viewId == targetLower ||
            text == targetLower || text == targetSpaced ||
            desc == targetLower || desc == targetSpaced
        ) {
            return node
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val result = searchNodeExact(child, targetLower)
            if (result != null) return result
        }
        return null
    }

    private fun searchNodeTokenMatch(node: AccessibilityNodeInfo, targetLower: String): AccessibilityNodeInfo? {
        val rawTokens = targetLower.split("_", "-", " ", ".").filter { it.length >= 2 }
        if (rawTokens.isEmpty()) return null

        // Expand synonyms for common UI operations
        val tokens = mutableSetOf<String>()
        tokens.addAll(rawTokens)
        for (token in rawTokens) {
            when (token) {
                "putar", "play", "lagu", "music", "song" -> tokens.addAll(listOf("play", "music", "song", "putar"))
                "pause", "jeda", "stop" -> tokens.addAll(listOf("pause", "jeda", "stop"))
                "cari", "search", "find" -> tokens.addAll(listOf("search", "cari"))
                "next", "lanjut", "berikutnya", "skip" -> tokens.addAll(listOf("next", "lanjut", "berikut"))
                "prev", "previous", "kembali" -> tokens.addAll(listOf("prev", "previous"))
                "tambah", "add", "plus", "new" -> tokens.addAll(listOf("add", "plus", "tambah", "new"))
            }
        }

        val text = node.text?.toString()?.lowercase()?.trim()
        val desc = node.contentDescription?.toString()?.lowercase()?.trim()
        val viewId = node.viewIdResourceName?.substringAfterLast("/")?.lowercase()

        for (t in tokens) {
            if (viewId == t || text == t || desc == t) {
                return node
            }
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val result = searchNodeTokenMatch(child, targetLower)
            if (result != null) return result
        }
        return null
    }

    private fun searchNodeFuzzy(node: AccessibilityNodeInfo, targetLower: String): AccessibilityNodeInfo? {
        if (targetLower.length < 3) return null

        val text = node.text?.toString()?.lowercase()?.trim()
        val desc = node.contentDescription?.toString()?.lowercase()?.trim()
        val viewId = node.viewIdResourceName?.substringAfterLast("/")?.lowercase()

        val idMatch = viewId != null && (viewId.contains(targetLower) || targetLower.contains(viewId))
        val textMatch = text != null && text.length >= 2 && (text.contains(targetLower) || targetLower.contains(text))
        val descMatch = desc != null && desc.length >= 2 && (desc.contains(targetLower) || targetLower.contains(desc))

        if (idMatch || textMatch || descMatch) {
            return node
        }

        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val result = searchNodeFuzzy(child, targetLower)
            if (result != null) return result
        }
        return null
    }

    fun performBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun performHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun performRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)
}
