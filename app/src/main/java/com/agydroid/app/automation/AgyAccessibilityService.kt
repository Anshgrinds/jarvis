package com.agydroid.app.automation

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class AgyAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isConnected.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Passive inspection on demand; no noisy background polling
    }

    override fun onInterrupt() = Unit

    override fun onDestroy() {
        if (instance === this) instance = null
        _isConnected.value = false
        super.onDestroy()
    }

    fun currentPackageName(): String =
        rootInActiveWindow?.packageName?.toString() ?: "Unknown"

    fun dumpUiTreeSummary(maxNodes: Int = 60): String {
        val root = rootInActiveWindow ?: return "No active window root available."
        val sb = StringBuilder()
        var count = 0

        fun traverse(node: AccessibilityNodeInfo, depth: Int) {
            if (count >= maxNodes) return
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val viewId = node.viewIdResourceName?.substringAfterLast("/")?.trim().orEmpty()

            if (text.isNotEmpty() || desc.isNotEmpty() || node.isClickable || node.isEditable) {
                sb.append("  ".repeat(depth.coerceAtMost(6)))
                sb.append("[")
                if (node.isClickable) sb.append("CLICK ")
                if (node.isEditable) sb.append("INPUT ")
                if (text.isNotEmpty()) sb.append("text=\"$text\" ")
                if (desc.isNotEmpty()) sb.append("desc=\"$desc\" ")
                if (viewId.isNotEmpty()) sb.append("id=\"$viewId\"")
                sb.append("]\n")
                count++
            }
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                traverse(child, depth + 1)
            }
        }

        traverse(root, 0)
        return sb.toString().ifBlank { "Window has no readable UI nodes." }
    }

    fun clickByQuery(query: String): Result<String> {
        val root = rootInActiveWindow ?: return Result.failure(IllegalStateException("Accessibility window unavailable"))
        val target = findNode(root, query)
            ?: return Result.failure(IllegalStateException("No UI element matching \"$query\""))

        var clickable: AccessibilityNodeInfo? = target
        while (clickable != null && !clickable.isClickable) {
            clickable = clickable.parent
        }
        val ok = (clickable ?: target).performAction(AccessibilityNodeInfo.ACTION_CLICK)
        return if (ok) {
            Result.success("Clicked \"$query\"")
        } else {
            Result.failure(IllegalStateException("Click action rejected for \"$query\""))
        }
    }

    fun longClickByQuery(query: String): Result<String> {
        val root = rootInActiveWindow ?: return Result.failure(IllegalStateException("Accessibility window unavailable"))
        val target = findNode(root, query)
            ?: return Result.failure(IllegalStateException("No UI element matching \"$query\""))

        var clickable: AccessibilityNodeInfo? = target
        while (clickable != null && !clickable.isLongClickable) {
            clickable = clickable.parent
        }
        val ok = (clickable ?: target).performAction(AccessibilityNodeInfo.ACTION_LONG_CLICK)
        return if (ok) Result.success("Long-clicked \"$query\"")
        else Result.failure(IllegalStateException("Long-click rejected for \"$query\""))
    }

    fun swipe(startX: Float, startY: Float, endX: Float, endY: Float, durationMs: Long = 350L): Result<String> {
        val path = Path().apply {
            moveTo(startX, startY)
            lineTo(endX, endY)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs.coerceIn(50L, 2000L))
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        val ok = dispatchGesture(gesture, null, null)
        return if (ok) Result.success("Swiped ($startX,$startY) -> ($endX,$endY)")
        else Result.failure(IllegalStateException("Gesture dispatch failed"))
    }

    fun inputTextByQuery(query: String, text: String): Result<String> {
        val root = rootInActiveWindow ?: return Result.failure(IllegalStateException("Accessibility window unavailable"))
        val target = if (query.isBlank()) {
            findFirstEditable(root)
        } else {
            findNode(root, query) ?: findFirstEditable(root)
        } ?: return Result.failure(IllegalStateException("No editable input field found for \"$query\""))

        target.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        return if (ok) {
            Result.success("Entered text into \"${query.ifBlank { "focused field" }}\"")
        } else {
            Result.failure(IllegalStateException("Failed to set text"))
        }
    }

    fun scroll(down: Boolean): Result<String> {
        val root = rootInActiveWindow ?: return Result.failure(IllegalStateException("Accessibility window unavailable"))
        val scrollable = findFirstScrollable(root) ?: root
        val action = if (down) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        } else {
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        }
        val ok = scrollable.performAction(action)
        return if (ok) {
            Result.success("Scrolled ${if (down) "down" else "up"}")
        } else {
            Result.failure(IllegalStateException("No scrollable container responded"))
        }
    }

    fun performGlobal(actionName: String): Result<String> {
        val action = when (actionName.lowercase()) {
            "back" -> GLOBAL_ACTION_BACK
            "home" -> GLOBAL_ACTION_HOME
            "recents" -> GLOBAL_ACTION_RECENTS
            else -> return Result.failure(IllegalArgumentException("Unknown global action: $actionName"))
        }
        val ok = performGlobalAction(action)
        return if (ok) Result.success("Performed global $actionName")
        else Result.failure(IllegalStateException("Global action $actionName failed"))
    }

    private fun findNode(root: AccessibilityNodeInfo, query: String): AccessibilityNodeInfo? {
        val q = query.trim().lowercase()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)

        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            val text = node.text?.toString()?.lowercase().orEmpty()
            val desc = node.contentDescription?.toString()?.lowercase().orEmpty()
            val id = node.viewIdResourceName?.lowercase().orEmpty()

            if (text.contains(q) || desc.contains(q) || id.endsWith("/$q") || id == q) {
                return node
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return null
    }

    private fun findFirstEditable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.isEditable) return node
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return null
    }

    private fun findFirstScrollable(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val node = queue.removeFirst()
            if (node.isScrollable) return node
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return null
    }

    companion object {
        @Volatile
        var instance: AgyAccessibilityService? = null
            private set

        private val _isConnected = MutableStateFlow(false)
        val isConnected: StateFlow<Boolean> = _isConnected.asStateFlow()
    }
}
