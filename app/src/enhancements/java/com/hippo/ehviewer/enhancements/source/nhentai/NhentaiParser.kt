package com.hippo.ehviewer.enhancements.source.nhentai

import com.alibaba.fastjson.JSON
import com.alibaba.fastjson.JSONArray
import com.alibaba.fastjson.JSONObject
import org.jsoup.Jsoup
import java.util.Locale
import java.util.regex.Pattern

/**
 * Pure JVM parser & URL builder for nhentai.net (supports API v2, legacy v1 JSON, and HTML fallback).
 */
object NhentaiParser {

    const val BASE_URL = "https://nhentai.net"

    val IMAGE_CDN_HOSTS = listOf(
        "i2.nhentai.net",
        "i3.nhentai.net",
        "i4.nhentai.net",
        "i9.nhentai.net",
        "i1.nhentai.net"
    )

    val THUMB_CDN_HOSTS = listOf(
        "t2.nhentai.net",
        "t3.nhentai.net",
        "t4.nhentai.net",
        "t9.nhentai.net",
        "t1.nhentai.net"
    )

    @JvmStatic
    fun defaultProbePathForHost(host: String): String {
        return when {
            host == "nhentai.net" -> "/favicon.ico"
            host.startsWith("t") -> "/galleries/0/thumb.jpg"
            else -> "/galleries/0/1.jpg"
        }
    }

    private val DIRECT_ID_PATTERN = Pattern.compile(
        "^(?:#|/?g/|https?://(?:www\\.)?nhentai\\.net/g/)?(\\d{1,7})(?:/.*)?$",
        Pattern.CASE_INSENSITIVE
    )

    private val WINDOW_GALLERY_JSON_PARSE = Pattern.compile(
        "window\\._gallery\\s*=\\s*JSON\\.parse\\(\"((?:[^\"\\\\]|\\\\.)*)\"\\)"
    )

    private val MEDIA_ID_FROM_URL = Pattern.compile("/galleries/(\\d+)/")

    @JvmStatic
    fun extractDirectGalleryId(input: String?): Long? {
        val trimmed = input?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val matcher = DIRECT_ID_PATTERN.matcher(trimmed)
        if (!matcher.matches()) return null
        val id = matcher.group(1)?.toLongOrNull() ?: return null
        return if (id > 0L) id else null
    }

    /**
     * Composes the effective nhentai API v2 search query by combining the user's query with any
     * metric filter attached to [sort] (e.g., `favorites:>=1000`, `pages:>=50`) without duplicating
     * an existing filter of the same key.
     */
    @JvmStatic
    fun composeSearchQuery(userQuery: String?, sort: NhentaiSort): String {
        val trimmed = userQuery?.trim().orEmpty()
        val filter = sort.queryFilter?.trim().orEmpty()
        if (filter.isEmpty()) {
            return trimmed.ifEmpty { "*" }
        }
        if (trimmed.isEmpty() || trimmed == "*") {
            return filter
        }
        val filterKey = filter.substringBefore(':').lowercase(Locale.ROOT)
        val lower = trimmed.lowercase(Locale.ROOT)
        return if (filterKey.isNotEmpty() && lower.contains("$filterKey:")) {
            trimmed
        } else {
            "$trimmed $filter"
        }
    }

    @JvmStatic
    fun mapImageTypeToExt(typeCode: String?): String {
        return when (typeCode?.trim()?.lowercase(Locale.ROOT)) {
            "p", "png" -> "png"
            "g", "gif" -> "gif"
            "w", "webp" -> "webp"
            "j", "jpg", "jpeg" -> "jpg"
            else -> "jpg"
        }
    }

    @JvmStatic
    fun buildCoverUrl(mediaId: String, ext: String, hostIndex: Int = 0): String {
        val host = THUMB_CDN_HOSTS[hostIndex.coerceIn(0, THUMB_CDN_HOSTS.lastIndex)]
        return "https://$host/galleries/$mediaId/cover.${mapImageTypeToExt(ext)}"
    }

    @JvmStatic
    fun buildThumbUrl(mediaId: String, ext: String, hostIndex: Int = 0): String {
        val host = THUMB_CDN_HOSTS[hostIndex.coerceIn(0, THUMB_CDN_HOSTS.lastIndex)]
        return "https://$host/galleries/$mediaId/thumb.${mapImageTypeToExt(ext)}"
    }

