package com.hippo.ehviewer.enhancements.source.nhentai

import java.io.IOException
import java.util.Locale

enum class NhentaiSort(
    val apiValue: String,
    val queryFilter: String? = null,
    val sortByFavoritesLocally: Boolean = false
) {
    RECENT("date"),
    POPULAR("popular"),
    POPULAR_MONTH("popular-month"),
    POPULAR_WEEK("popular-week"),
    POPULAR_TODAY("popular-today"),
    MOST_FAVORITED("popular", queryFilter = "favorites:>=1000", sortByFavoritesLocally = true),
    HALL_OF_FAME("popular", queryFilter = "favorites:>=5000", sortByFavoritesLocally = true),
    LONG_READS("popular", queryFilter = "pages:>=50", sortByFavoritesLocally = false)
}

data class NhentaiPageSpec(
    val pageNumber: Int, // 1-based
    val extension: String, // jpg, png, gif, webp
    val width: Int = 0,
    val height: Int = 0,
    val directImageUrl: String? = null,
    val directThumbUrl: String? = null
)

data class NhentaiTag(
    val id: Long,
    val type: String, // parody, character, tag, artist, group, language, category
    val name: String,
    val count: Int = 0,
    val description: String = ""
) {
    fun toSearchToken(): String {
        val cleanName = name.trim()
        val quoted = if (cleanName.contains(' ')) "\"$cleanName\"" else cleanName
        return if (type.isBlank()) quoted else "${type.lowercase(Locale.ROOT)}:$quoted"
    }
}

data class NhentaiComment(
    val id: Long,
    val galleryId: Long,
    val username: String,
    val avatarUrl: String,
    val postDateEpochSec: Long,
    val body: String
)

data class NhentaiCommentsResult(
    val comments: List<NhentaiComment>,
    val currentPage: Int,
    val totalPages: Int,
    val totalCount: Int
)

data class NhentaiGallerySummary(
    val id: Long,
    val mediaId: String,
    val title: String,
    val thumbUrl: String,
    val languageCode: String?, // EN, ZH, JP, or null
    val numPages: Int,
    val numFavorites: Int = 0
)

data class NhentaiGalleryDetail(
    val id: Long,
    val mediaId: String,
    val titlePretty: String,
    val titleEnglish: String,
    val titleJapanese: String,
    val coverUrl: String,
    val thumbUrl: String,
    val pages: List<NhentaiPageSpec>,
    val tags: List<NhentaiTag>,
    val numFavorites: Int,
    val uploadDateEpochSec: Long,
    val languageCode: String?,
    val comments: List<NhentaiComment> = emptyList(),
    val commentCount: Int = comments.size
) {
    val displayTitle: String
        get() = titlePretty.ifBlank { titleEnglish.ifBlank { titleJapanese.ifBlank { "#$id" } } }

    val secondaryTitle: String
        get() = when {
            titleJapanese.isNotBlank() && titleJapanese != displayTitle -> titleJapanese
            titleEnglish.isNotBlank() && titleEnglish != displayTitle -> titleEnglish
            else -> ""
        }

    val numPages: Int
        get() = pages.size
}

data class NhentaiListResult(
    val galleries: List<NhentaiGallerySummary>,
    val currentPage: Int,
    val totalPages: Int,
    val perPage: Int
)

/**
 * Thrown whenever nhentai.net gates a request behind a Cloudflare challenge (HTTP 403/503).
 * Callers must present the visible [NhentaiWebViewActivity] so the user can complete
 * verification directly; never auto-bypassed.
 */
class NhentaiCloudflareException(
    val targetUrl: String,
    val statusCode: Int,
    message: String = "Cloudflare verification required ($statusCode)"
) : IOException(message)
