package com.hippo.ehviewer.enhancements.util

/**
 * Crash-safe comparator for upstream numeric versions (e.g. "2.0.2.11") and
 * fork-suffixed versions (e.g. "2.0.2.11-kf.3", "v2.0.2.11+build").
 *
 * Never throws NumberFormatException on non-numeric segments or suffixes.
 */
object VersionComparator {

    private data class ParsedVersion(
        val core: List<Int>,
        val suffixTokens: List<String>
    )

    @JvmStatic
    fun compare(version1: String?, version2: String?): Int {
        val v1 = parse(version1)
        val v2 = parse(version2)

        val coreLen = maxOf(v1.core.size, v2.core.size)
        for (i in 0 until coreLen) {
            val a = v1.core.getOrElse(i) { 0 }
            val b = v2.core.getOrElse(i) { 0 }
            if (a != b) return a.compareTo(b)
        }

        val s1 = v1.suffixTokens
        val s2 = v2.suffixTokens
        if (s1.isEmpty() && s2.isEmpty()) return 0
        if (s1.isEmpty()) return -1
        if (s2.isEmpty()) return 1

        val suffixLen = maxOf(s1.size, s2.size)
        for (i in 0 until suffixLen) {
            val t1 = s1.getOrNull(i)
            val t2 = s2.getOrNull(i)
            if (t1 == null && t2 == null) return 0
            if (t1 == null) return -1
            if (t2 == null) return 1
            val n1 = t1.toIntOrNull()
            val n2 = t2.toIntOrNull()
            val cmp = if (n1 != null && n2 != null) {
                n1.compareTo(n2)
            } else {
                t1.compareTo(t2, ignoreCase = true)
            }
            if (cmp != 0) return cmp
        }
        return 0
    }

    private fun parse(raw: String?): ParsedVersion {
        val cleaned = raw
            ?.trim()
            ?.removePrefix("v")
            ?.removePrefix("V")
            ?.substringBefore('+')
            .orEmpty()
        if (cleaned.isEmpty()) {
            return ParsedVersion(emptyList(), emptyList())
        }

        val dashIndex = cleaned.indexOf('-')
        val corePart = if (dashIndex >= 0) cleaned.substring(0, dashIndex) else cleaned
        val suffixPart = if (dashIndex >= 0) cleaned.substring(dashIndex + 1) else ""

        val core = corePart.split('.').map { segment ->
            val digits = segment.takeWhile { it.isDigit() }
            digits.toIntOrNull() ?: 0
        }
        val suffixTokens = if (suffixPart.isEmpty()) {
            emptyList()
        } else {
            suffixPart.split('.', '-', '_').filter { it.isNotEmpty() }
        }
        return ParsedVersion(core, suffixTokens)
    }
}