    @JvmStatic
    fun buildPageImageUrl(mediaId: String, pageNumber: Int, ext: String, hostIndex: Int = 0): String {
        val host = IMAGE_CDN_HOSTS[hostIndex.coerceIn(0, IMAGE_CDN_HOSTS.lastIndex)]
        return "https://$host/galleries/$mediaId/$pageNumber.${mapImageTypeToExt(ext)}"
    }

    @JvmStatic
    fun buildPageImageCandidates(mediaId: String, page: NhentaiPageSpec): List<String> {
        val urls = LinkedHashSet<String>()
        if (!page.directImageUrl.isNullOrBlank()) {
            val normalizedDirect = resolveMediaOrAbsoluteUrl(page.directImageUrl, isThumb = false)
            urls.add(normalizedDirect)
            // Also fan out direct path across all active image CDN hosts
            val afterScheme = normalizedDirect.removePrefix("https://").removePrefix("http://")
            val slashIdx = afterScheme.indexOf('/')
            if (slashIdx > 0) {
                val path = afterScheme.substring(slashIdx)
                for (host in IMAGE_CDN_HOSTS) {
                    urls.add("https://$host$path")
                }
            }
        }
        if (mediaId.isNotBlank()) {
            val primaryExt = mapImageTypeToExt(page.extension)
            for (host in IMAGE_CDN_HOSTS) {
                urls.add("https://$host/galleries/$mediaId/${page.pageNumber}.$primaryExt")
            }
            val fallbackExts = listOf("webp", "jpg", "png").filter { it != primaryExt }
            for (ext in fallbackExts) {
                urls.add("https://${IMAGE_CDN_HOSTS[0]}/galleries/$mediaId/${page.pageNumber}.$ext")
            }
        }
        return urls.toList()
    }

    @JvmStatic
    fun buildPageThumbUrl(mediaId: String, pageNumber: Int, ext: String, hostIndex: Int = 0): String {
        val host = THUMB_CDN_HOSTS[hostIndex.coerceIn(0, THUMB_CDN_HOSTS.lastIndex)]
        return "https://$host/galleries/$mediaId/${pageNumber}t.${mapImageTypeToExt(ext)}"
    }

    /**
     * Builds resilient thumbnail candidates:
     * 1. Exact path across all active [THUMB_CDN_HOSTS]
     * 2. Fallback extensions (`.webp`, `.jpg`, `.png`) on primary shards in case metadata
     *    or HTML disagrees with actual CDN file extension
     */
    @JvmStatic
    fun buildThumbCandidates(primaryUrl: String): List<String> {
        val normalized = resolveMediaOrAbsoluteUrl(primaryUrl, isThumb = true)
        val urls = LinkedHashSet<String>()
        if (normalized.isNotBlank()) {
            urls.add(normalized)
            val afterScheme = normalized.removePrefix("https://").removePrefix("http://")
            val slashIdx = afterScheme.indexOf('/')
            if (slashIdx > 0) {
                val host = afterScheme.substring(0, slashIdx)
                val path = afterScheme.substring(slashIdx)
                if (host.endsWith(".nhentai.net") && host.startsWith("t")) {
                    for (altHost in THUMB_CDN_HOSTS) {
                        urls.add("https://$altHost$path")
                    }
                    // Add smart extension fallback after trying all shards with primary extension
                    val cleanPath = path.substringBefore('?')
                    val dotIdx = cleanPath.lastIndexOf('.')
                    if (dotIdx > cleanPath.lastIndexOf('/')) {
                        val basePath = cleanPath.substring(0, dotIdx)
                        val curExt = cleanPath.substring(dotIdx + 1).lowercase(Locale.ROOT)
                        val fallbackExts = listOf("webp", "jpg", "png").filter { it != curExt }
                        for (ext in fallbackExts) {
                            urls.add("https://${THUMB_CDN_HOSTS[0]}$basePath.$ext")
                            if (THUMB_CDN_HOSTS.size > 1) {
                                urls.add("https://${THUMB_CDN_HOSTS[1]}$basePath.$ext")
                            }
                        }
                    }
                }
            }
        }
        return urls.toList()
    }

