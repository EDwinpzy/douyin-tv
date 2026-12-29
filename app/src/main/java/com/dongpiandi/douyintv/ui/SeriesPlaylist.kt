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

internal const val MIN_DRAMA_FEED_EPISODES = 10

internal fun withDramaEpisodeLabel(video: ShortVideo, episode: Int): ShortVideo {
    if (SeriesPlaylistResolver.parseTitle(video.description).episode != null) return video
    val label = "第${episode}集"
    return video.copy(
        description = listOf(label, video.description)
            .filter { it.isNotBlank() }
            .joinToString(" "),
    )
}

internal fun formatDramaEpisodeBadge(video: ShortVideo): String? =
    SeriesPlaylistResolver.formatDramaEpisodeBadge(video)

internal object SeriesPlaylistResolver {
    private const val MIN_EXACT_KEY_LENGTH = 2
    private const val MIN_PREFIX_KEY_LENGTH = 4
    private const val MIN_COLLECTION_KEY_LENGTH = 3

    private val episodePatterns = listOf(
        Regex("第\\s*([0-9零〇一二两三四五六七八九十百]+)\\s*[集期话回讲节篇部章幕]"),
        Regex("(?<![a-z])(?:ep|episode)\\.?\\s*([0-9]{1,4})(?![0-9])"),
        Regex("(?<![a-z])e\\.?\\s*([0-9]{1,4})(?![0-9])"),
        Regex("^\\s*([0-9]{1,3})\\s*[.、|丨｜](?![0-9])"),
        Regex("[（(【\\[]\\s*([0-9]{1,3})\\s*[）)】\\]]"),
        Regex("[（(【\\[]\\s*([上下])\\s*[）)】\\]]"),
        Regex("([上下])\\s*[集篇部]"),
        Regex("(?<![0-9])([0-9]{1,3})\\s*$"),
    )
    private val seasonPatterns = listOf(
        Regex("第\\s*([0-9零〇一二两三四五六七八九十百]+)\\s*季"),
        Regex("(?<![a-z])season\\s*0*([0-9]{1,2})(?![0-9])"),
        Regex("(?<![a-z])s\\s*0*([0-9]{1,2})(?=\\s*(?:e|ep|\\b|[^0-9a-z]))"),
    )
    private val episodeRangePatterns = listOf(
        Regex("(?<![a-z0-9])(?:ep\\.?\\s*)?([0-9]{1,3})\\s*[-~—到至]\\s*(?:ep\\.?\\s*)?([0-9]{1,3})\\s*(?:集|合集|纯享|超长版|完整版|全)"),
        Regex("(?<![a-z])ep\\.?\\s*([0-9]{1,3})\\s*[-~—到至]\\s*(?:ep\\.?\\s*)?([0-9]{1,3})(?![0-9])"),
    )
    private val totalEpisodePatterns = listOf(
        Regex("(?:共|全)\\s*([0-9]{1,4})\\s*集"),
        Regex("([0-9]{1,4})\\s*集\\s*(?:全|完)"),
    )
    private val seasonWithTrailingEpisodePattern = Regex("第\\s*[0-9零〇一二两三四五六七八九十百]+\\s*季\\s*[-—_·\\s]*([0-9]{1,3})(?![0-9])")
    private val leadingQuotedTitlePattern = Regex("^\\s*《([^《》]+)》")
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

    private data class EpisodeRange(
        val label: String,
        val lastEpisode: Int,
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
        val display = displayTitle(stripped)
        val quotedDisplay = leadingQuotedTitlePattern
            .find(display)
            ?.groupValues
            ?.getOrNull(1)
            ?.let(::displayTitle)
        val quotedBase = quotedDisplay?.let(::normalizeKey)
        val season = parseSeason(stripped)
        val canonicalBase = quotedBase
            ?.takeIf { it.length >= MIN_EXACT_KEY_LENGTH }
            ?.let { base -> if (season == null) base else "${base}第${season}季" }
        val canonicalDisplay = quotedDisplay
            ?.takeIf { canonicalBase != null }
            ?.let { title -> if (season == null) title else "$title 第${season}季" }
        return SeriesTitle(
            base = canonicalBase ?: normalizeKey(stripped),
            display = canonicalDisplay.orEmpty().ifBlank { display },
            episode = markers.firstOrNull()
                ?.groupValues
                ?.getOrNull(1)
                ?.let(::parseNumberToken)
                ?.takeIf { it > 0 },
        )
    }

