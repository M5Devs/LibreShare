package com.m5devs.libreshare.apps

object AppNaming {

    fun apkFileName(label: String, versionName: String): String {
        val labelPart = sanitize(label).ifEmpty { "app" }
        val versionPart = sanitize(versionName).ifEmpty { "unknown" }
        val stem = "${labelPart}_${versionPart}".trim('.', '_', '-').take(MAX_STEM)
        return "${stem.ifEmpty { "app" }}.apk"
    }

    private fun sanitize(raw: String): String =
        raw.trim()
            .replace(INVALID, "_")
            .replace(REPEATED, "_")
            .trim('.', '_', '-')

    private val INVALID = Regex("[^A-Za-z0-9._-]+")
    private val REPEATED = Regex("_{2,}")
    private const val MAX_STEM = 100
}