    /**
     * Resolves nhentai comment poster avatar URLs (`avatars/<id>.png`) across active `i*.nhentai.net` shards.
     */
    @JvmStatic
    fun buildAvatarCandidates(avatarUrl: String): List<String> {
        val trimmed = avatarUrl.trim()
        if (trimmed.isEmpty()) return emptyList()
        val normalized = resolveMediaOrAbsoluteUrl(trimmed, isThumb = false)
        val urls = LinkedHashSet<String>()
        urls.add(normalized)
        val afterScheme = normalized.removePrefix("https://").removePrefix("http://")
        val slashIdx = afterScheme.indexOf('/')
        if (slashIdx > 0) {
            val host = afterScheme.substring(0, slashIdx)
            val path = afterScheme.substring(slashIdx)
            if (host.endsWith(".nhentai.net")) {
                for (altHost in IMAGE_CDN_HOSTS) {
                    urls.add("https://$altHost$path")
                }
            }
        }
        return urls.toList()
    }

    @JvmStatic
    fun isCloudflareChallenge(statusCode: Int, cfMitigatedHeader: String?, bodySnippet: String?): Boolean {
        if (cfMitigatedHeader?.equals("challenge", ignoreCase = true) == true) return true
        val lower = bodySnippet.orEmpty().lowercase(Locale.ROOT)
        if (statusCode == 403 || statusCode == 503) {
            if (lower.contains("just a moment") ||
                lower.contains("cf-turnstile") ||
                lower.contains("challenge-platform") ||
                lower.contains("cf-browser-verification") ||
                lower.contains("checking your browser") ||
                lower.contains("attention required! | cloudflare") ||
                lower.contains("cloudflare")
            ) {
                return true
            }
            if (lower.contains("<html") || lower.contains("<!doctype html")) {
                return true
            }
        }
        return false
    }

    @JvmStatic
    fun parseGalleryListJson(jsonStr: String, requestedPage: Int): NhentaiListResult {
        val trimmed = jsonStr.trimStart()
        val resultArr: JSONArray
        val numPagesRaw: Int
        val perPageRaw: Int
        val currentPageRaw: Int
        if (trimmed.startsWith("[")) {
            resultArr = JSON.parseArray(trimmed) ?: JSONArray()
            numPagesRaw = if (resultArr.isEmpty()) 0 else 1
            perPageRaw = resultArr.size.coerceAtLeast(25)
            currentPageRaw = 1
        } else {
            val root = JSON.parseObject(trimmed) ?: JSONObject()
            resultArr = root.getJSONArray("result") ?: JSONArray()
            numPagesRaw = root.getIntValue("num_pages").let {
                if (it > 0) it else root.getIntValue("total_pages")
            }
            perPageRaw = root.getIntValue("per_page")
            currentPageRaw = root.getIntValue("page")
        }

        val galleries = ArrayList<NhentaiGallerySummary>(resultArr.size)
        for (i in 0 until resultArr.size) {
            val obj = resultArr.getJSONObject(i) ?: continue
            parseGallerySummaryObject(obj)?.let { galleries.add(it) }
        }
        val numPages = if (numPagesRaw > 0) numPagesRaw else if (galleries.isEmpty()) 0 else requestedPage
        val perPage = if (perPageRaw > 0) perPageRaw else 25
        val currentPage = (if (currentPageRaw > 0) currentPageRaw else requestedPage).coerceAtLeast(1)
        return NhentaiListResult(
            galleries = galleries,
            currentPage = currentPage,
            totalPages = numPages.coerceAtLeast(currentPage.takeIf { galleries.isNotEmpty() } ?: 0),
            perPage = perPage
        )
    }

    @JvmStatic
    fun parseGalleryDetailJson(jsonStr: String): NhentaiGalleryDetail {
        val obj = JSON.parseObject(jsonStr) ?: throw IllegalArgumentException("Invalid nhentai JSON")
        return parseGalleryDetailObject(obj)
    }

