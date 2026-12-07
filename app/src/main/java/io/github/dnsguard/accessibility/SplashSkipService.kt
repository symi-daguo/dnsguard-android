package io.github.dnsguard.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.os.Build
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Skips splash ads by tapping the visible "跳过/skip" control, the same mechanism
 * used by GKD's global splash rule. Root is not required.
 *
 * Scope is deliberately narrow: only a small set of text/id patterns are matched,
 * and only inside apps the user opted in via DataStore. No network, no logging of
 * screen content, no data leaves the device.
 */
class SplashSkipService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        val info = AccessibilityServiceInfo().apply {
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
            feedbackType = AccessibilityServiceInfo.FEEDBACK_GENERIC
            flags = AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS or
                AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            notificationTimeout = 80
        }
        serviceInfo = info
        Log.i(TAG, "SplashSkipService connected")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString() ?: ""
        if (pkg != TARGET && event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        if (pkg != TARGET) return
        // event.source is the window that fired the event; rootInActiveWindow can still
        // point at our own app during fast app switches (observed on MIUI).
        val root = event.source ?: rootInActiveWindow
        if (root == null) {
            android.util.Log.w(TAG, "event source null")
            return
        }
        if (!Scopes.isEnabled(applicationContext, pkg)) return

        // Walk the whole tree (GKD quickFind does the same); findByText misses some custom views.
        val target = findSkipNode(root, depth = 0)
        if (target != null && tap(target)) {
            Log.i(TAG, "skipped splash ad in $pkg")
        }
        root.recycle()
    }

    private fun findSkipNode(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (depth > 12) return null
        if (isSplashSkip(node)) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findSkipNode(child, depth + 1)
            if (found != null) return found
        }
        return null
    }

    private fun isSplashSkip(node: AccessibilityNodeInfo): Boolean {
        val text = node.text?.toString()?.trim()?.lowercase() ?: return false
        if (text.length >= 10) return false
        val byText = text.contains("跳过") || text.contains("跳過") || text.contains("skip")
        val id = node.viewIdResourceName?.lowercase().orEmpty()
        val byId = id.contains("splash_skip") || id.endsWith("skip_btn") || id.contains("tv_skip")
        return (byText || byId) && node.isVisibleToUser
    }

    private fun tap(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        // The text view is often not clickable; walk up to the clickable parent (GKD does the same).
        repeat(5) {
            if (cur == null) return false
            if (cur.isEnabled && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            cur = cur.parent
        }
        return false
    }

    override fun onInterrupt() { Log.w(TAG, "interrupted") }

    companion object {
        private const val TAG = "DNSGuard.SplashSkip"
        private const val TARGET = "com.youku.phone"
    }
}
