package com.dongpiandi.douyintv.ui

import com.dongpiandi.douyintv.model.ShortVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SeriesPlaylistResolverTest {
    @Test
    fun parsesChineseEpisodeMarkers() {
        assertEquals(12, SeriesPlaylistResolver.parseTitle("斗罗大陆 第12集").episode)
        assertEquals(3, SeriesPlaylistResolver.parseTitle("XX 第3期").episode)
        assertEquals(12, SeriesPlaylistResolver.parseTitle("XX 第十二集").episode)
        assertEquals(108, SeriesPlaylistResolver.parseTitle("XX 第一百零八集").episode)
        assertEquals(20, SeriesPlaylistResolver.parseTitle("XX 第二十集").episode)
        assertEquals(2, SeriesPlaylistResolver.parseTitle("XX 第二回").episode)
    }

    @Test
    fun parsesEnglishAndNumericEpisodeMarkers() {
        assertEquals(7, SeriesPlaylistResolver.parseTitle("Story EP07").episode)
        assertEquals(7, SeriesPlaylistResolver.parseTitle("Story ep.7").episode)
        assertEquals(7, SeriesPlaylistResolver.parseTitle("Story E7").episode)
        assertEquals(5, SeriesPlaylistResolver.parseTitle("05. 标题").episode)
        assertEquals(9, SeriesPlaylistResolver.parseTitle("标题（9）").episode)
        assertEquals(4, SeriesPlaylistResolver.parseTitle("标题 4").episode)
    }

    @Test
    fun parsesPartMarkers() {
        assertEquals(1, SeriesPlaylistResolver.parseTitle("XX（上）").episode)
        assertEquals(2, SeriesPlaylistResolver.parseTitle("XX(下)").episode)
        assertEquals(1, SeriesPlaylistResolver.parseTitle("XX 上集").episode)
        assertEquals(2, SeriesPlaylistResolver.parseTitle("XX 下集").episode)
    }

    @Test
    fun stripsMarkersAndTagsFromBase() {
        val parsed = SeriesPlaylistResolver.parseTitle("斗罗大陆 第12集 #国漫 #动画")
        assertEquals("斗罗大陆", parsed.base)
        assertEquals("斗罗大陆", parsed.display)
        assertEquals(12, parsed.episode)
    }

    @Test
    fun extractsQuotedDramaTitleFromLongCaption() {
        val parsed = SeriesPlaylistResolver.parseTitle(
            "《偏偏是我的老师》-相亲竟然遇见高中老师，这也太社死了！ #ai #爱情 #甜剧",
        )

        assertEquals("偏偏是我的老师", parsed.base)
        assertEquals("偏偏是我的老师", parsed.display)
        assertNull(parsed.episode)
    }

    @Test
    fun keepsQuotedDramaSeasonsDistinct() {
        val firstSeason = SeriesPlaylistResolver.parseTitle("《孟德爱情故事》第一季 第18集")
        val secondSeason = SeriesPlaylistResolver.parseTitle("《孟德爱情故事》第二季 第1集")

        assertEquals("孟德爱情故事第1季", firstSeason.base)
        assertEquals("孟德爱情故事 第1季", firstSeason.display)
        assertEquals(18, firstSeason.episode)
        assertEquals("孟德爱情故事第2季", secondSeason.base)
        assertEquals("孟德爱情故事 第2季", secondSeason.display)
        assertEquals(1, secondSeason.episode)
    }

    @Test
    fun groupsUncollectedDramaVideosByQuotedTitle() {
        val current = video(
            "current",
            "《偏偏是我的老师》-相亲竟然遇见高中老师，这也太社死了！ #ai #爱情 #甜剧",
        )
        val candidates = listOf(
            video("ep3", "《偏偏是我的老师》第3集：误会终于解开了 #ai短剧"),
            video("ep2", "偏偏是我的老师 第2集"),
            video("ep1", "《偏偏是我的老师》第1集：相亲对象是高中老师 #ai短剧"),
            current,
            video("other", "《今天吃什么》-探店日记 #美食"),
        )

        val playlist = SeriesPlaylistResolver.resolve(
            current = current,
            candidates = candidates,
        )

        assertEquals(
            listOf("current", "ep1", "ep2", "ep3"),
            playlist?.videos?.map(ShortVideo::id),
        )
        assertEquals("偏偏是我的老师", playlist?.title)
    }

    @Test
    fun keepsNonEpisodeDigitsInsideTitle() {
        val parsed = SeriesPlaylistResolver.parseTitle("2024年度回顾")
        assertEquals("2024年度回顾", parsed.base)
        assertNull(parsed.episode)
    }

    @Test
    fun ordersEpisodesAscendingFromFirstEpisode() {
        val videos = listOf(
            video("ep5", "斗罗大陆 第5集"),
            video("ep3", "斗罗大陆 第3集"),
            video("ep1", "斗罗大陆 第1集"),
            video("other", " unrelated 视频"),
            video("ep2", "斗罗大陆 第2集"),
        )

        val playlist = SeriesPlaylistResolver.resolve(
            current = videos.first(),
            candidates = videos,
        )

        assertEquals(
            listOf("ep1", "ep2", "ep3", "ep5"),
            playlist?.videos?.map(ShortVideo::id),
        )
        assertEquals("斗罗大陆", playlist?.title)
    }

    @Test
    fun ordersByPublishTimeWhenEpisodeMissing() {
        val videos = listOf(
            video("new", "合集名 #新剧情"),
            video("old", "合集名 #旧剧情"),
        )

        val playlist = SeriesPlaylistResolver.resolve(
            current = videos.first(),
            candidates = videos,
        )

        assertEquals(listOf("old", "new"), playlist?.videos?.map(ShortVideo::id))
    }

    @Test
    fun includesCurrentVideoEvenWhenMissingFromCandidates() {
        val current = video("current", "故事 第2集")
        val candidates = listOf(video("ep1", "故事 第1集"), video("ep3", "故事 第3集"))

        val playlist = SeriesPlaylistResolver.resolve(
            current = current,
            candidates = candidates,
        )

        assertEquals(
            listOf("ep1", "current", "ep3"),
            playlist?.videos?.map(ShortVideo::id),
        )
    }

    @Test
    fun forcedCollectionVideosAlwaysJoinPlaylist() {
        val current = video("current", "故事 第2集")
        val candidates = listOf(video("ep1", "故事 第1集"))
        val forced = listOf(video("extra", "番外篇"))

        val playlist = SeriesPlaylistResolver.resolve(
            current = current,
            candidates = candidates,
            forced = forced,
        )

        assertEquals(
            listOf("ep1", "current", "extra"),
            playlist?.videos?.map(ShortVideo::id),
        )
    }

    @Test
    fun returnsNullWhenNoSiblingMatches() {
        val current = video("current", "旅行日记")
        val candidates = listOf(video("a", "美食探店"), video("b", "游戏实况"))

        assertNull(
            SeriesPlaylistResolver.resolve(
                current = current,
                candidates = candidates,
            ),
        )
    }

    @Test
    fun returnsNullWhenCurrentTitleTooShort() {
        val current = video("current", "第1集")
        val candidates = listOf(video("a", "第2集"), video("b", "第3集"))

        assertNull(
            SeriesPlaylistResolver.resolve(
                current = current,
                candidates = candidates,
            ),
        )
    }

    @Test
    fun matchesCollectionNameAgainstSeriesBase() {
        assertTrue(SeriesPlaylistResolver.matchesCollectionName("斗罗大陆合集", "斗罗大陆"))
        assertTrue(SeriesPlaylistResolver.matchesCollectionName("斗罗大陆", "斗罗大陆合集"))
        assertTrue(!SeriesPlaylistResolver.matchesCollectionName("美食", "斗罗大陆"))
    }

    private fun video(id: String, description: String) = ShortVideo(
        id = id,
        description = description,
        authorName = "author",
        authorSecUid = "sec",
        authorAvatarUrl = null,
        playUrls = listOf("https://example.com/$id.mp4"),
        coverUrl = null,
        durationMs = 1_000L,
        likeCount = 0,
        commentCount = 0,
    )
}