    @JvmStatic
    fun parseCommentsJson(jsonStr: String, requestedPage: Int = 1): NhentaiCommentsResult {
        val trimmed = jsonStr.trimStart()
        val arr: JSONArray
        var totalPages = 1
        var totalCount = 0
        var page = requestedPage.coerceAtLeast(1)
        if (trimmed.startsWith("[")) {
            arr = JSON.parseArray(trimmed) ?: JSONArray()
            totalCount = arr.size
        } else {
            val root = JSON.parseObject(trimmed) ?: JSONObject()
            arr = root.getJSONArray("result") ?: JSONArray()
            totalPages = root.getIntValue("num_pages").let {
                if (it > 0) it else root.getIntValue("total_pages").let { tp -> if (tp > 0) tp else 1 }
            }
            totalCount = root.getIntValue("total").let { if (it > 0) it else arr.size }
            page = root.getIntValue("page").let { if (it > 0) it else requestedPage }.coerceAtLeast(1)
        }
        val comments = parseCommentArray(arr)
        return NhentaiCommentsResult(
            comments = comments,
            currentPage = page,
            totalPages = totalPages.coerceAtLeast(page.takeIf { comments.isNotEmpty() } ?: 1),
            totalCount = totalCount.coerceAtLeast(comments.size)
        )
    }

    @JvmStatic
    fun parseGalleryListHtml(html: String, requestedPage: Int): NhentaiListResult {
        val doc = Jsoup.parse(html, BASE_URL)
        val elements = doc.select("div.gallery")
        val galleries = ArrayList<NhentaiGallerySummary>(elements.size)
        val seenIds = HashSet<Long>()

        for (el in elements) {
            val link = el.selectFirst("a.cover") ?: continue
            val href = link.attr("href")
            val id = extractDirectGalleryId(href) ?: continue
            if (!seenIds.add(id)) continue

            val caption = el.selectFirst("div.caption")?.text()?.trim().orEmpty()
            val img = link.selectFirst("img")
            val rawThumb = img?.attr("data-src")?.takeIf { it.isNotBlank() }
                ?: img?.attr("src").orEmpty()
            val thumbUrl = resolveMediaOrAbsoluteUrl(rawThumb, isThumb = true)
            val mediaId = extractMediaIdFromUrl(thumbUrl)

            val dataTags = el.attr("data-tags").split(' ').filter { it.isNotBlank() }.toSet()
            val lang = extractLanguageCodeFromTagIds(dataTags) ?: inferLanguageFromTitle(caption)

            galleries.add(
                NhentaiGallerySummary(
                    id = id,
                    mediaId = mediaId,
                    title = caption.ifBlank { "#$id" },
                    thumbUrl = thumbUrl,
                    languageCode = lang,
                    numPages = 0,
                    numFavorites = 0
                )
            )
        }

        var totalPages = if (galleries.isEmpty()) 0 else requestedPage
        val lastHref = doc.selectFirst("section.pagination a.last")?.attr("href").orEmpty()
        val pageMatch = Regex("page=(\\d+)").find(lastHref)
        if (pageMatch != null) {
            totalPages = pageMatch.groupValues[1].toIntOrNull()?.coerceAtLeast(totalPages) ?: totalPages
        } else if (doc.selectFirst("section.pagination a.next") != null) {
            totalPages = (requestedPage + 1).coerceAtLeast(totalPages)
        }

        return NhentaiListResult(
            galleries = galleries,
            currentPage = requestedPage.coerceAtLeast(1),
            totalPages = totalPages,
            perPage = 25
        )
    }

    @JvmStatic
    fun parseGalleryDetailHtml(html: String): NhentaiGalleryDetail? {
        val matcher = WINDOW_GALLERY_JSON_PARSE.matcher(html)
        if (matcher.find()) {
            val escaped = matcher.group(1) ?: return null
            val unescaped = unescapeJsUnicodeString(escaped)
            return parseGalleryDetailJson(unescaped)
        }
        return null
    }

