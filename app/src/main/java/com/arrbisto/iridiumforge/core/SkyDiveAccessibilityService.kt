package com.arrbisto.iridiumforge.core

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.provider.Settings
import android.text.TextUtils
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class SkyDiveSnapshot(
    val isConnected: Boolean = false,
    val lastPackage: String = "",
    val lastNodeCount: Int = 0,
    val lastSummary: String = "SkyDive idle. Enable Accessibility Service to inspect UI trees.",
)

class SkyDiveAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _snapshot.value = _snapshot.value.copy(
            isConnected = true,
            lastSummary = "SkyDive connected and ready for user-requested navigation.",
        )
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString().orEmpty()
        val root = rootInActiveWindow
        val count = if (root != null) countNodes(root, 0, 80) else 0
        if (pkg.isNotBlank()) {
            _snapshot.value = SkyDiveSnapshot(
                isConnected = true,
                lastPackage = pkg,
                lastNodeCount = count,
                lastSummary = "Observing $pkg ($count interactive nodes sampled)",
            )
        }
    }

    override fun onInterrupt() {
        _snapshot.value = _snapshot.value.copy(lastSummary = "SkyDive interrupted by system.")
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        _snapshot.value = _snapshot.value.copy(isConnected = false)
        super.onDestroy()
    }

    fun clickNodeByText(targetText: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val matches = root.findAccessibilityNodeInfosByText(targetText)
        for (node in matches) {
            if (node.isClickable && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                return true
            }
            var parent = node.parent
            var hops = 0
            while (parent != null && hops < 4) {
                if (parent.isClickable && parent.performAction(AccessibilityNodeInfo.ACTION_CLICK)) {
                    return true
                }
                parent = parent.parent
                hops++
            }
        }
        return false
    }

    private fun countNodes(node: AccessibilityNodeInfo?, current: Int, cap: Int): Int {
        if (node == null || current >= cap) return current
        var total = current + 1
        for (i in 0 until node.childCount) {
            if (total >= cap) break
            total = countNodes(node.getChild(i), total, cap)
        }
        return total
    }

    companion object {
        @Volatile
        var instance: SkyDiveAccessibilityService? = null
            private set

        private val _snapshot = MutableStateFlow(SkyDiveSnapshot())
        val snapshot: StateFlow<SkyDiveSnapshot> = _snapshot.asStateFlow()

        fun isServiceEnabled(context: Context): Boolean {
            val expected = "${context.packageName}/${SkyDiveAccessibilityService::class.java.canonicalName}"
            val enabled = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false
            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabled)
            while (splitter.hasNext()) {
                if (splitter.next().equals(expected, ignoreCase = true)) {
                    return true
                }
            }
            return false
        }
    }
}
