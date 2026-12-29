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

    private fun decode(value: String): SeriesInfoDto = json.decodeFromString(value)
}
