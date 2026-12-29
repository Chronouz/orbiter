package com.skripsi.orbiter.pruner

import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import com.skripsi.orbiter.model.PrunedNode
import java.util.concurrent.atomic.AtomicInteger

class SatPruner(private val includeBounds: Boolean = true) {

    private val gson: Gson = GsonBuilder().setPrettyPrinting().create()
    private val compactGson: Gson = Gson()

    data class PruneResult(
        val root: PrunedNode?,
        val json: String,
        val rawJson: String,
        val compactJson: String,
        val compactUnboundedJson: String,
        val compactK10Json: String,
        val compactK25Json: String,
        val interactiveNodes: List<PrunedNode>,
        val filteredInteractiveNodes: Int,
        val totalRawNodes: Int,
        val totalPrunedNodes: Int,
        val rawDepth: Int,
        val prunedDepth: Int,
        val pruneOverheadMs: Long
    )

    private fun computeFilteredNodes(nodes: List<PrunedNode>): List<PrunedNode> {
        val filtered = nodes.filter { node ->
            (node.txt != null || node.desc != null || node.isEditable) &&
            !node.id.startsWith("framelayout") && !node.id.startsWith("linearlayout") && !node.id.startsWith("viewgroup")
        }.distinctBy { "${it.id}_${it.txt}_${it.desc}" }
        return if (filtered.isNotEmpty()) filtered else nodes
    }

    fun toCompactJson(nodes: List<PrunedNode>, maxNodes: Int = 15): String {
        val targetList = computeFilteredNodes(nodes)
        val slicedList = if (maxNodes > 0) targetList.take(maxNodes) else targetList
        val compactList = slicedList.map { node ->
            val map = mutableMapOf<String, Any>("id" to node.id)
            node.txt?.let { map["txt"] = it }
            node.desc?.let { map["desc"] = it }
            if (node.isEditable) map["editable"] = true
            map
        }
        return Gson().toJson(compactList)
    }

    private fun computeMaxDepth(node: PrunedNode?): Int {
        if (node == null) return 0
        val children = node.ch
        if (children.isNullOrEmpty()) return 1
        var best = 0
        for (c in children) {
            val d = computeMaxDepth(c)
            if (d > best) best = d
        }
        return 1 + best
    }

    fun pruneTree(root: AccessibilityNodeInfo?, maxNodes: Int = 15): PruneResult {
        val start = System.currentTimeMillis()
        if (root == null) {
            return PruneResult(null, "{}", "{}", "[]", "[]", "[]", "[]", emptyList(), 0, 0, 0, 0, 0, 0)
        }

        val rawCounter = AtomicInteger(0)
        val prunedCounter = AtomicInteger(0)
        val interactiveList = mutableListOf<PrunedNode>()

        val rawRoot = traverseRaw(root, AtomicInteger(0))
        val rawJson = compactGson.toJson(rawRoot)

        val prunedRoot = traverse(root, rawCounter, prunedCounter, interactiveList)
        val overhead = System.currentTimeMillis() - start
        val json = if (prunedRoot != null) gson.toJson(prunedRoot) else "{}"
        val filteredList = computeFilteredNodes(interactiveList)
        val compactJson = toCompactJson(interactiveList, maxNodes = maxNodes)
        val compactUnboundedJson = toCompactJson(interactiveList, maxNodes = -1)
        val compactK10Json = toCompactJson(interactiveList, maxNodes = 10)
        val compactK25Json = toCompactJson(interactiveList, maxNodes = 25)

        return PruneResult(
            root = prunedRoot,
            json = json,
            rawJson = rawJson,
            compactJson = compactJson,
            compactUnboundedJson = compactUnboundedJson,
            compactK10Json = compactK10Json,
            compactK25Json = compactK25Json,
            interactiveNodes = interactiveList,
            filteredInteractiveNodes = filteredList.size,
            totalRawNodes = rawCounter.get(),
            totalPrunedNodes = prunedCounter.get(),
            rawDepth = computeMaxDepth(rawRoot),
            prunedDepth = computeMaxDepth(prunedRoot),
            pruneOverheadMs = overhead
        )
    }

