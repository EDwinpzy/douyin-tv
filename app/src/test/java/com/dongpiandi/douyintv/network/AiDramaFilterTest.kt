package com.dongpiandi.douyintv.network

import kotlinx.serialization.json.Json
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AiDramaFilterTest {
    private val json = Json

    @Test
    fun acceptsExplicitAiFlags() {
        assertTrue(decode("""{"series_icp":{"is_ai":1}}""").isAiDrama(json))
        assertTrue(
            SeriesInfoDto(extra = """{"series_icp":{"1128":{"is_ai":1}}}""")
                .isAiDrama(json),
        )
    }

    @Test
    fun rejectsUnclassifiedAndExplicitNonAiDramas() {
        assertFalse(SeriesInfoDto(series_name = "AI短剧").isAiDrama(json))
        assertFalse(decode("""{"series_icp":{"is_ai":0}}""").isAiDrama(json))
        assertFalse(SeriesInfoDto(extra = "{").isAiDrama(json))
    }

    @Test
    fun filtersJingxuanTheaterItemsToAiDramasOnly() {
        val aiHashtag = AwemeDto(
            desc = "自制美剧《SecretCrush》 #即梦AI创作者成长计划 #ai短剧",
            text_extra = listOf(TextExtraDto(hashtag_name = "ai短剧")),
        )
        val aiFlag = AwemeDto(desc = "普通标题", is_aigc_media = true)
        val musicCover = AwemeDto(desc = "初听少年时 #AI翻唱 #串烧MV")
        val nonAi = AwemeDto(desc = "普通剧情短片")

        assertTrue(aiHashtag.isAiDramaCandidate(json))
        assertTrue(aiFlag.isAiDramaCandidate(json))
        assertFalse(musicCover.isAiDramaCandidate(json))
        assertFalse(nonAi.isAiDramaCandidate(json))
    }

    private fun decode(value: String): SeriesInfoDto = json.decodeFromString(value)
}
