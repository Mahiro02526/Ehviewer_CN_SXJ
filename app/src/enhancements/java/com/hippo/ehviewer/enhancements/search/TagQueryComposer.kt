package com.hippo.ehviewer.enhancements.search

/**
 * Pure E-Hentai tag search query composer supporting CN-translated autocomplete with
 * `-` exclusion prefixes, clean quoting (`ns:"tag$"`), single-space normalization,
 * and deduplication/polarity toggling.
 */
object TagQueryComposer {

    data class ActiveToken(
        val keyword: String,
        val isExcludedPrefix: Boolean
    )

    private val NAMESPACE_TO_PREFIX: Map<String, String> = mapOf(
        "artist" to "a:",
        "cosplayer" to "cos:",
        "character" to "c:",
        "female" to "f:",
        "group" to "g:",
        "language" to "l:",
        "male" to "m:",
        "mixed" to "x:",
        "other" to "o:",
        "parody" to "p:",
        "reclass" to "r:",
        "rows" to "rows:",
        "temp" to "t:"
    )

    /**
     * Extracts the trailing uncommitted search token being typed by the user, stripping
     * any leading `-` exclusion operator so EhTagDatabase.suggest() still matches CN/EN tags.
     */
    @JvmStatic
    fun extractActiveToken(rawQuery: String?): ActiveToken {
        if (rawQuery.isNullOrBlank()) {
            return ActiveToken("", false)
        }
        val parts = rawQuery.trimEnd().split(Regex("\\s+"))
        val collected = ArrayList<String>()
        for (i in parts.indices.reversed()) {
            val part = parts[i]
            if (part.contains(":") || part.contains("$") || part.contains("\"")) {
                break
            }
            collected.add(0, part)
        }
        val rawToken = collected.joinToString(" ").trim()
        if (rawToken.startsWith("-")) {
            return ActiveToken(rawToken.substring(1).trim(), true)
        }
        return ActiveToken(rawToken, false)
    }

    /**
     * Formats an EhTagDatabase tag (`namespace:tag name`) into E-Hentai search syntax.
     */
    @JvmStatic
    fun formatTagToken(
        rawTag: String,
        isDownloadSearch: Boolean,
        exclude: Boolean
    ): String {
        val cleaned = rawTag.trim().removePrefix("-")
        val colonIdx = cleaned.indexOf(':')
        val base = if (colonIdx <= 0 || colonIdx >= cleaned.length - 1) {
            cleaned
        } else {
            val namespace = cleaned.substring(0, colonIdx)
            val tagName = cleaned.substring(colonIdx + 1)
            if (isDownloadSearch) {
                "$namespace:$tagName"
            } else {
                val prefix = NAMESPACE_TO_PREFIX[namespace]
                if (prefix != null) {
                    "$prefix\"$tagName$\""
                } else {
                    cleaned
                }
            }
        }
        return if (exclude && base.isNotEmpty()) "-$base" else base
    }

    /**
     * Replaces the trailing incomplete token in [currentQuery] with [formattedTagToken],
     * avoiding duplicate spaces, duplicate tokens, and conflicting include/exclude duplicates.
     */
    @JvmStatic
    fun applyTagToQuery(
        currentQuery: String?,
        formattedTagToken: String
    ): String {
        val target = formattedTagToken.trim()
        if (target.isEmpty()) return currentQuery?.trim().orEmpty()

        val existingTokens = tokenizePreservingQuotes(currentQuery.orEmpty()).toMutableList()

        // Strip trailing incomplete uncommitted token(s) (those without ':' / '$' / quotes).
        while (existingTokens.isNotEmpty()) {
            val last = existingTokens.last()
            if (last.contains(":") || last.contains("$") || last.contains("\"")) {
                break
            }
            existingTokens.removeAt(existingTokens.lastIndex)
        }

        val opposite = if (target.startsWith("-")) target.substring(1) else "-$target"
        existingTokens.removeAll { it.equals(target, ignoreCase = true) || it.equals(opposite, ignoreCase = true) }
        existingTokens.add(target)

        return existingTokens.joinToString(" ")
    }

    private fun tokenizePreservingQuotes(input: String): List<String> {
        val tokens = ArrayList<String>()
        val current = StringBuilder()
        var inQuotes = false
        for (ch in input) {
            when {
                ch == '"' -> {
                    inQuotes = !inQuotes
                    current.append(ch)
                }
                ch.isWhitespace() && !inQuotes -> {
                    if (current.isNotEmpty()) {
                        tokens.add(current.toString())
                        current.setLength(0)
                    }
                }
                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) {
            tokens.add(current.toString())
        }
        return tokens
    }
}
