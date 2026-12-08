package io.github.dnsguard.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Dismisses splash ads and promo popups by tapping safe controls, following the same
 * approach as GKD's global splash rules. No root required.
 *
 * Scope is deliberately narrow and conservative:
 * - only apps the user opted in through [Scopes] (which now includes TV package names);
 * - only short, unambiguous dismiss labels ("跳过", "关闭", "以后再说" ...);
 * - anything containing purchase wording is skipped so a mis-tap can never subscribe to
 *   a VIP plan or trigger a payment;
 * - no screen content is logged or transmitted.
 */
class SplashSkipService : AccessibilityService() {

    private var lastTapAt = 0L

    /** Set via `setprop log.tag.DNSGuard.SplashSkip VERBOSE` to trace event flow. */
    private val verboseLog: Boolean
        get() = Log.isLoggable(TAG, Log.VERBOSE)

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
        val pkg = event.packageName?.toString() ?: return
        // Any opted-in package may raise the event; the list lives in Scopes.
        if (!Scopes.isEnabled(applicationContext, pkg)) return
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED &&
            event.eventType != AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
        ) return

        // Debounce: the same popup fires many CONTENT_CHANGED events per second.
        val now = System.currentTimeMillis()
        if (now - lastTapAt < TAP_COOLDOWN_MS) return

        if (verboseLog) {
            Log.d(TAG, "event pkg=$pkg type=${event.eventType}")
        }
        val root = event.source ?: rootInActiveWindow ?: run {
            Log.w(TAG, "event source null")
            return
        }
        val target = findDismissNode(root, depth = 0)
        if (target != null && tap(target)) {
            lastTapAt = now
            Log.i(TAG, "dismissed ad/popup in $pkg")
        }
        root.recycle()
    }

    private fun findDismissNode(node: AccessibilityNodeInfo, depth: Int): AccessibilityNodeInfo? {
        if (depth > 14) return null
        if (isDismissControl(node)) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findDismissNode(child, depth + 1)
            // Android 9 pools AccessibilityNodeInfo; an un-recycled child leaks.
            if (found != null) return found
            child.recycle()
        }
        return null
    }

    private fun isDismissControl(node: AccessibilityNodeInfo): Boolean {
        if (!node.isVisibleToUser) return false
        if (DismissRule.isSafeById(node.viewIdResourceName)) return true
        val label = node.text?.toString() ?: node.contentDescription?.toString()
        return DismissRule.isSafe(label)
    }

    private fun tap(node: AccessibilityNodeInfo): Boolean {
        var cur: AccessibilityNodeInfo? = node
        // The label is often not clickable; walk up to the clickable ancestor (GKD does the same).
        repeat(5) {
            if (cur == null) return false
            if (cur.isEnabled && cur.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return true
            val next = cur.parent
            if (next !== node) cur.recycle()
            cur = next
        }
        return false
    }

    override fun onInterrupt() { Log.w(TAG, "interrupted") }

    companion object {
        private const val TAG = "DNSGuard.SplashSkip"
        private const val TAP_COOLDOWN_MS = 600L

    }
}
