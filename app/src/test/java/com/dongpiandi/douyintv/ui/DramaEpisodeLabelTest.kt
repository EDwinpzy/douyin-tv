package com.dongpiandi.douyintv.ui

import com.dongpiandi.douyintv.model.ShortVideo
import org.junit.Assert.assertEquals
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

    private fun video(description: String) = ShortVideo(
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
    )
}