    @JvmStatic
    fun serializeDetail(detail: NhentaiGalleryDetail): String {
        val root = JSONObject()
        root.put("id", detail.id)
        root.put("media_id", detail.mediaId)
        root.put("title_pretty", detail.titlePretty)
        root.put("title_english", detail.titleEnglish)
        root.put("title_japanese", detail.titleJapanese)
        root.put("cover_url", detail.coverUrl)
        root.put("thumb_url", detail.thumbUrl)
        root.put("num_favorites", detail.numFavorites)
        root.put("upload_date", detail.uploadDateEpochSec)
        root.put("comment_count", detail.commentCount)
        if (detail.languageCode != null) {
            root.put("language_code", detail.languageCode)
        }

        val pagesArr = JSONArray()
        for (p in detail.pages) {
            val po = JSONObject()
            po["n"] = p.pageNumber
            po["e"] = p.extension
            po["w"] = p.width
            po["h"] = p.height
            if (!p.directImageUrl.isNullOrBlank()) po["u"] = p.directImageUrl
            if (!p.directThumbUrl.isNullOrBlank()) po["tu"] = p.directThumbUrl
            pagesArr.add(po)
        }
        root["pages"] = pagesArr

        val tagsArr = JSONArray()
        for (t in detail.tags) {
            val to = JSONObject()
            to["id"] = t.id
            to["type"] = t.type
            to["name"] = t.name
            to["count"] = t.count
            if (t.description.isNotBlank()) to["desc"] = t.description
            tagsArr.add(to)
        }
        root["tags"] = tagsArr

        if (detail.comments.isNotEmpty()) {
            val commentsArr = JSONArray()
            for (c in detail.comments.take(50)) {
                val co = JSONObject()
                co["id"] = c.id
                co["gid"] = c.galleryId
                co["u"] = c.username
                co["a"] = c.avatarUrl
                co["d"] = c.postDateEpochSec
                co["b"] = c.body
                commentsArr.add(co)
            }
            root["comments"] = commentsArr
        }
        return root.toJSONString()
    }

    @JvmStatic
    fun deserializeDetail(jsonStr: String): NhentaiGalleryDetail {
        val root = JSON.parseObject(jsonStr) ?: throw IllegalArgumentException("Invalid serialized detail")
        val pagesArr = root.getJSONArray("pages") ?: JSONArray()
        val pages = ArrayList<NhentaiPageSpec>(pagesArr.size)
        for (i in 0 until pagesArr.size) {
            val po = pagesArr.getJSONObject(i) ?: continue
            pages.add(
                NhentaiPageSpec(
                    pageNumber = po.getIntValue("n").let { if (it > 0) it else i + 1 },
                    extension = po.getString("e")?.ifBlank { "jpg" } ?: "jpg",
                    width = po.getIntValue("w"),
                    height = po.getIntValue("h"),
                    directImageUrl = po.getString("u")?.takeIf { it.isNotBlank() },
                    directThumbUrl = po.getString("tu")?.takeIf { it.isNotBlank() }
                )
            )
        }
        val tagsArr = root.getJSONArray("tags") ?: JSONArray()
        val tags = ArrayList<NhentaiTag>(tagsArr.size)
        for (i in 0 until tagsArr.size) {
            val to = tagsArr.getJSONObject(i) ?: continue
            tags.add(
                NhentaiTag(
                    id = to.getLongValue("id"),
                    type = to.getString("type")?.ifBlank { "tag" } ?: "tag",
                    name = to.getString("name").orEmpty(),
                    count = to.getIntValue("count"),
                    description = to.getString("desc").orEmpty()
                )
            )
        }
        val commentsArr = root.getJSONArray("comments") ?: JSONArray()
        val comments = ArrayList<NhentaiComment>(commentsArr.size)
        for (i in 0 until commentsArr.size) {
            val co = commentsArr.getJSONObject(i) ?: continue
            val body = co.getString("b").orEmpty()
            if (body.isBlank()) continue
            comments.add(
                NhentaiComment(
                    id = co.getLongValue("id"),
                    galleryId = co.getLongValue("gid"),
                    username = co.getString("u")?.ifBlank { "Anonymous" } ?: "Anonymous",
                    avatarUrl = co.getString("a").orEmpty(),
                    postDateEpochSec = co.getLongValue("d"),
                    body = body
                )
            )
        }
        val commentCount = root.getIntValue("comment_count").coerceAtLeast(comments.size)
        return NhentaiGalleryDetail(
            id = root.getLongValue("id"),
            mediaId = root.getString("media_id").orEmpty(),
            titlePretty = root.getString("title_pretty").orEmpty(),
            titleEnglish = root.getString("title_english").orEmpty(),
            titleJapanese = root.getString("title_japanese").orEmpty(),
            coverUrl = root.getString("cover_url").orEmpty(),
            thumbUrl = root.getString("thumb_url").orEmpty(),
            pages = pages,
            tags = tags,
            numFavorites = root.getIntValue("num_favorites"),
            uploadDateEpochSec = root.getLongValue("upload_date"),
            languageCode = root.getString("language_code")?.takeIf { it.isNotBlank() },
            comments = comments,
            commentCount = commentCount
        )
    }