    /** Serializes the full accessibility tree without collapsing passive layout containers (RAW_UNPRUNED baseline). */
    private fun traverseRaw(node: AccessibilityNodeInfo, counter: AtomicInteger): PrunedNode {
        val idx = counter.getAndIncrement()
        val actions = extractActions(node)
        val text = node.text?.toString()?.trim()?.ifEmpty { null }
        val desc = node.contentDescription?.toString()?.trim()?.ifEmpty { null }
        val viewId = node.viewIdResourceName?.substringAfterLast("/")
        val className = node.className?.toString()?.substringAfterLast(".") ?: "View"

        val bounds = if (includeBounds) {
            val rect = Rect()
            node.getBoundsInScreen(rect)
            listOf(rect.left, rect.top, rect.right, rect.bottom)
        } else null

        val children = mutableListOf<PrunedNode>()
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            children.add(traverseRaw(child, counter))
        }

        val nodeId = viewId?.substringAfter(":id/") ?: "${className.lowercase()}_$idx"
        return PrunedNode(
            id = nodeId,
            act = actions,
            txt = text,
            desc = desc,
            bounds = bounds,
            className = className,
            isScrollable = node.isScrollable,
            isEditable = node.isEditable,
            ch = if (children.isNotEmpty()) children else null
        )
    }

    private fun extractActions(node: AccessibilityNodeInfo): List<String> {
        val actions = mutableListOf<String>()
        if (node.isClickable) actions.add("click")
        if (node.isLongClickable) actions.add("long_click")
        if (node.isScrollable) {
            actions.add("scroll")
            actions.add("scroll_forward")
            actions.add("scroll_backward")
        }
        if (node.isCheckable) actions.add("check")
        if (node.isEditable) actions.add("edit")
        return actions
    }

    fun prune(root: AccessibilityNodeInfo?): String {
        return pruneTree(root).json
    }

    private fun traverse(
        node: AccessibilityNodeInfo,
        rawCounter: AtomicInteger,
        prunedCounter: AtomicInteger,
        interactiveList: MutableList<PrunedNode>
    ): PrunedNode? {
        val nodeIndex = rawCounter.getAndIncrement()

        val actions = mutableListOf<String>()
        if (node.isClickable) actions.add("click")
        if (node.isLongClickable) actions.add("long_click")
        if (node.isScrollable) {
            actions.add("scroll")
            actions.add("scroll_forward")
            actions.add("scroll_backward")
        }
        if (node.isCheckable) actions.add("check")
        if (node.isEditable) actions.add("edit")

        val text = node.text?.toString()?.trim()?.ifEmpty { null }
        val desc = node.contentDescription?.toString()?.trim()?.ifEmpty { null }
        val viewId = node.viewIdResourceName?.substringAfterLast("/")
        val className = node.className?.toString()?.substringAfterLast(".") ?: "View"

        val rect = Rect()
        node.getBoundsInScreen(rect)
        val bounds = if (includeBounds) listOf(rect.left, rect.top, rect.right, rect.bottom) else null

        // Traverse children
        val children = mutableListOf<PrunedNode>()
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val prunedChild = traverse(child, rawCounter, prunedCounter, interactiveList)
            if (prunedChild != null) {
                children.add(prunedChild)
            }
        }

        val isInteractive = actions.isNotEmpty() || node.isCheckable || node.isEditable
        val hasSemanticInfo = text != null || desc != null
        val hasViewId = viewId != null

        // Pruning heuristic: Collapse purely non-interactive structural containers
        if (!isInteractive && !hasSemanticInfo && !hasViewId) {
            return when {
                children.isEmpty() -> null
                children.size == 1 -> children[0] // Lift single child up
                else -> {
                    prunedCounter.incrementAndGet()
                    PrunedNode(
                        id = "group_$nodeIndex",
                        act = emptyList(),
                        className = className,
                        bounds = bounds,
                        ch = children
                    )
                }
            }
        }

        // Generate semantic node ID (avoid colliding generic RecyclerView/Tab IDs like "title" or "text")
        val rawResId = viewId?.substringAfter(":id/")
        val genericViewIds = setOf("title", "text", "summary", "icon", "label", "name")
        val semanticId = when {
            rawResId != null && rawResId.lowercase() !in genericViewIds -> rawResId
            text != null && text.length <= 30 -> text.replace(" ", "_").lowercase()
            desc != null && desc.length <= 30 -> desc.replace(" ", "_").lowercase()
            rawResId != null -> rawResId
            else -> "${className.lowercase()}_$nodeIndex"
        }

        prunedCounter.incrementAndGet()

        val prunedNode = PrunedNode(
            id = semanticId,
            act = actions,
            txt = text,
            desc = desc,
            bounds = bounds,
            className = className,
            isScrollable = node.isScrollable,
            isEditable = node.isEditable,
            ch = if (children.isNotEmpty()) children else null
        )

        if (isInteractive || hasSemanticInfo) {
            interactiveList.add(prunedNode)
        }

        return prunedNode
    }
}
