package com.arrbisto.iridiumforge.core

object IridiumNativeBridge {
    val isNativeLoaded: Boolean = try {
        System.loadLibrary("iridium_forge")
        true
    } catch (_: UnsatisfiedLinkError) {
        false
    }

    external fun nativeVersion(): String
    external fun nativeAdBlockMatch(host: String): Boolean

    fun runtimeSummary(): String {
        return if (isNativeLoaded) {
            runCatching { nativeVersion() }.getOrDefault("libiridium_forge.so loaded")
        } else {
            "Kotlin fallback engine (cross-compile arm64-v8a libiridium_forge.so via CI)"
        }
    }

    fun checkAdBlockHost(host: String): Boolean {
        return if (isNativeLoaded) {
            runCatching { nativeAdBlockMatch(host) }.getOrDefault(false)
        } else {
            false
        }
    }
}
