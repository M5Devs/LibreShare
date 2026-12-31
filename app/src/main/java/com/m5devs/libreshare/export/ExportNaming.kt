package com.m5devs.libreshare.export

import java.util.Locale

/** Picks a filename that does not collide with files already in the target folder. */
object ExportNaming {

    fun uniqueName(desired: String, existing: Collection<String>): String {
        val trimmed = desired.trim()
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .trim()
        val clean = when (trimmed) {
            "", ".", ".." -> "file"
            else -> trimmed
        }
        val taken = existing.mapTo(HashSet()) { it.lowercase(Locale.US) }
        if (clean.lowercase(Locale.US) !in taken) return clean

        val dot = clean.lastIndexOf('.')
        val base = if (dot > 0) clean.substring(0, dot) else clean
        val extension = if (dot > 0) clean.substring(dot) else ""
        var index = 1
        while (index < MAX_ATTEMPTS) {
            val candidate = "$base ($index)$extension"
            if (candidate.lowercase(Locale.US) !in taken) return candidate
            index++
        }
        return "$base (${System.currentTimeMillis()})$extension"
    }

    private const val MAX_ATTEMPTS = 10_000
}