    private fun parseGallerySummaryObject(obj: JSONObject): NhentaiGallerySummary? {
        val id = obj.getLongValue("id")
        if (id <= 0L) return null
        val mediaId = obj.getString("media_id").orEmpty()

        val titleVal = obj["title"]
        val title = when (titleVal) {
            is JSONObject -> titleVal.getString("pretty").orEmpty()
                .ifBlank { titleVal.getString("english").orEmpty() }
                .ifBlank { titleVal.getString("japanese").orEmpty() }
            is String -> titleVal
            else -> ""
        }.ifBlank {
            // API v2 GalleryListItem uses top-level english_title & japanese_title
            obj.getString("english_title").orEmpty()
                .ifBlank { obj.getString("japanese_title").orEmpty() }
        }.ifBlank { "#$id" }

        // API v2 returns relative path e.g. "galleries/4445413/thumb.webp" in `thumbnail` (or object with `path`)
        val imagesObj = obj.getJSONObject("images")
        val thumbObj = imagesObj?.getJSONObject("thumbnail")
            ?: imagesObj?.getJSONObject("cover")
            ?: (obj["thumbnail"] as? JSONObject)
        val rawDirectThumb = (obj["thumbnail"] as? String)?.takeIf { it.isNotBlank() }
            ?: thumbObj?.getString("path")?.takeIf { it.isNotBlank() }
            ?: thumbObj?.getString("url")?.takeIf { it.isNotBlank() }
        val thumbUrl = if (!rawDirectThumb.isNullOrBlank()) {
            resolveMediaOrAbsoluteUrl(rawDirectThumb, isThumb = true)
        } else if (mediaId.isNotBlank()) {
            val ext = thumbObj?.getString("t")?.ifBlank { "j" } ?: "j"
            if (imagesObj?.getJSONObject("thumbnail") != null) {
                buildThumbUrl(mediaId, ext)
            } else {
                buildCoverUrl(mediaId, ext)
            }
        } else {
            ""
        }

        val tags = parseTags(obj.getJSONArray("tags"))
        val tagIds = parseTagIdStrings(obj.getJSONArray("tag_ids"))
        val lang = extractLanguageCode(tags)
            ?: extractLanguageCodeFromTagIds(tagIds)
            ?: inferLanguageFromTitle(title)
        val numPages = obj.getIntValue("num_pages").let {
            if (it > 0) it else (imagesObj?.getJSONArray("pages")?.size ?: 0)
        }
        val numFavorites = obj.getIntValue("num_favorites")

        return NhentaiGallerySummary(
            id = id,
            mediaId = mediaId,
            title = title,
            thumbUrl = thumbUrl,
            languageCode = lang,
            numPages = numPages,
            numFavorites = numFavorites
        )
    }

