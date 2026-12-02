package com.max.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/** Lets MAX tap / swipe / go back / assist with comments on other apps ONLY after user enables Accessibility & confirms actions. */
class MaxAccessibilityService : AccessibilityService() {

    sealed interface SocialActionResult {
        data object Success : SocialActionResult
        data class SecurityOrLoginBlocked(val reason: String) : SocialActionResult
        data object TargetNotFound : SocialActionResult
    }

    companion object {
        @Volatile
        var instance: MaxAccessibilityService? = null

        private val BLOCKING_SECURITY_MARKERS = listOf(
            "captcha",
            "i'm not a robot",
            "verify you are human",
            "security check",
            "unusual activity",
            "sign in to continue",
            "log in to continue",
            "log in to comment",
            "sign in to comment",
            "create an account",
            "two-factor",
            "enter otp",
            "साइन इन करें",
            "लॉग इन करें",
            "कैप्चा"
        )
    }

    override fun onServiceConnected() {
        instance = this
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    fun clickByLabel(vararg labels: String): Boolean {
        val root = rootInActiveWindow ?: return false
        return findAndClick(root, labels.map { it.lowercase() })
    }

    fun detectSecurityOrLoginWall(root: AccessibilityNodeInfo? = rootInActiveWindow): String? {
        root ?: return null
        return findBlockingMarker(root)
    }

    fun openCommentsSection(): SocialActionResult {
        val root = rootInActiveWindow ?: return SocialActionResult.TargetNotFound
        detectSecurityOrLoginWall(root)?.let { reason ->
            return SocialActionResult.SecurityOrLoginBlocked(reason)
        }
        val clicked = findAndClick(
            root,
            listOf("add a comment", "comments", "comment", "view all", "कमेंट", "टिप्पणी")
        )
        return if (clicked) SocialActionResult.Success else SocialActionResult.TargetNotFound
    }

    /**
     * Inserts and submits a SINGLE user-confirmed comment. Never retries in a loop or bypasses login/CAPTCHA.
     */
    fun postConfirmedComment(commentText: String): SocialActionResult {
        val clean = commentText.trim()
        if (clean.isEmpty()) return SocialActionResult.TargetNotFound
        val root = rootInActiveWindow ?: return SocialActionResult.TargetNotFound
        detectSecurityOrLoginWall(root)?.let { reason ->
            return SocialActionResult.SecurityOrLoginBlocked(reason)
        }

        val inputNode = findEditableCommentField(root) ?: return SocialActionResult.TargetNotFound
        val textBundle = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, clean)
        }
        if (!inputNode.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, textBundle)) {
            return SocialActionResult.TargetNotFound
        }

        // Refresh root if possible after text insertion so enabled Send/Post button is discoverable
        val latestRoot = rootInActiveWindow ?: root
        val clickedSend = findAndClickPostButton(
            latestRoot,
            listOf("send", "post", "publish", "comment", "भेजें", "पोस्ट")
        )
        return if (clickedSend) SocialActionResult.Success else SocialActionResult.TargetNotFound
    }

    private fun findBlockingMarker(node: AccessibilityNodeInfo): String? {
        val label = ((node.contentDescription?.toString() ?: "") + " " + (node.text?.toString() ?: "")).lowercase()
        val match = BLOCKING_SECURITY_MARKERS.firstOrNull { label.contains(it) }
        if (match != null) return match
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val childMatch = findBlockingMarker(child)
            if (childMatch != null) return childMatch
        }
        return null
    }

    private fun findEditableCommentField(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val allEditable = mutableListOf<AccessibilityNodeInfo>()
        collectEditableNodes(node, allEditable)
        if (allEditable.isEmpty()) return null
        val commentMatched = allEditable.firstOrNull { candidate ->
            val meta = (
                (candidate.hintText?.toString() ?: "") + " " +
                    (candidate.contentDescription?.toString() ?: "") + " " +
                    (candidate.text?.toString() ?: "")
                ).lowercase()
            meta.contains("comment") || meta.contains("कमेंट") || meta.contains("टिप्पणी") || meta.contains("reply")
        }
        return commentMatched ?: allEditable.firstOrNull()
    }

    private fun collectEditableNodes(node: AccessibilityNodeInfo, out: MutableList<AccessibilityNodeInfo>) {
        if (node.isEditable && node.isEnabled) {
            out.add(node)
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collectEditableNodes(child, out)
        }
    }

    private fun findAndClickPostButton(node: AccessibilityNodeInfo, labels: List<String>): Boolean {
        if (!node.isEditable) {
            val label = ((node.contentDescription?.toString() ?: "") + " " + (node.text?.toString() ?: "")).lowercase()
            val excluded = label.contains("cancel") || label.contains("close") || label.contains("dislike") ||
                label.contains("add a comment")
            if (!excluded && labels.any { label == it || label.contains("$it ") || label.endsWith(" $it") || label.contains("send") || label.contains("post") }) {
                var n: AccessibilityNodeInfo? = node
                while (n != null && !n.isClickable) n = n.parent
                if (n != null && n.isEnabled && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            }
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (findAndClickPostButton(child, labels)) return true
        }
        return false
    }

    private fun findAndClick(node: AccessibilityNodeInfo, labels: List<String>): Boolean {
        val label = ((node.contentDescription?.toString() ?: "") + " " + (node.text?.toString() ?: "")).lowercase()
        val isDislike = label.contains("dislike") || label.contains("नापसंद")
        if (!isDislike && labels.any { label.contains(it) }) {
            var n: AccessibilityNodeInfo? = node
            while (n != null && !n.isClickable) n = n.parent
            if (n != null && n.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
        }
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            if (findAndClick(child, labels)) return true
        }
        return false
    }

    /** Swipe up = next Short / Reel / scroll down. */
    fun swipeUp() {
        val m = resources.displayMetrics
        val path = Path().apply {
            moveTo(m.widthPixels / 2f, m.heightPixels * 0.75f)
            lineTo(m.widthPixels / 2f, m.heightPixels * 0.25f)
        }
        val g = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(path, 0, 300))
            .build()
        dispatchGesture(g, null, null)
    }

    fun back() {
        performGlobalAction(GLOBAL_ACTION_BACK)
    }

    fun home() {
        performGlobalAction(GLOBAL_ACTION_HOME)
    }
}
