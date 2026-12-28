package com.dongpiandi.douyintv.ui

import com.dongpiandi.douyintv.model.ShortVideo
import java.text.Normalizer

internal data class SeriesTitle(
    val base: String,
    val display: String,
    val episode: Int?,
)

internal data class SeriesPlaylist(
    val title: String,
    val videos: List<ShortVideo>,
)

internal fun withDramaEpisodeLabel(video: ShortVideo, episode: Int): ShortVideo {
    if (SeriesPlaylistResolver.parseTitle(video.description).episode != null) return video
    val label = "第${episode}集"
    return video.copy(
        description = listOf(label, video.description)
            .filter { it.isNotBlank() }
            .joinToString(" "),
    )
}

internal object SeriesPlaylistResolver {
    private const val MIN_EXACT_KEY_LENGTH = 2
    private const val MIN_PREFIX_KEY_LENGTH = 4
    private const val MIN_COLLECTION_KEY_LENGTH = 3

    private val episodePatterns = listOf(
        Regex("第\\s*([0-9零〇一二两三四五六七八九十百]+)\\s*[集期话回讲节篇部章幕]"),
        Regex("(?<![a-z])(?:ep|episode)\\.?\\s*([0-9]{1,4})(?![0-9])"),
        Regex("(?<![a-z])e\\.?\\s*([0-9]{1,4})(?![0-9])"),
        Regex("^\\s*([0-9]{1,3})\\s*[.、](?![0-9])"),
        Regex("[（(【\\[]\\s*([0-9]{1,3})\\s*[）)】\\]]"),
        Regex("[（(【\\[]\\s*([上下])\\s*[）)】\\]]"),
        Regex("([上下])\\s*[集篇部]"),
        Regex("(?<![0-9])([0-9]{1,3})\\s*$"),
    )
    private val nonKeyChars = Regex("[^\\p{L}\\p{N}]")
    private val trailingSeparators = Regex("[\\s\\-—_|｜:：,，;；/\\\\]+$")
    private val leadingSeparators = Regex("^[\\s\\-—_|｜:：,，;；/\\\\]+")
    private val chineseDigits = mapOf(
        '零' to 0,
        '〇' to 0,
        '一' to 1,
        '二' to 2,
        '两' to 2,
        '三' to 3,
        '四' to 4,
        '五' to 5,
        '六' to 6,
        '七' to 7,
        '八' to 8,
        '九' to 9,
    )

    private data class Entry(
        val video: ShortVideo,
        val priority: Int,
        val age: Int,
        val title: SeriesTitle,
    )

    fun parseTitle(title: String): SeriesTitle {
        val prepared = Normalizer.normalize(title, Normalizer.Form.NFKC).lowercase()
        val withoutTags = prepared.substringBefore('#')
        val markers = episodePatterns
            .mapNotNull { pattern -> pattern.find(withoutTags) }
            .sortedBy { it.range.first }
            .fold(mutableListOf<MatchResult>()) { acc, match ->
                if (acc.none { it.range.overlaps(match.range) }) acc += match
                acc
            }
        val stripped = buildString {
            var cursor = 0
            markers.forEach { match ->
                append(withoutTags, cursor, match.range.first)
                cursor = match.range.last + 1
            }
            append(withoutTags, cursor, withoutTags.length)
        }
        return SeriesTitle(
            base = normalizeKey(stripped),
            display = displayTitle(stripped),
            episode = markers.firstOrNull()
                ?.groupValues
                ?.getOrNull(1)
                ?.let(::parseNumberToken),
        )
    }

    fun normalizeKey(text: String): String = nonKeyChars.replace(
        Normalizer.normalize(text.substringBefore('#'), Normalizer.Form.NFKC).lowercase(),
        "",
    )

    fun matchesCollectionName(collectionName: String, base: String): Boolean {
        val key = normalizeKey(collectionName)
        if (key.length < MIN_COLLECTION_KEY_LENGTH) return false
        if (base.length < MIN_COLLECTION_KEY_LENGTH) return false
        return key.contains(base) || base.contains(key)
    }

    fun resolve(
        current: ShortVideo,
        candidates: List<ShortVideo>,
        forced: List<ShortVideo> = emptyList(),
        candidatesNewestFirst: Boolean = true,
        forcedNewestFirst: Boolean = false,
    ): SeriesPlaylist? {
        val currentTitle = parseTitle(current.description)
        if (currentTitle.base.length < MIN_EXACT_KEY_LENGTH) return null

        val entries = linkedMapOf<String, Entry>()
        fun addAll(videos: List<ShortVideo>, priority: Int, newestFirst: Boolean) {
            videos.forEachIndexed { index, video ->
                entries.putIfAbsent(
                    video.id,
                    Entry(
                        video = video,
                        priority = priority,
                        age = if (newestFirst) videos.lastIndex - index else index,
                        title = parseTitle(video.description),
                    ),
                )
            }
        }
        addAll(forced, 0, forcedNewestFirst)
        addAll(candidates, 1, candidatesNewestFirst)
        addAll(listOf(current), 2, newestFirst = false)

        val all = entries.values.toList()
        val forcedIds = forced.mapTo(mutableSetOf()) { it.id }
        val exact = all.filter { it.title.base == currentTitle.base }
        val titleMatched = if (exact.size >= 2) {
            exact
        } else {
            all.filter { entry ->
                val other = entry.title.base
                (currentTitle.base.startsWith(other) || other.startsWith(currentTitle.base)) &&
                    minOf(currentTitle.base.length, other.length) >= MIN_PREFIX_KEY_LENGTH
            }
        }
        val matched = all.filter { entry ->
            entry.video.id in forcedIds || entry in titleMatched
        }
        if (matched.size < 2) return null

        val sorted = matched.sortedWith(
            compareBy<Entry> { it.title.episode ?: Int.MAX_VALUE }
                .thenBy { it.priority }
                .thenBy { it.age },
        )
        val title = currentTitle.display.ifBlank {
            current.description.trim().ifBlank { "合集" }
        }
        return SeriesPlaylist(title = title, videos = sorted.map { it.video })
    }

    private fun IntRange.overlaps(other: IntRange): Boolean =
        first <= other.last && other.first <= last

    private fun displayTitle(stripped: String): String = stripped
        .replace(trailingSeparators, "")
        .replace(leadingSeparators, "")
        .trim()

    private fun parseNumberToken(token: String): Int? {
        token.toIntOrNull()?.let { return it }
        if (token.isEmpty()) return null
        var result = 0
        var section = 0
        var seen = false
        for (char in token) {
            val digit = chineseDigits[char]
            when {
                digit != null -> {
                    section = section * 10 + digit
                    seen = true
                }

                char == '十' -> {
                    result += (if (section == 0) 1 else section) * 10
                    section = 0
                    seen = true
                }

                char == '百' -> {
                    result += (if (section == 0) 1 else section) * 100
                    section = 0
                    seen = true
                }

                char == '上' -> {
                    result = 1
                    seen = true
                }

                char == '下' -> {
                    result = 2
                    seen = true
                }

                else -> return null
            }
        }
        return if (seen) result + section else null
    }
}
