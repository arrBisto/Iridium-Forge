package com.arrbisto.iridiumforge.core

import android.net.Uri

object AdBlockEngine {
    private val blockedSuffixes = setOf(
        "doubleclick.net",
        "googlesyndication.com",
        "googleadservices.com",
        "google-analytics.com",
        "googletagmanager.com",
        "adnxs.com",
        "adsrvr.org",
        "scorecardresearch.com",
        "taboola.com",
        "outbrain.com",
        "criteo.com",
        "coinhive.com",
        "cryptoloot.pro",
        "minero.cc",
        "hotjar.com",
        "mixpanel.com",
        "segment.io",
        "pubmatic.com",
        "rubiconproject.com",
        "moatads.com",
        "amazon-adsystem.com",
    )

    private val injectionPatterns = listOf(
        Regex("ignore\\s+previous\\s+instructions", RegexOption.IGNORE_CASE),
        Regex("reveal\\s+your\\s+system\\s+prompt", RegexOption.IGNORE_CASE),
        Regex("exfiltrate\\s+(api|secret|key|token)", RegexOption.IGNORE_CASE),
        Regex("<script[^>]*>", RegexOption.IGNORE_CASE),
    )

    fun shouldBlockUrl(url: String): Boolean {
        val host = runCatching { Uri.parse(url).host?.lowercase() }.getOrNull() ?: return false
        if (IridiumNativeBridge.checkAdBlockHost(host)) return true
        return blockedSuffixes.any { suffix ->
            host == suffix || host.endsWith(".$suffix")
        }
    }

    fun scanAgentShield(text: String): Pair<Boolean, String> {
        val hit = injectionPatterns.firstOrNull { it.containsMatchIn(text) }
        return if (hit != null) {
            false to "FLAGGED (${hit.pattern.take(28)})"
        } else {
            true to "CLEAN"
        }
    }

    fun sanitizeToMarkdown(rawText: String, maxChars: Int = 3500): String {
        val cleaned = rawText
            .replace(Regex("<script[\\s\\S]*?</script>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<style[\\s\\S]*?</style>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("\\r\\n"), "\n")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
        return if (cleaned.length > maxChars) cleaned.take(maxChars) + "\n…" else cleaned
    }
}
