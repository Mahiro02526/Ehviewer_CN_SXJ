package com.hippo.ehviewer.enhancements.source.nhentai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NhentaiApiV2AndTagTranslatorTest {

    @Test
    fun parseGalleryListJson_apiV2RelativeWebpThumbFavoritesAndTagIds() {
        val v2Json = """
            {
              "result": [
                {
                  "id": 711112,
                  "media_id": "4445413",
                  "english_title": "Sample Chinese Full Color [Chinese]",
                  "japanese_title": "サンプル",
                  "thumbnail": "galleries/4445413/thumb.webp",
                  "num_pages": 33,
                  "num_favorites": 24827,
                  "tag_ids": [29963, 33172, 2937]
                }
              ],
              "num_pages": 500,
              "per_page": 25
            }
        """.trimIndent()

        val result = NhentaiParser.parseGalleryListJson(v2Json, requestedPage = 1)
        assertEquals(1, result.galleries.size)
        assertEquals(500, result.totalPages)
        val item = result.galleries[0]
        assertEquals(711112L, item.id)
        assertEquals("Sample Chinese Full Color [Chinese]", item.title)
        assertEquals("https://t2.nhentai.net/galleries/4445413/thumb.webp", item.thumbUrl)
        assertEquals("ZH", item.languageCode)
        assertEquals(33, item.numPages)
        assertEquals(24827, item.numFavorites)
    }

    @Test
    fun buildThumbCandidates_includesAllShardsAndExtensionFallbacks() {
        val candidates = NhentaiParser.buildThumbCandidates("galleries/4445413/thumb.webp")
        assertEquals("https://t2.nhentai.net/galleries/4445413/thumb.webp", candidates[0])
        assertTrue(candidates.contains("https://t3.nhentai.net/galleries/4445413/thumb.webp"))
        assertTrue(candidates.contains("https://t4.nhentai.net/galleries/4445413/thumb.webp"))
        // Extension fallbacks appear after primary extension shards
        assertTrue(candidates.contains("https://t2.nhentai.net/galleries/4445413/thumb.jpg"))
        assertTrue(candidates.contains("https://t2.nhentai.net/galleries/4445413/thumb.png"))
        assertTrue(
            candidates.indexOf("https://t4.nhentai.net/galleries/4445413/thumb.webp") <
                candidates.indexOf("https://t2.nhentai.net/galleries/4445413/thumb.jpg")
        )
    }

    @Test
    fun buildAvatarCandidates_routesToImageCdnHosts() {
        val candidates = NhentaiParser.buildAvatarCandidates("avatars/6136761.png?_=abc")
        assertEquals("https://i2.nhentai.net/avatars/6136761.png?_=abc", candidates[0])
        assertTrue(candidates.contains("https://i4.nhentai.net/avatars/6136761.png?_=abc"))
    }

    @Test
    fun parseGalleryDetailJson_apiV2WithCommentsTagsAndWebpPagesRoundTrips() {
        val detailJson = """
            {
              "id": 450767,
              "media_id": "2523394",
              "title": {
                "english": "Becoming an Adult [Chinese]",
                "japanese": "大人になる夏",
                "pretty": "Becoming an Adult"
              },
              "cover": {"path": "galleries/2523394/cover.webp", "width": 350, "height": 500},
              "thumbnail": {"path": "galleries/2523394/thumb.webp", "width": 250, "height": 350},
              "upload_date": 1681509240,
              "num_favorites": 29839,
              "comment_count": 72,
              "tags": [
                {"id": 2937, "type": "tag", "name": "big breasts", "count": 255505, "description": "Large breasts."},
                {"id": 29963, "type": "language", "name": "chinese", "count": 120000}
              ],
              "pages": [
                {"number": 1, "path": "galleries/2523394/1.webp", "width": 1280, "height": 1800, "thumbnail": "galleries/2523394/1t.webp"}
              ],
              "comments": [
                {
                  "id": 4721054,
                  "gallery_id": 450767,
                  "poster": {"id": 6136761, "username": "hissss", "avatar_url": "avatars/6136761.png"},
                  "post_date": 1795931269,
                  "body": "Great story!"
                }
              ]
            }
        """.trimIndent()

        val detail = NhentaiParser.parseGalleryDetailJson(detailJson)
        assertEquals("https://t2.nhentai.net/galleries/2523394/cover.webp", detail.coverUrl)
        assertEquals("https://t2.nhentai.net/galleries/2523394/thumb.webp", detail.thumbUrl)
        assertEquals("webp", detail.pages[0].extension)
        assertEquals("https://i2.nhentai.net/galleries/2523394/1.webp", detail.pages[0].directImageUrl)
        assertEquals("Large breasts.", detail.tags[0].description)
        assertEquals(72, detail.commentCount)
        assertEquals(1, detail.comments.size)
        assertEquals("hissss", detail.comments[0].username)
        assertEquals("https://i2.nhentai.net/avatars/6136761.png", detail.comments[0].avatarUrl)

        val roundTripped = NhentaiParser.deserializeDetail(NhentaiParser.serializeDetail(detail))
        assertEquals(detail.commentCount, roundTripped.commentCount)
        assertEquals(detail.comments, roundTripped.comments)
        assertEquals(detail.tags[0].description, roundTripped.tags[0].description)
    }

    @Test
    fun composeSearchQuery_combinesMetricFiltersWithoutDuplication() {
        assertEquals("*", NhentaiParser.composeSearchQuery("", NhentaiSort.POPULAR_MONTH))
        assertEquals("favorites:>=1000", NhentaiParser.composeSearchQuery("", NhentaiSort.MOST_FAVORITED))
        assertEquals("language:chinese favorites:>=5000", NhentaiParser.composeSearchQuery("language:chinese", NhentaiSort.HALL_OF_FAME))
        // Do not duplicate if user already specified favorites:
        assertEquals("language:chinese favorites:>200", NhentaiParser.composeSearchQuery("language:chinese favorites:>200", NhentaiSort.MOST_FAVORITED))
        assertEquals("language:chinese pages:>=50", NhentaiParser.composeSearchQuery("language:chinese", NhentaiSort.LONG_READS))
    }

    @Test
    fun tagTranslator_resolvesBuiltInEhWikiAndLiveDbFallback() {
        assertEquals("巨乳", NhentaiTagTranslator.translateTag("tag", "big breasts"))
        assertEquals("中文", NhentaiTagTranslator.translateTag("language", "chinese"))
        assertEquals("同人志", NhentaiTagTranslator.translateTag("category", "doujinshi"))
        assertEquals("蔚蓝档案", NhentaiTagTranslator.translateTag("parody", "blue archive"))
        assertEquals("原作 · Parody", NhentaiTagTranslator.formatNamespaceHeader("parody"))

        // Live EhTagDatabase lookup probes f:/m:/x:/o: for nhentai flat "tag" namespace
        val mockDb: (String) -> String? = { key ->
            when (key) {
                "f:custom rare tag" -> "自定义稀有女性标签"
                "c:hakurei reimu" -> "博丽灵梦"
                else -> null
            }
        }
        assertEquals("自定义稀有女性标签", NhentaiTagTranslator.translateTag("tag", "custom rare tag", mockDb))
        assertEquals("博丽灵梦", NhentaiTagTranslator.translateTag("character", "hakurei reimu", mockDb))
        assertNull(NhentaiTagTranslator.translateTag("artist", "unknown artist xyz", mockDb))

        val chipLabel = NhentaiTagTranslator.formatChipLabel(
            NhentaiTag(2937L, "tag", "big breasts", 255505),
            "巨乳"
        )
        assertEquals("巨乳 · big breasts (255k)", chipLabel)
    }
}