    private fun parseGalleryDetailObject(obj: JSONObject): NhentaiGalleryDetail {
        val id = obj.getLongValue("id")
        if (id <= 0L) throw IllegalArgumentException("Missing gallery id")
        val mediaId = obj.getString("media_id").orEmpty()
        val titleObj = obj.getJSONObject("title")
        val titlePretty = titleObj?.getString("pretty").orEmpty()
        val titleEnglish = titleObj?.getString("english").orEmpty()
            .ifBlank { obj.getString("english_title").orEmpty() }
        val titleJapanese = titleObj?.getString("japanese").orEmpty()
            .ifBlank { obj.getString("japanese_title").orEmpty() }

        // Support BOTH API v2 top-level `cover`/`thumbnail` ({path, width, height}) AND legacy `images.cover`/`images.thumbnail`
        val imagesObj = obj.getJSONObject("images")
        val coverObj = obj.getJSONObject("cover") ?: imagesObj?.getJSONObject("cover")
        val thumbObj = obj.getJSONObject("thumbnail") ?: imagesObj?.getJSONObject("thumbnail")
        val coverExt = coverObj?.getString("t")?.ifBlank { "j" }
            ?: extractExtFromPath(coverObj?.getString("path"))
            ?: "j"
        val thumbExt = thumbObj?.getString("t")?.ifBlank { coverExt }
            ?: extractExtFromPath(thumbObj?.getString("path"))
            ?: coverExt

        val coverRaw = coverObj?.getString("path")?.takeIf { it.isNotBlank() }
            ?: coverObj?.getString("url")?.takeIf { it.isNotBlank() }
        val thumbRaw = thumbObj?.getString("path")?.takeIf { it.isNotBlank() }
            ?: thumbObj?.getString("url")?.takeIf { it.isNotBlank() }
            ?: (obj["thumbnail"] as? String)?.takeIf { it.isNotBlank() }

        val coverUrl = coverRaw?.let { resolveMediaOrAbsoluteUrl(it, isThumb = true) }
            ?: if (mediaId.isNotBlank()) buildCoverUrl(mediaId, coverExt) else ""
        val thumbUrl = thumbRaw?.let { resolveMediaOrAbsoluteUrl(it, isThumb = true) }
            ?: if (mediaId.isNotBlank()) buildThumbUrl(mediaId, thumbExt) else coverUrl

        val pagesArr = obj.getJSONArray("pages") ?: imagesObj?.getJSONArray("pages") ?: JSONArray()
        val pages = ArrayList<NhentaiPageSpec>(pagesArr.size)
        for (i in 0 until pagesArr.size) {
            val po = pagesArr.getJSONObject(i) ?: continue
            val rawPath = (po.getString("url") ?: po.getString("path"))?.takeIf { it.isNotBlank() }
            val rawThumb = (po.getString("thumbnail_url") ?: po.getString("thumbnail"))?.takeIf { it.isNotBlank() }
            val extFromPath = extractExtFromPath(rawPath)
            val ext = mapImageTypeToExt(po.getString("t") ?: po.getString("type") ?: extFromPath ?: "j")
            val pageNum = po.getIntValue("number").let { if (it > 0) it else i + 1 }
            val directImg = rawPath?.let { resolveMediaOrAbsoluteUrl(it, isThumb = false) }
            val directThumb = rawThumb?.let { resolveMediaOrAbsoluteUrl(it, isThumb = true) }
            pages.add(
                NhentaiPageSpec(
                    pageNumber = pageNum,
                    extension = ext,
                    width = po.getIntValue("w").let { if (it > 0) it else po.getIntValue("width") },
                    height = po.getIntValue("h").let { if (it > 0) it else po.getIntValue("height") },
                    directImageUrl = directImg,
                    directThumbUrl = directThumb
                )
            )
        }

        val tags = parseTags(obj.getJSONArray("tags"))
        val lang = extractLanguageCode(tags)
            ?: inferLanguageFromTitle(titleEnglish.ifBlank { titlePretty })

        val comments = parseCommentArray(obj.getJSONArray("comments"))
        val commentCount = obj.getIntValue("comment_count").coerceAtLeast(comments.size)

        return NhentaiGalleryDetail(
            id = id,
            mediaId = mediaId,
            titlePretty = titlePretty,
            titleEnglish = titleEnglish,
            titleJapanese = titleJapanese,
            coverUrl = coverUrl,
            thumbUrl = thumbUrl,
            pages = pages,
            tags = tags,
            numFavorites = obj.getIntValue("num_favorites"),
            uploadDateEpochSec = obj.getLongValue("upload_date"),
            languageCode = lang,
            comments = comments,
            commentCount = commentCount
        )
    }

    private fun parseCommentArray(arr: JSONArray?): List<NhentaiComment> {
        if (arr == null) return emptyList()
        val list = ArrayList<NhentaiComment>(arr.size)
        for (i in 0 until arr.size) {
            val co = arr.getJSONObject(i) ?: continue
            val body = co.getString("body")?.trim().orEmpty()
            if (body.isEmpty()) continue
            val poster = co.getJSONObject("poster")
            val username = poster?.getString("username")?.trim()?.ifBlank { "Anonymous" } ?: "Anonymous"
            val rawAvatar = poster?.getString("avatar_url").orEmpty()
            val avatarUrl = if (rawAvatar.isNotBlank()) {
                resolveMediaOrAbsoluteUrl(rawAvatar, isThumb = false)
            } else {
                ""
            }
            list.add(
                NhentaiComment(
                    id = co.getLongValue("id"),
                    galleryId = co.getLongValue("gallery_id"),
                    username = username,
                    avatarUrl = avatarUrl,
                    postDateEpochSec = co.getLongValue("post_date"),
                    body = body
                )
            )
        }
        return list
    }

