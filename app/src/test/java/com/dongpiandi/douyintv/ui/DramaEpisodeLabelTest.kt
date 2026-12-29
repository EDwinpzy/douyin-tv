package com.dongpiandi.douyintv.ui

import com.dongpiandi.douyintv.model.ShortVideo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DramaEpisodeLabelTest {
    @Test
    fun prefixesEpisodeNumberWhenDescriptionOnlyHasDramaName() {
        val labeled = withDramaEpisodeLabel(video("乡野判官"), 3)

        assertEquals("第3集 乡野判官", labeled.description)
    }

    @Test
    fun prefixesEpisodeNumberWhenDescriptionIsBlank() {
        val labeled = withDramaEpisodeLabel(video(""), 1)

        assertEquals("第1集", labeled.description)
    }

    @Test
    fun keepsDescriptionThatAlreadyHasEpisodeMarker() {
        val original = video("乡野判官 第12集")

        assertEquals(original, withDramaEpisodeLabel(original, 3))
    }

    @Test
    fun formatsEpisodeAndSeasonBadgesForDramaInfoCard() {
        assertEquals(
            "第7集",
            formatDramaEpisodeBadge(video("我只是想安静的修学分", episodeNumber = 7)),
        )
        assertEquals(
            "第1-5集/共5集",
            formatDramaEpisodeBadge(video("自制美剧《SecretCrush》1-5合集纯享版 #ai短剧")),
        )
        assertEquals(
            "第1-4集/共4集",
            formatDramaEpisodeBadge(video("《一碗泡面卖到古代》EP1-EP4合集")),
        )
        assertEquals(
            "第1-5集/共5集",
            formatDramaEpisodeBadge(video("渡灵1-5超长版 #即梦AI创作者成长计划")),
        )
        assertEquals(
            "第1集",
            formatDramaEpisodeBadge(video("01丨我的龙蛋为什么孵了两年还没出来啊！")),
        )
        assertEquals(
            "第1季 · 第18集",
            formatDramaEpisodeBadge(video("《孟德爱情故事》第一季 第十八集 #ai")),
        )
        assertEquals(
            "第2季 · 第15集",
            formatDramaEpisodeBadge(video("我在H国开KTV-第二季15")),
        )
        assertEquals(
            "第2季 · 第3集",
            formatDramaEpisodeBadge(video("都市异闻 S2E03")),
        )
        assertEquals(
            "第2季 · 第18集",
            formatDramaEpisodeBadge(
                video("《孟德爱情故事》第二季", episodeTitlePrefix = "第18集"),
            ),
        )
        assertEquals(
            "第5集",
            formatDramaEpisodeBadge(video("原创先导片", episodeTitlePrefix = "第5集")),
        )
        assertEquals(
            "第26集",
            formatDramaEpisodeBadge(
                video("《恰巧告诉你》8-24 精致蹲坑版", episodeTitlePrefix = "第26集"),
            ),
        )
        assertEquals(
            "共60集",
            formatDramaEpisodeBadge(video("原创先导片", totalEpisodes = 60)),
        )
        assertEquals(
            "第7集/共60集",
            formatDramaEpisodeBadge(
                video("我只是想安静的修学分", episodeNumber = 7, totalEpisodes = 60),
            ),
        )
        assertEquals(
            "第1-6集/共9集",
            formatDramaEpisodeBadge(
                video("《姐在冷宫做女王》1-6集纯享版 #ai创作浪潮计划", totalEpisodes = 9),
            ),
        )
        assertEquals(
            "第2季 · 第18集/共60集",
            formatDramaEpisodeBadge(
                video(
                    "《孟德爱情故事》第二季",
                    episodeTitlePrefix = "第18集",
                    totalEpisodes = 60,
                ),
            ),
        )
        assertEquals(
            "第1季/共60集",
            formatDramaEpisodeBadge(video("《孟德爱情故事》第一季", totalEpisodes = 60)),
        )
        assertEquals(
            "第18集/共60集",
            formatDramaEpisodeBadge(video("孟德爱情故事 第18集 共60集")),
        )
        assertEquals(
            "共60集",
            formatDramaEpisodeBadge(video("孟德爱情故事 60集全")),
        )
        assertEquals(
            "第26集",
            formatDramaEpisodeBadge(
                video("《恰巧告诉你》8-24合集", episodeTitlePrefix = "第26集"),
            ),
        )
        assertNull(formatDramaEpisodeBadge(video("奶爸计划 1.0 #即梦ai创作者成长计划")))
        assertNull(formatDramaEpisodeBadge(video("原创先导片", episodeTitlePrefix = "第0集")))
        assertNull(formatDramaEpisodeBadge(video("原创先导片")))
    }

    @Test
    fun acceptsDramaFeedItemsWithAtLeastTenEpisodes() {
        assertTrue(
            SeriesPlaylistResolver.hasAtLeastEpisodes(
                video("十集短剧", totalEpisodes = 10),
                MIN_DRAMA_FEED_EPISODES,
            ),
        )
        assertTrue(
            SeriesPlaylistResolver.hasAtLeastEpisodes(
                video("孟德爱情故事 共60集"),
                MIN_DRAMA_FEED_EPISODES,
            ),
        )
        assertTrue(
            SeriesPlaylistResolver.hasAtLeastEpisodes(
                video("孟德爱情故事 60集全"),
                MIN_DRAMA_FEED_EPISODES,
            ),
        )
        assertTrue(
            SeriesPlaylistResolver.hasAtLeastEpisodes(
                video("孟德爱情故事 EP8-EP12"),
                MIN_DRAMA_FEED_EPISODES,
            ),
        )
    }

    @Test
    fun rejectsDramaFeedItemsWithFewerThanTenOrUnknownEpisodes() {
        assertFalse(
            SeriesPlaylistResolver.hasAtLeastEpisodes(
                video("九集短剧", totalEpisodes = 9),
                MIN_DRAMA_FEED_EPISODES,
            ),
        )
        assertFalse(
            SeriesPlaylistResolver.hasAtLeastEpisodes(
                video("《姐在冷宫做女王》1-6集纯享版 #ai创作浪潮计划"),
                MIN_DRAMA_FEED_EPISODES,
            ),
        )
        assertFalse(
            SeriesPlaylistResolver.hasAtLeastEpisodes(
                video("原创先导片"),
                MIN_DRAMA_FEED_EPISODES,
            ),
        )
    }

    private fun video(
        description: String,
        episodeNumber: Int = 0,
        totalEpisodes: Int = 0,
        episodeTitlePrefix: String = "",
    ) = ShortVideo(
        id = "v1",
        description = description,
        authorName = "酷匠剧场",
        authorSecUid = "sec",
        authorAvatarUrl = null,
        playUrls = listOf("https://example.com/v1.mp4"),
        coverUrl = null,
        durationMs = 60_000L,
        likeCount = 0L,
        commentCount = 0L,
        episodeNumber = episodeNumber,
        totalEpisodes = totalEpisodes,
        episodeTitlePrefix = episodeTitlePrefix,
    )
}