    fun formatDramaEpisodeBadge(video: ShortVideo): String? {
        val prefixRange = parseEpisodeRange(video.episodeTitlePrefix)
        val descriptionRange = parseEpisodeRange(video.description)
        val episodePrefix = normalizeEpisodePrefix(video.episodeTitlePrefix, prefixRange)
        val season = parseSeason(video.description)
            ?: parseSeason(video.collectionName)
            ?: parseSeason(video.episodeTitlePrefix)
        val episodeText = episodePrefix
            ?: descriptionRange?.label
            ?: video.episodeNumber.takeIf { it > 0 }?.let { "第${it}集" }
            ?: parseSeasonTrailingEpisode(video.description)?.let { "第${it}集" }
            ?: parseTitle(video.description).episode?.let { "第${it}集" }
        val headline = when {
            season != null && episodeText != null -> "第${season}季 · $episodeText"
            episodeText != null -> episodeText
            season != null -> "第${season}季"
            else -> null
        }
        val rangeTotal = prefixRange?.takeIf { it.label == episodeText }?.lastEpisode
            ?: descriptionRange?.takeIf { it.label == episodeText }?.lastEpisode
        val totalEpisodes = video.totalEpisodes.takeIf { it > 0 }
            ?: rangeTotal
            ?: parseTotalEpisodes(video.description)
            ?: parseTotalEpisodes(video.collectionName)
            ?: parseTotalEpisodes(video.episodeTitlePrefix)
        return when {
            headline != null && totalEpisodes != null -> "$headline/共${totalEpisodes}集"
            headline != null -> headline
            totalEpisodes != null -> "共${totalEpisodes}集"
            else -> null
        }
    }

    fun hasAtLeastEpisodes(video: ShortVideo, minimum: Int): Boolean {
        val totalEpisodes = video.totalEpisodes.takeIf { it > 0 }
            ?: parseEpisodeRange(video.episodeTitlePrefix)?.lastEpisode
            ?: parseEpisodeRange(video.description)?.lastEpisode
            ?: parseTotalEpisodes(video.description)
            ?: parseTotalEpisodes(video.collectionName)
            ?: parseTotalEpisodes(video.episodeTitlePrefix)
        return totalEpisodes != null && totalEpisodes >= minimum
    }

    private fun parseSeason(text: String): Int? {
        if (text.isBlank()) return null
        val prepared = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase().substringBefore('#')
        for (pattern in seasonPatterns) {
            val token = pattern.find(prepared)?.groupValues?.getOrNull(1) ?: continue
            val parsed = parseNumberToken(token)
            if (parsed != null && parsed > 0) return parsed
        }
        return null
    }

    private fun parseEpisodeRange(text: String): EpisodeRange? {
        if (text.isBlank()) return null
        val prepared = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase().substringBefore('#')
        for (pattern in episodeRangePatterns) {
            val match = pattern.find(prepared) ?: continue
            val start = match.groupValues.getOrNull(1)?.toIntOrNull() ?: continue
            val end = match.groupValues.getOrNull(2)?.toIntOrNull() ?: continue
            if (start > 0 && end > start) return EpisodeRange("第${start}-${end}集", end)
        }
        return null
    }

    private fun normalizeEpisodePrefix(text: String, range: EpisodeRange? = parseEpisodeRange(text)): String? {
        val prepared = Normalizer.normalize(text, Normalizer.Form.NFKC).trim()
        if (prepared.isEmpty()) return null
        range?.let { return it.label }
        return parseTitle(prepared).episode?.let { "第${it}集" }
    }

    private fun parseTotalEpisodes(text: String): Int? {
        if (text.isBlank()) return null
        val prepared = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase().substringBefore('#')
        for (pattern in totalEpisodePatterns) {
            val count = pattern.find(prepared)?.groupValues?.getOrNull(1)?.toIntOrNull()
            if (count != null && count > 0) return count
        }
        return null
    }

    private fun parseSeasonTrailingEpisode(text: String): Int? {
        if (text.isBlank()) return null
        val prepared = Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase().substringBefore('#')
        val ep = seasonWithTrailingEpisodePattern.find(prepared)?.groupValues?.getOrNull(1)?.toIntOrNull()
        return ep?.takeIf { it > 0 }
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

        val numberedCandidateAges = matched.filter {
            it.priority == 1 && it.title.episode != null
        }
        fun sortEpisode(entry: Entry): Double {
            entry.title.episode?.let { return it.toDouble() }
            if (entry.priority != 1 || numberedCandidateAges.isEmpty()) {
                return Double.MAX_VALUE
            }
            val older = numberedCandidateAges.filter { it.age < entry.age }
            val newer = numberedCandidateAges.filter { it.age > entry.age }
            return when {
                older.isEmpty() && newer.isNotEmpty() ->
                    newer.minOf { it.title.episode!! } - 0.5
                newer.isEmpty() && older.isNotEmpty() ->
                    older.maxOf { it.title.episode!! } + 0.5
                older.isNotEmpty() && newer.isNotEmpty() -> {
                    val previous = older.maxOf { it.title.episode!! }
                    val next = newer.minOf { it.title.episode!! }
                    if (previous < next) (previous + next) / 2.0 else previous + 0.25
                }
                else -> Double.MAX_VALUE
            }
        }
        val sorted = matched.sortedWith(
            compareBy<Entry>(::sortEpisode)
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