    private fun parseTags(arr: JSONArray?): List<NhentaiTag> {
        if (arr == null) return emptyList()
        val list = ArrayList<NhentaiTag>(arr.size)
        for (i in 0 until arr.size) {
            val to = arr.getJSONObject(i) ?: continue
            val name = to.getString("name")?.trim().orEmpty()
            if (name.isEmpty()) continue
            list.add(
                NhentaiTag(
                    id = to.getLongValue("id"),
                    type = to.getString("type")?.ifBlank { "tag" }?.lowercase(Locale.ROOT) ?: "tag",
                    name = name,
                    count = to.getIntValue("count"),
                    description = to.getString("description")?.trim().orEmpty()
                )
            )
        }
        return list
    }

    private fun parseTagIdStrings(arr: JSONArray?): Set<String> {
        if (arr == null || arr.isEmpty()) return emptySet()
        val set = HashSet<String>(arr.size)
        for (i in 0 until arr.size) {
            val v = arr.getString(i)?.trim()
            if (!v.isNullOrEmpty()) set.add(v)
        }
        return set
    }

    private fun extractLanguageCodeFromTagIds(tagIds: Set<String>): String? {
        return when {
            "29963" in tagIds -> "ZH"
            "12227" in tagIds -> "EN"
            "6346" in tagIds -> "JP"
            else -> null
        }
    }

    private fun extractLanguageCode(tags: List<NhentaiTag>): String? {
        for (t in tags) {
            if (t.type == "language") {
                return when (t.name.lowercase(Locale.ROOT)) {
                    "chinese" -> "ZH"
                    "english" -> "EN"
                    "japanese" -> "JP"
                    "korean" -> "KR"
                    "translated" -> continue
                    else -> t.name.take(2).uppercase(Locale.ROOT)
                }
            }
        }
        return null
    }

    private fun inferLanguageFromTitle(title: String): String? {
        val lower = title.lowercase(Locale.ROOT)
        return when {
            lower.contains("[chinese]") || lower.contains("中国翻訳") || lower.contains("汉化") || lower.contains("漢化") -> "ZH"
            lower.contains("[english]") -> "EN"
            else -> null
        }
    }

    private fun extractExtFromPath(path: String?): String? {
        val clean = path?.substringBefore('?')?.trim().orEmpty()
        val dotIdx = clean.lastIndexOf('.')
        if (dotIdx <= clean.lastIndexOf('/')) return null
        return clean.substring(dotIdx + 1).lowercase(Locale.ROOT).takeIf { it in setOf("jpg", "jpeg", "png", "gif", "webp") }
    }

    private fun extractMediaIdFromUrl(url: String): String {
        val m = MEDIA_ID_FROM_URL.matcher(url)
        return if (m.find()) m.group(1).orEmpty() else ""
    }

    private fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        return when {
            trimmed.startsWith("//") -> "https:$trimmed"
            trimmed.startsWith("/") -> "$BASE_URL$trimmed"
            else -> trimmed
        }
    }

    private fun resolveMediaOrAbsoluteUrl(raw: String, isThumb: Boolean): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) return trimmed
        if (trimmed.startsWith("//")) return "https:$trimmed"
        val host = if (isThumb) THUMB_CDN_HOSTS[0] else IMAGE_CDN_HOSTS[0]
        val cleanPath = trimmed.trimStart('/')
        return "https://$host/$cleanPath"
    }

    private fun unescapeJsUnicodeString(input: String): String {
        val sb = StringBuilder(input.length)
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (c == '\\' && i + 1 < input.length) {
                val next = input[i + 1]
                when (next) {
                    'u' -> {
                        if (i + 5 < input.length) {
                            val hex = input.substring(i + 2, i + 6)
                            val code = hex.toIntOrNull(16)
                            if (code != null) {
                                sb.append(code.toChar())
                                i += 6
                                continue
                            }
                        }
                        sb.append(c)
                        i++
                    }
                    '"' -> { sb.append('"'); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    '/' -> { sb.append('/'); i += 2 }
                    'n' -> { sb.append('\n'); i += 2 }
                    'r' -> { sb.append('\r'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    else -> { sb.append(next); i += 2 }
                }
            } else {
                sb.append(c)
                i++
            }
        }
        return sb.toString()
    }
}
