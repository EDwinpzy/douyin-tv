package com.dongpiandi.douyintv.network

import android.webkit.CookieManager
import android.util.Log
import com.dongpiandi.douyintv.data.DeviceIdentityStore
import com.dongpiandi.douyintv.data.SessionCookie
import com.dongpiandi.douyintv.data.SessionStore
import com.dongpiandi.douyintv.model.CollectionPage
import com.dongpiandi.douyintv.model.CommentPage
import com.dongpiandi.douyintv.model.DanmakuMessage
import com.dongpiandi.douyintv.model.SearchPage
import com.dongpiandi.douyintv.model.ShortComment
import com.dongpiandi.douyintv.model.ShortDrama
import com.dongpiandi.douyintv.model.ShortDramaPage
import com.dongpiandi.douyintv.model.ShortVideo
import com.dongpiandi.douyintv.model.UserProfile
import com.dongpiandi.douyintv.model.VideoCollection
import com.dongpiandi.douyintv.model.VideoPage
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

class DouyinApi(
    private val identityStore: DeviceIdentityStore,
    private val sessionStore: SessionStore,
    private val signer: AbogusSigner = AbogusSigner(),
    private val webTransport: DouyinWebTransport? = null,
) {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        isLenient = true
        encodeDefaults = true
    }
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()
    private val writeClient = client.newBuilder()
        .callTimeout(WRITE_CALL_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()
    private val ttwidMutex = Mutex()
    private val selfUidMutex = Mutex()
    private val csrfMutex = Mutex()
    @Volatile
    private var cachedSelfUid: String? = null
    @Volatile
    private var cachedSelfUidSessionFingerprint: String? = null
    @Volatile
    private var cachedCsrfToken: String? = null
    @Volatile
    private var cachedCsrfSessionFingerprint: String? = null
    @Volatile
    private var csrfTokenExpiresAtMs = 0L

    suspend fun loadShortVideos(page: Int): List<ShortVideo> = withContext(Dispatchers.IO) {
        val params = commonWebParams()
            .add("count", 20)
            .add("tag_id", "")
            .add("Seo-Flag", 0)
            .add("refresh_index", page.coerceAtLeast(1))
            .add(
                "awemePcRecRawData",
                """{"is_xigua_user":0,"danmaku_switch_status":0,"is_client":false}""",
            )
        val request = requestBuilder(
            url = "$WEB_HOST/aweme/v1/web/channel/feed/?${params.sign(signer)}",
            referer = "$WEB_HOST/discover",
        ).get().build()
        val body = executeText(request)
        val response = json.decodeFromString<ChannelFeedResponse>(body)
        if (response.status_code != 0) {
            throw ApiException(response.status_msg ?: "短视频接口返回 ${response.status_code}")
        }
        response.aweme_list.mapNotNull(::mapVideo)
    }

    suspend fun loadLandscapeAiDramas(
        page: Int,
        presentedIds: List<String> = emptyList(),
    ): List<ShortVideo> = withContext(Dispatchers.IO) {
        ensureTtwid()
        val params = commonWebParams()
            .add("module_id", JINGXUAN_THEATER_MODULE_ID)
            .add("count", 20)
            .add("filterGids", "")
            .add("presented_ids", presentedIds.takeLast(60).joinToString(","))
            .add("refresh_index", page.coerceAtLeast(1))
            .add("refer_id", "")
            .add("refer_type", 10)
            .add("pull_type", 2)
            .add(
                "awemePcRecRawData",
                """{"is_xigua_user":0,"danmaku_switch_status":0,"is_client":false}""",
            )
            .add("Seo-Flag", 0)
            .add("tag_id", JINGXUAN_THEATER_TAG_ID)
            .add("active_id", "")
            .add("is_active_tab", "false")
            .add("use_lite_type", 0)
            .add("xigua_user", 0)
        val request = requestBuilder(
            url = "$WEB_HOST/aweme/v2/web/module/feed/?${params.sign(signer)}",
            referer = "$WEB_HOST/jingxuan/theater",
        ).post("".toRequestBody("application/x-www-form-urlencoded".toMediaType())).build()
        val response = json.decodeFromString<ChannelFeedResponse>(executeText(request))
        if (response.status_code != 0) {
            throw ApiException(response.status_msg ?: "横屏 AI 短剧接口返回 ${response.status_code}")
        }
        response.aweme_list
            .filter { it.isAiDramaCandidate(json) }
            .mapNotNull(::mapVideo)
            .filter(ShortVideo::isLandscape)
    }

    suspend fun loadComments(
        awemeId: String,
        cursor: Long = 0,
        count: Int = 50,
    ): CommentPage = withContext(Dispatchers.IO) {
        val params = SignedParams()
            .add("aweme_id", awemeId)
            .add("cursor", cursor)
            .add("count", count.coerceIn(1, 50))
        val request = Request.Builder()
            .url("$IES_HOST/web/api/v2/comment/list/?${params.encoded()}")
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json, text/plain, */*")
            .header("Referer", "$WEB_HOST/video/$awemeId")
            .get()
            .build()
        val response = json.decodeFromString<MobileCommentListResponse>(executeText(request))
        val statusCode = response.status_code?.statusCode ?: 0
        if (statusCode != 0) {
            val message = response.status_code?.statusMsg.orEmpty()
            throw ApiException(message.ifBlank { "评论接口返回 $statusCode" })
        }
        val comments = response.comments.orEmpty()
            .mapNotNull(::mapComment)
            .distinctBy(ShortComment::id)
        CommentPage(
            comments = comments,
            cursor = 0,
            hasMore = false,
            total = comments.size.toLong(),
        )
    }

    suspend fun loadDanmaku(
        itemId: String,
        durationMs: Long,
    ): List<DanmakuMessage> = withContext(Dispatchers.IO) {
        if (itemId.isBlank() || durationMs <= 0) return@withContext emptyList()
        ensureTtwid()
        val listMessages = try {
            loadDanmakuList(itemId, durationMs)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            emptyList()
        }
        if (listMessages.isNotEmpty()) return@withContext listMessages
        loadDanmakuByTimeWindow(itemId, durationMs)
    }

    private suspend fun loadDanmakuList(
        itemId: String,
        durationMs: Long,
    ): List<DanmakuMessage> {
        val collected = linkedMapOf<String, DanmakuMessage>()
        var offset = 0
        var page = 0
        while (page < DANMAKU_MAX_PAGES) {
            val params = commonWebParams()
                .add("app_name", "aweme")
                .add("format", "json")
                .add("group_id", itemId)
                .add("item_id", itemId)
                .add("offset", offset)
                .add("count", DANMAKU_LIST_PAGE_SIZE)
            val request = requestBuilder(
                url = "$WEB_HOST/aweme/v1/web/danmaku/list/?${params.sign(signer)}",
                referer = "$WEB_HOST/video/$itemId",
            ).get().build()
            val response = json.decodeFromString<DanmakuListResponse>(executeText(request))
            if (response.status_code != 0) {
                throw ApiException(
                    response.status_msg ?: "弹幕列表接口返回 ${response.status_code}",
                )
            }
            val entries = response.danmaku_list.orEmpty()
            val before = collected.size
            entries.mapNotNull(::mapDanmaku).forEach { message ->
                if (message.offsetMs <= durationMs) {
                    collected.putIfAbsent(message.id, message)
                }
            }
            val added = collected.size - before
            val hasMore = response.has_more.asHasMore()
            if (!hasMore || entries.isEmpty()) break
            if (added == 0 && page > 0) break
            offset += DANMAKU_LIST_PAGE_SIZE
            page += 1
            if (page < DANMAKU_MAX_PAGES) delay(DANMAKU_PAGE_DELAY_MS)
        }
        return collected.values.sortedBy(DanmakuMessage::offsetMs)
    }

    private suspend fun loadDanmakuByTimeWindow(
        itemId: String,
        durationMs: Long,
    ): List<DanmakuMessage> {
        val collected = linkedMapOf<String, DanmakuMessage>()
        var startTimeMs = 0L
        var page = 0
        while (startTimeMs < durationMs && page < DANMAKU_MAX_PAGES) {
            val params = commonWebParams()
                .add("item_id", itemId)
                .add("duration", durationMs)
                .add("start_time", startTimeMs)
                .add("end_time", (durationMs - 1).coerceAtLeast(0))
                .add("danmaku_switch_status", 1)
            val request = requestBuilder(
                url = "$WEB_HOST/aweme/v1/web/danmaku/get_v2/?${params.sign(signer)}",
                referer = "$WEB_HOST/video/$itemId",
            ).get().build()
            val response = json.decodeFromString<DanmakuListResponse>(executeText(request))
            if (response.status_code != 0) {
                throw ApiException(
                    response.status_msg ?: "弹幕接口返回 ${response.status_code}",
                )
            }
            val entries = response.danmaku_list.orEmpty()
            entries.mapNotNull(::mapDanmaku).forEach { message ->
                if (message.offsetMs <= durationMs) {
                    collected.putIfAbsent(message.id, message)
                }
            }
            val maxOffsetMs = entries.maxOfOrNull { it.offset_time } ?: break
            if (response.total > 0L && collected.size >= response.total) break
            if (maxOffsetMs >= durationMs - 1) break
            val nextStartTimeMs = maxOffsetMs + 1
            if (nextStartTimeMs <= startTimeMs) break
            startTimeMs = nextStartTimeMs
            page += 1
            if (page < DANMAKU_MAX_PAGES) delay(DANMAKU_PAGE_DELAY_MS)
        }
        return collected.values.sortedBy(DanmakuMessage::offsetMs)
    }

    suspend fun loadFavoriteVideos(
        cursor: Long = 0,
        count: Int = 20,
    ): VideoPage = withContext(Dispatchers.IO) {
        ensureTtwid()
        val body = SignedParams()
            .add("count", count.coerceIn(1, 20))
            .add("cursor", cursor.coerceAtLeast(0))
            .encoded()
        val params = commonWebParams()
        val request = writeRequestBuilder(
            url = "$WEB_HOST/aweme/v1/web/aweme/listcollection/?" +
                params.sign(signer),
            referer =
                "$WEB_HOST/user/self?from_tab_name=main&showTab=favorite_collection",
        )
            .header("Origin", WEB_HOST)
            .post(body.toRequestBody(FORM_MEDIA_TYPE))
            .build()
        val response = json.decodeFromString<FavoriteListResponse>(executeText(request))
        if (response.status_code != 0) {
            throw ApiException(response.status_msg ?: "收藏列表接口返回 ${response.status_code}")
        }
        VideoPage(
            videos = response.aweme_list.orEmpty().mapNotNull(::mapVideo),
            cursor = response.max_cursor.takeIf { it > 0L } ?: response.cursor,
            hasMore = response.has_more != 0,
        )
    }

    suspend fun loadWatchLaterVideos(
        offset: Long = 0,
        count: Int = 20,
    ): VideoPage = withContext(Dispatchers.IO) {
        ensureTtwid()
        val pageSize = count.coerceIn(1, 20)
        val params = commonWebParams()
            .add("offset", offset.coerceAtLeast(0))
            .add("list_type", 0)
            .add("operate_type", 0)
        val request = requestBuilder(
            url = "$WEB_HOST/aweme/v1/web/watchlater/list/?" +
                params.sign(signer),
            referer =
                "$WEB_HOST/user/self?from_tab_name=main&showTab=watch_later",
        ).get().build()
        val response = json.decodeFromString<WatchLaterListResponse>(
            executeText(request),
        )
        if (response.status_code != 0) {
            throw ApiException(
                response.status_msg ?: "稍后再看接口返回 ${response.status_code}",
            )
        }
        val videos = response.videoDtos(json).mapNotNull(::mapVideo)
        VideoPage(
            videos = videos,
            cursor = response.nextOffset(offset, pageSize),
            hasMore = response.hasMore && videos.isNotEmpty(),
        )
    }

    suspend fun setWatchLater(
        awemeId: String,
        add: Boolean,
    ) = withContext(Dispatchers.IO) {
        require(awemeId.isNotBlank()) { "视频标识不能为空" }
        ensureTtwid()
        val params = commonWebParams()
        val accountUid = selfUidForWrite()
        val path = if (add) {
            "/aweme/v1/web/watchlater/upsert/"
        } else {
            "/aweme/v1/web/watchlater/remove/"
        }
        val body = if (add) {
            json.encodeToString(
                WatchLaterUpsertPayload.serializer(),
                WatchLaterUpsertPayload(
                    item_to_playinfo = mapOf(
                        awemeId to WatchLaterPlayInfoDto(),
                    ),
                ),
            )
        } else {
            json.encodeToString(
                WatchLaterRemovePayload.serializer(),
                WatchLaterRemovePayload(remove_item_ids = listOf(awemeId)),
            )
        }
        val signedParams = params.sign(signer, body)
        val responseBody = sendActionWrite(
            path = path,
            signedParams = signedParams,
            accountUid = accountUid,
            body = body,
            referer =
                "$WEB_HOST/user/self?from_tab_name=main&showTab=watch_later",
            host = WEB_HOST,
        )
        if (responseBody.isBlank()) {
            throw ApiException("稍后观看操作未确认，请稍后重试")
        }
        val response = json.decodeFromString<WatchLaterActionResponse>(
            responseBody,
        )
        if (response.status_code != 0) {
            invalidateCsrfToken()
            Log.w(
                "DouyinTvHistory",
                "watch later action rejected status=${response.status_code} " +
                    "message=${response.status_msg.orEmpty().take(80)} " +
                    "bodyLength=${responseBody.length}",
            )
            throw ApiException(
                response.status_msg ?: "稍后观看操作返回 ${response.status_code}",
            )
        }
    }

    suspend fun loadAccountHistory(
        cursor: Long = 0,
        count: Int = 20,
    ): VideoPage = withContext(Dispatchers.IO) {
        ensureTtwid()
        val params = commonWebParams()
            .add("count", count.coerceIn(1, 20))
            .add("max_cursor", cursor.coerceAtLeast(0))
            .add("directory", 0)
            .add("category", 0)
            .add("status", -1)
        val request = requestBuilder(
            url = "$WEB_HOST/aweme/v1/web/history/read/?" + params.sign(signer),
            referer = "$WEB_HOST/user/self?from_tab_name=main&showTab=history",
        ).get().build()
        val responseBody = executeText(request)
        val response = json.decodeFromString<VideoListResponse>(responseBody)
        if (response.status_code != 0) {
            throw ApiException(
                response.status_msg ?: "账号历史接口返回 ${response.status_code}",
            )
        }
        val videos = response.aweme_list.orEmpty().mapNotNull(::mapVideo)
        Log.d(
            "DouyinTvHistory",
            "history read status=${response.status_code} " +
                "raw=${response.aweme_list.orEmpty().size} " +
                "mapped=${videos.size} cursor=${response.max_cursor} " +
                "hasMore=${response.has_more}",
        )
        VideoPage(
            videos = videos,
            cursor = response.max_cursor.takeIf { it > 0L } ?: response.cursor,
            hasMore = response.has_more != 0,
        )
    }

    suspend fun writePlaybackProgress(
        itemId: String,
        durationMs: Long,
        positionMs: Long,
    ) = withContext(Dispatchers.IO) {
        require(itemId.isNotBlank()) { "视频标识不能为空" }
        if (durationMs <= 0L) return@withContext
        ensureTtwid()
        val params = commonWebParams()
        val accountUid = selfUidForWrite()
        val body = SignedParams()
            .add("item_id", itemId)
            .add("item_duration", durationMs.coerceAtLeast(0L))
            .add("item_progress", positionMs.coerceIn(0L, durationMs))
            .encoded()
        val signedParams = params.sign(signer, body)
        val request = writeRequestBuilder(
            url = "$WEB_HOST/aweme/v1/web/play/progress/?" +
                signedParams +
                "&uid=" + accountUidParam(accountUid),
            referer = "$WEB_HOST/?recommend=1",
        )
            .header("Origin", WEB_HOST)
            .post(body.toRequestBody(FORM_MEDIA_TYPE))
            .build()
        val responseBody = executeText(request, allowEmpty = true)
        val response = responseBody
            .takeIf { it.isNotBlank() }
            ?.let {
                runCatching {
                    json.decodeFromString<PlaybackProgressWriteResponse>(it)
                }.getOrNull()
            }
        if (response != null && response.status_code != 0) {
            invalidateCsrfToken()
            throw ApiException(
                "${response.status_msg ?: "播放进度接口返回"}（${response.status_code}）",
            )
        }
    }

    suspend fun setFavorite(
        awemeId: String,
        favorite: Boolean,
    ) = withContext(Dispatchers.IO) {
        require(awemeId.isNotBlank()) { "视频标识不能为空" }
        ensureTtwid()
        val body = SignedParams()
            .add("aweme_id", awemeId)
            .add("action", if (favorite) 1 else 0)
            .add("aweme_type", 0)
            .encoded()
        val params = commonWebParams()
        val accountUid = selfUidForWrite()
        val signedParams = params.sign(signer, body)
        val responseBody = sendActionWrite(
            path = "/aweme/v1/web/aweme/collect/",
            signedParams = signedParams,
            accountUid = accountUid,
            body = body,
            referer = if (favorite) {
                "$WEB_HOST/?recommend=1"
            } else {
                "$WEB_HOST/user/self?from_tab_name=main&showTab=favorite_collection"
            },
        )
        if (responseBody.isBlank()) {
            throw ApiException("收藏操作未确认，请稍后重试")
        }
        val response = json.decodeFromString<FavoriteActionResponse>(responseBody)
        if (response.status_code != 0) {
            invalidateCsrfToken()
            throw ApiException(response.status_msg ?: "收藏操作返回 ${response.status_code}")
        }
    }

    suspend fun writeAccountHistory(
        awemeId: String,
        authorId: String,
        preItemId: String,
        preItemSeen: Int,
    ) = withContext(Dispatchers.IO) {
        require(awemeId.isNotBlank()) { "视频标识不能为空" }
        require(authorId.isNotBlank()) { "作者标识不能为空" }
        ensureTtwid()
        val body = SignedParams()
            .add("aweme_id", awemeId)
            .add("author_id", authorId)
        if (preItemId.isNotBlank()) {
            body.add("pre_item_seen", preItemSeen.coerceIn(0, 1))
                .add("pre_item_id", preItemId)
        }
        val encodedBody = body.encoded()
        val params = commonWebParams()
        val accountUid = selfUidForWrite()
        val signedParams = params.sign(signer, encodedBody)
        val request = writeRequestBuilder(
            url = "$WEB_HOST/aweme/v1/web/history/write/?" +
                signedParams +
                "&uid=" + accountUidParam(accountUid),
            referer = "$WEB_HOST/?recommend=1",
        )
            .header("Origin", WEB_HOST)
            .post(encodedBody.toRequestBody(FORM_MEDIA_TYPE))
            .build()
        val response = json.decodeFromString<HistoryWriteResponse>(executeText(request))
        if (response.status_code != 0) {
            invalidateCsrfToken()
            throw ApiException(
                response.status_msg ?: "账号历史写入返回 ${response.status_code}",
            )
        }
    }

    suspend fun setFollow(
        authorUid: String,
        authorSecUid: String,
        follow: Boolean,
    ): Boolean = withContext(Dispatchers.IO) {
        if (authorUid.isBlank() && authorSecUid.isBlank()) {
            throw ApiException("作者信息不完整")
        }
        val targetUid = authorUid.trim().ifBlank {
            loadAuthorProfile(authorSecUid).uid.trim()
        }
        if (targetUid.isBlank()) {
            throw ApiException("作者信息不完整")
        }
        ensureTtwid()
        val accountUid = selfUidForWrite()
        if (targetUid == accountUid) {
            throw ApiException("不能关注自己")
        }
        val encodedBody = SignedParams()
            .add("user_id", targetUid)
            .add("type", if (follow) 1 else 0)
            .encoded()
        val params = commonWebParams()
        val signedParams = params.sign(signer, encodedBody)
        val responseBody = sendActionWrite(
            path = "/aweme/v1/web/commit/follow/user/",
            signedParams = signedParams,
            accountUid = accountUid,
            body = encodedBody,
            referer = "$WEB_HOST/user/${authorSecUid.ifBlank { targetUid }}",
        )
        if (responseBody.isBlank()) {
            if (authorSecUid.isBlank()) {
                throw ApiException("关注状态未确认，请稍后重试")
            }
            val latestFollowStatus = loadAuthorProfile(authorSecUid).followStatus
            val expected = if (follow) 1 else 0
            if ((latestFollowStatus > 0) != (expected > 0)) {
                throw ApiException("关注状态未确认，请稍后重试")
            }
            return@withContext latestFollowStatus > 0
        }
        val response = json.decodeFromString<FollowUserResponse>(responseBody)
        if (response.status_code != 0) {
            invalidateCsrfToken()
            throw ApiException(response.status_msg ?: "关注操作返回 ${response.status_code}")
        }
        val followStatus = response.follow_status
            ?: throw ApiException("关注状态未确认，请稍后重试")
        followStatus > 0
    }

    private suspend fun sendActionWrite(
        path: String,
        signedParams: String,
        accountUid: String,
        body: String,
        referer: String,
        host: String = WEB_HOST,
    ): String {
        val response = executeText(
            directWriteRequest(host, path, signedParams, accountUid, body, referer),
            allowEmpty = true,
            httpClient = writeClient,
        )
        Log.d(
            "DouyinTvHistory",
            "direct write path=$path host=$host bodyLength=${response.length}",
        )
        return response
    }

    private suspend fun directWriteRequest(
        host: String,
        path: String,
        signedParams: String,
        accountUid: String,
        body: String,
        referer: String,
    ): Request = writeRequestBuilder(
        url = "$host$path?" +
            signedParams +
            "&uid=" + accountUidParam(accountUid),
        referer = referer,
        fetchSite = if (host == WEB_HOST) "same-origin" else "same-site",
    )
        .header("Origin", WEB_HOST)
        .post(body.toRequestBody(FORM_MEDIA_TYPE))
        .build()

    suspend fun loadAuthorVideos(
        authorSecUid: String,
        cursor: Long = 0,
        count: Int = 20,
    ): VideoPage = withContext(Dispatchers.IO) {
        if (authorSecUid.isBlank()) throw ApiException("作者信息不完整")
        ensureTtwid()
        val params = commonWebParams()
            .add("sec_user_id", authorSecUid)
            .add("max_cursor", cursor.coerceAtLeast(0))
            .add("count", count.coerceIn(1, 20))
            .add("locate_item_id", "")
            .add("locate_query", "false")
            .add("show_live_replay_strategy", 1)
            .add("need_time_list", 1)
            .add("time_list_query", 0)
            .add("publish_video_strategy_type", 2)
        val request = requestBuilder(
            url = "$WEB_HOST/aweme/v1/web/aweme/post/?" + params.sign(signer),
            referer = "$WEB_HOST/user/$authorSecUid",
        ).get().build()
        val response = json.decodeFromString<AuthorPostResponse>(executeText(request))
        if (response.status_code != 0) {
            throw ApiException(response.status_msg ?: "博主视频接口返回 ${response.status_code}")
        }
        VideoPage(
            videos = response.aweme_list.orEmpty().mapNotNull(::mapVideo),
            cursor = response.max_cursor.takeIf { it > 0L } ?: response.cursor,
            hasMore = response.has_more != 0,
        )
    }

    suspend fun loadAuthorLikedVideos(
        authorSecUid: String,
        cursor: Long = 0,
        count: Int = 20,
    ): VideoPage = withContext(Dispatchers.IO) {
        if (authorSecUid.isBlank()) throw ApiException("作者信息不完整")
        ensureTtwid()
        val params = commonWebParams()
            .add("sec_user_id", authorSecUid)
            .add("max_cursor", cursor.coerceAtLeast(0))
            .add("min_cursor", 0)
            .add("count", count.coerceIn(1, 20))
            .add("whale_cut_token", "")
            .add("cut_version", 1)
            .add("publish_video_strategy_type", 2)
        val request = requestBuilder(
            url = "$WEB_HOST/aweme/v1/web/aweme/favorite/?" + params.sign(signer),
            referer = "$WEB_HOST/user/$authorSecUid?from_tab_name=main&showTab=favorite",
        ).get().build()
        val response = json.decodeFromString<VideoListResponse>(
            executeText(request, emptyMessage = "博主未公开喜欢列表"),
        )
        if (response.status_code != 0) {
            throw ApiException(
                response.status_msg ?: "博主喜欢列表接口返回 ${response.status_code}",
            )
        }
        VideoPage(
            videos = response.aweme_list.orEmpty().mapNotNull(::mapVideo),
            cursor = response.max_cursor.takeIf { it > 0L } ?: response.cursor,
            hasMore = response.has_more != 0,
        )
    }

    suspend fun loadAuthorCollections(
        authorSecUid: String,
        cursor: Long = 0,
        count: Int = 20,
    ): CollectionPage = withContext(Dispatchers.IO) {
        if (authorSecUid.isBlank()) throw ApiException("作者信息不完整")
        ensureTtwid()
        val params = commonWebParams()
            .add("sec_user_id", authorSecUid)
            .add("cursor", cursor.coerceAtLeast(0))
            .add("count", count.coerceIn(1, 20))
            .add("req_from", "channel_pc_web")
        val request = requestBuilder(
            url = "$WEB_HOST/aweme/v1/web/mix/list/?" + params.sign(signer),
            referer = "$WEB_HOST/user/$authorSecUid?from_tab_name=main&showTab=collection",
        ).get().build()
        val response = json.decodeFromString<MixListResponse>(executeText(request))
        if (response.status_code != 0) {
            throw ApiException(
                response.status_msg ?: "博主合集列表接口返回 ${response.status_code}",
            )
        }
        val data = response.data
        val items = response.mix_infos.orEmpty() + data?.mix_infos.orEmpty()
        CollectionPage(
            collections = items.mapNotNull(::mapCollection),
            cursor = data?.max_cursor?.takeIf { it > 0L }
                ?: data?.cursor?.takeIf { it > 0L }
                ?: response.max_cursor.takeIf { it > 0L }
                ?: response.cursor,
            hasMore = (data?.has_more ?: response.has_more) != 0,
        )
    }

    suspend fun loadCollectionVideos(
        mixId: String,
        cursor: Long = 0,
        count: Int = 20,
    ): VideoPage = withContext(Dispatchers.IO) {
        if (mixId.isBlank()) throw ApiException("合集信息不完整")
        ensureTtwid()
        val params = commonWebParams()
            .add("mix_id", mixId)
            .add("cursor", cursor.coerceAtLeast(0))
            .add("count", count.coerceIn(1, 20))
        val request = requestBuilder(
            url = "$WEB_HOST/aweme/v1/web/mix/aweme/?" + params.sign(signer),
            referer = "$WEB_HOST/collection/$mixId",
        ).get().build()
        val response = json.decodeFromString<VideoListResponse>(executeText(request))
        if (response.status_code != 0) {
            throw ApiException(
                response.status_msg ?: "合集视频接口返回 ${response.status_code}",
            )
        }
        VideoPage(
            videos = response.aweme_list.orEmpty().mapNotNull(::mapVideo),
            cursor = response.max_cursor.takeIf { it > 0L } ?: response.cursor,
            hasMore = response.has_more != 0,
        )
    }

    suspend fun searchVideos(
        keyword: String,
        cursor: Long = 0,
        searchId: String = "",
        backtrace: String = "",
        count: Int = 20,
    ): SearchPage = withContext(Dispatchers.IO) {
        val queryText = keyword.trim()
        if (queryText.isBlank()) throw ApiException("请输入搜索关键词")
        ensureTtwid()
        val params = commonWebParams()
            .add("search_channel", "aweme_video_web")
            .add("keyword", queryText)
            .add("query_correct_type", 1)
            .add("offset", cursor.coerceAtLeast(0))
            .add("count", count.coerceIn(1, 20))
            .add("need_filter_settings", 0)
            .add("enable_history", 1)
            .add("search_source", "tab_search")
            .add("list_type", "single")
            .add("is_filter_search", 0)
            .add("from_group_id", "")
            .add("disable_rs", 0)
        if (searchId.isNotBlank()) params.add("search_id", searchId)
        if (backtrace.isNotBlank()) params.add("backtrace", backtrace)
        val request = requestBuilder(
            url = "$WEB_HOST/aweme/v1/web/general/search/single/?" + params.sign(signer),
            referer = "$WEB_HOST/search",
        ).get().build()
        val response = json.decodeFromString<SearchResponse>(executeText(request))
        if (response.status_code != 0) {
            throw ApiException(
                response.status_msg ?: "搜索接口返回 ${response.status_code}",
            )
        }
        val nextPage = response.business_config?.next_page
        SearchPage(
            videos = (response.data.orEmpty() + response.search_item_list.orEmpty())
                .mapNotNull(SearchItemDto::aweme_info)
                .mapNotNull(::mapVideo)
                .distinctBy(ShortVideo::id),
            cursor = nextPage?.cursor?.takeIf { it > 0L }
                ?: nextPage?.offset?.takeIf { it > 0L }
                ?: response.cursor,
            hasMore = ((response.business_config?.has_more ?: response.has_more) != 0),
            searchId = nextPage?.search_id.orEmpty(),
            backtrace = nextPage?.backtrace.orEmpty(),
            verificationRequired = response.search_nil_info?.search_nil_type == "verify_check",
        )
    }

    suspend fun loadSelfProfile(): UserProfile = withContext(Dispatchers.IO) {
        ensureTtwid()
        val params = commonWebParams()
            .add("publish_video_strategy_type", 2)
            .add("personal_center_strategy", 1)
        val request = requestBuilder(
            url = "$WEB_HOST/aweme/v1/web/user/profile/self/?" + params.sign(signer),
            referer = "$WEB_HOST/user/self",
        ).get().build()
        val response = json.decodeFromString<UserProfileResponse>(executeText(request))
        if (response.status_code != 0) {
            throw ApiException(response.status_msg ?: "账号资料接口返回 ${response.status_code}")
        }
        response.user?.let(::mapUserProfile)
            ?.also { profile ->
                cacheSelfUid(
                    uid = profile.uid,
                    sessionFingerprint = SessionCookie.loginSessionFingerprint(
                        sessionStore.cookieHeader().orEmpty(),
                    ),
                )
            }
            ?: throw ApiException("账号资料暂时不可用")
    }

    private suspend fun selfUidForWrite(): String {
        val sessionFingerprint = SessionCookie.loginSessionFingerprint(
            sessionStore.cookieHeader().orEmpty(),
        )
        cachedSelfUid
            ?.takeIf {
                it.isNotBlank() &&
                    cachedSelfUidSessionFingerprint == sessionFingerprint
            }
            ?.let { return it }
        return selfUidMutex.withLock {
            cachedSelfUid
                ?.takeIf {
                    it.isNotBlank() &&
                        cachedSelfUidSessionFingerprint == sessionFingerprint
                }
                ?.let { return@withLock it }
            val uid = loadSelfProfile().uid.trim()
            if (uid.isBlank()) {
                throw ApiException("无法获取当前账号标识，播放进度暂未写回")
            }
            uid
        }
    }

    private fun cacheSelfUid(
        uid: String,
        sessionFingerprint: String,
    ) {
        if (uid.isBlank() || sessionFingerprint.isBlank()) return
        cachedSelfUid = uid
        cachedSelfUidSessionFingerprint = sessionFingerprint
    }

    suspend fun loadAuthorProfile(authorSecUid: String): UserProfile =
        withContext(Dispatchers.IO) {
            if (authorSecUid.isBlank()) throw ApiException("作者信息不完整")
            ensureTtwid()
            val params = commonWebParams()
                .add("sec_user_id", authorSecUid)
                .add("publish_video_strategy_type", 2)
                .add("personal_center_strategy", 1)
            val request = requestBuilder(
                url = "$WEB_HOST/aweme/v1/web/user/profile/other/?" + params.sign(signer),
                referer = "$WEB_HOST/user/$authorSecUid",
            ).get().build()
            val response = json.decodeFromString<UserProfileResponse>(executeText(request))
            if (response.status_code != 0) {
                throw ApiException(
                    response.status_msg ?: "博主资料接口返回 ${response.status_code}",
                )
            }
            response.user?.let(::mapUserProfile)
                ?: throw ApiException("博主资料暂时不可用")
        }

    suspend fun loadShortDramas(
        offset: Int = 0,
        count: Int = 16,
    ): ShortDramaPage = withContext(Dispatchers.IO) {
        ensureTtwid()
        val params = commonWebParams()
            .add("offset", offset.coerceAtLeast(0))
            .add("count", count.coerceIn(1, 20))
            .add("content_type", 0)
        val request = requestBuilder(
            url = "$WEB_HOST/aweme/v1/web/series/card/feed/?" + params.sign(signer),
            referer = "$WEB_HOST/series",
        ).get().build()
        val response = json.decodeFromString<SeriesCardFeedResponse>(executeText(request))
        if (response.status_code != 0) {
            throw ApiException(response.status_msg ?: "短剧列表接口返回 ${response.status_code}")
        }
        val dramas = response.card_list.orEmpty()
            .mapNotNull { it.series }
            .filter { it.isAiDrama(json) }
            .mapNotNull(::mapShortDrama)
            .distinctBy(ShortDrama::id)
        ShortDramaPage(
            dramas = dramas,
            offset = response.offset.takeIf { it > offset }
                ?: (offset + response.card_list.orEmpty().size),
            hasMore = response.has_more.asHasMore(),
        )
    }

    suspend fun refreshTtwid(): String? {
        identityStore.clearTtwid()
        return ensureTtwid()
    }

    private suspend fun ensureTtwid(): String? {
        identityStore.ttwid()?.takeIf { it.isNotBlank() }?.let { return it }
        return ttwidMutex.withLock {
            identityStore.ttwid()?.takeIf { it.isNotBlank() }?.let { return@withLock it }
            val url = "https://ttwid.bytedance.com/ttwid/union/register/" +
                "?aid=6383&service=www.douyin.com"
            val body = """{"aid":6383,"service":"www.douyin.com"}"""
                .toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", USER_AGENT)
                .header("Referer", WEB_HOST)
                .post(body)
                .build()
            runCatching {
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    response.headers.values("Set-Cookie")
                        .firstNotNullOfOrNull { parseCookieValue(it, "ttwid") }
                        ?.also(identityStore::saveTtwid)
                }
            }.getOrNull()
        }
    }

    private fun commonWebParams(): SignedParams = SignedParams().apply {
        add("device_platform", "webapp")
        add("aid", 6383)
        add("channel", "channel_pc_web")
        add("pc_client_type", 1)
        add("pc_libra_divert", "Windows")
        add("update_version_code", "170400")
        add("support_h265", 1)
        add("support_dash", 1)
        add("version_code", "170400")
        add("version_name", "17.4.0")
        add("cookie_enabled", "true")
        add("screen_width", 1920)
        add("screen_height", 1080)
        add("browser_language", "zh-CN")
        add("browser_platform", "Win32")
        add("browser_name", "Chrome")
        add("browser_version", "131.0.0.0")
        add("browser_online", "true")
        add("engine_name", "Blink")
        add("engine_version", "131.0.0.0")
        add("os_name", "Windows")
        add("os_version", "10")
        add("cpu_core_num", 8)
        add("device_memory", 8)
        add("platform", "PC")
        add("downlink", 10)
        add("effective_type", "4g")
        add("round_trip_time", 0)
        add("webid", identityStore.webId)
        add("uifid", uifidValue())
        add("verifyFp", identityStore.verifyFp)
        add("fp", identityStore.verifyFp)
        add("msToken", sessionCookieValue("msToken") ?: identityStore.msToken)
    }

    private fun requestBuilder(
        url: String,
        referer: String,
        cookieOverride: String? = null,
        fetchSite: String = "same-origin",
    ): Request.Builder {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json, text/plain, */*")
            .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
            .header("Referer", referer)
            .header("uifid", uifidValue())
            .header("x-tt-argus", "1")
            .header("sec-fetch-site", fetchSite)
            .header("sec-fetch-mode", "cors")
            .header("sec-fetch-dest", "empty")
            .header("sec-ch-ua-mobile", "?0")
            .header("sec-ch-ua-platform", "\"Windows\"")
            .header("priority", "u=1, i")
            .header("pragma", "no-cache")
            .header("cache-control", "no-cache")
        val cookie = cookieOverride ?: mergedCookie(identityStore.ttwid())
        if (cookie.isNotBlank()) builder.header("Cookie", cookie)
        return builder
    }

    private suspend fun writeRequestBuilder(
        url: String,
        referer: String,
        fetchSite: String = "same-origin",
    ): Request.Builder = requestBuilder(
        url = url,
        referer = referer,
        fetchSite = fetchSite,
    ).also { builder ->
        val token = csrfToken()
            ?: throw ApiException("安全校验初始化失败，请稍后重试")
        builder.header("x-secsdk-csrf-token", token)
    }

    private fun invalidateCsrfToken() {
        cachedCsrfToken = null
        cachedCsrfSessionFingerprint = null
        csrfTokenExpiresAtMs = 0L
    }

    private suspend fun csrfToken(): String? {
        val now = System.currentTimeMillis()
        val sessionFingerprint = SessionCookie.loginSessionFingerprint(
            sessionStore.cookieHeader().orEmpty(),
        )
        cachedCsrfToken
            ?.takeIf {
                it.isNotBlank() &&
                    csrfTokenExpiresAtMs > now &&
                    cachedCsrfSessionFingerprint == sessionFingerprint
            }
            ?.let { return it }
        return csrfMutex.withLock {
            cachedCsrfToken
                ?.takeIf {
                    it.isNotBlank() &&
                        csrfTokenExpiresAtMs > now &&
                        cachedCsrfSessionFingerprint == sessionFingerprint
                }
                ?.let { return@withLock it }
            runCatching {
                val request = requestBuilder(
                    url = "$WEB_HOST/service/2/abtest_config/",
                    referer = WEB_HOST,
                )
                    .header("x-secsdk-csrf-request", "1")
                    .header("x-secsdk-csrf-version", "1.2.22")
                    .head()
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@use null
                    persistResponseCookies(response)
                    response.header("x-ware-csrf-token")
                        ?.split(',')
                        ?.getOrNull(1)
                        ?.trim()
                        ?.takeIf { it.isNotBlank() }
                }
            }.getOrNull()?.also { token ->
                cachedCsrfToken = token
                cachedCsrfSessionFingerprint = sessionFingerprint
                csrfTokenExpiresAtMs = now + CSRF_TOKEN_TTL_MS
            }
        }
    }

    private fun mergedCookie(ttwid: String?): String {
        val entries = cookieEntries()
        if (!ttwid.isNullOrBlank() && "ttwid" !in entries) entries["ttwid"] = ttwid
        if ("UIFID_TEMP" !in entries && "UIFID" !in entries) {
            entries["UIFID_TEMP"] = identityStore.uifid
        }
        if ("s_v_web_id" !in entries) {
            entries["s_v_web_id"] = identityStore.verifyFp
        }
        if ("msToken" !in entries) {
            entries["msToken"] = identityStore.msToken
        }
        return entries.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    private fun cookieEntries(): LinkedHashMap<String, String> {
        val entries = linkedMapOf<String, String>()
        parseCookieHeader(
            SessionCookie.mergeRuntime(
                sessionStore.cookieHeader().orEmpty(),
                freshCookieHeader(),
            ).orEmpty(),
        )
            .forEach { (name, value) -> entries[name] = value }
        return entries
    }

    private fun freshCookieHeader(): String =
        runCatching {
            CookieManager.getInstance()
                .getCookie(DOUYIN_WEB_COOKIE_URL)
                .orEmpty()
        }.getOrDefault("")

    private fun sessionCookieValue(name: String): String? =
        cookieEntries()[name]?.takeIf(String::isNotBlank)

    private fun uifidValue(): String =
        sessionCookieValue("UIFID") ?: identityStore.uifid

    private fun parseCookieHeader(header: String): List<Pair<String, String>> =
        header.split(';').mapNotNull { part ->
            val value = part.trim()
            val separator = value.indexOf('=')
            if (separator <= 0) return@mapNotNull null
            val name = value.substring(0, separator).trim()
            val cookieValue = value.substring(separator + 1).trim()
            if (name.isBlank() || cookieValue.isBlank()) {
                null
            } else {
                name to cookieValue
            }
        }

    private fun parseCookieValue(setCookie: String, name: String): String? {
        val first = setCookie.substringBefore(';').trim()
        val separator = first.indexOf('=')
        if (separator <= 0 || first.substring(0, separator) != name) return null
        return first.substring(separator + 1).takeIf { it.isNotBlank() }
    }

    private fun executeText(
        request: Request,
        emptyMessage: String = "接口返回为空，请稍后重试",
        allowEmpty: Boolean = false,
        httpClient: OkHttpClient = client,
    ): String {
        try {
            httpClient.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    if (request.method == "POST" && response.code in 400..499) {
                        invalidateCsrfToken()
                    }
                    throw ApiException("网络请求失败：HTTP ${response.code}")
                }
                persistResponseCookies(response)
                if (body.isBlank() && !allowEmpty) {
                    throw ApiException(emptyMessage)
                }
                return body
            }
        } catch (error: ApiException) {
            throw error
        } catch (error: IOException) {
            throw ApiException("网络连接失败：${error.message ?: "请检查网络"}")
        }
    }

    private fun persistResponseCookies(response: okhttp3.Response) {
        val rawCookies = response.headers.values("Set-Cookie")
        if (rawCookies.isEmpty()) return
        val runtimeCookies = rawCookies.filterNot { header ->
            val name = header.substringBefore('=').trim()
            SessionCookie.isLoginCookie(name)
        }
        if (runtimeCookies.isEmpty()) return
        val cookiePairs = runtimeCookies.mapNotNull { header ->
            val first = header.substringBefore(';').trim()
            val separator = first.indexOf('=')
            if (separator <= 0) return@mapNotNull null
            val name = first.substring(0, separator).trim()
            val value = first.substring(separator + 1).trim()
            if (name.isBlank() || value.isBlank()) null else "$name=$value"
        }
        if (cookiePairs.isEmpty()) return
        sessionStore.mergeRuntimeCookieHeader(cookiePairs.joinToString("; "))
        val cookieManager = CookieManager.getInstance()
        runtimeCookies.forEach { header ->
            cookieManager.setCookie(DOUYIN_WEB_COOKIE_URL, header)
        }
        cookieManager.flush()
    }

    private fun mapVideo(dto: AwemeDto): ShortVideo? {
        if (dto.aweme_id.isBlank()) return null
        val playUrls = dto.video?.play_addr?.url_list.orEmpty()
            .map(::forceHttps)
            .filter { it.startsWith("https://") }
            .distinct()
            .sortedBy { url ->
                if (url.startsWith("$WEB_HOST/aweme/v1/play/")) 0 else 1
            }
        if (playUrls.isEmpty()) return null
        return ShortVideo(
            id = dto.aweme_id,
            description = dto.desc.trim(),
            authorName = dto.author?.nickname.orEmpty().trim(),
            authorSecUid = dto.author?.sec_uid.orEmpty().trim(),
            authorAvatarUrl = dto.author?.avatar_thumb?.url_list?.firstOrNull()?.let(::forceHttps),
            playUrls = playUrls,
            coverUrl = dto.video?.cover?.url_list?.firstOrNull()?.let(::forceHttps),
            videoWidth = dto.video?.width ?: 0,
            videoHeight = dto.video?.height ?: 0,
            durationMs = dto.video?.duration ?: 0,
            likeCount = dto.statistics?.digg_count ?: 0,
            commentCount = dto.statistics?.comment_count ?: 0,
            authorUid = dto.author?.uid.orEmpty().trim(),
            authorFollowStatus = dto.author?.follow_status ?: 0,
            remoteProgressMs = remotePlaybackProgressMs(dto),
            collectionId = dto.mix_info?.mix_id?.trim().orEmpty()
                .ifBlank { dto.series_basic_info?.series_id?.trim().orEmpty() }
                .ifBlank { dto.series_info?.series_id?.trim().orEmpty() },
            collectionName = listOf(
                dto.mix_info?.mix_name,
                dto.mix_info?.name,
                dto.mix_info?.title,
                dto.series_info?.series_name,
            ).firstOrNull { !it.isNullOrBlank() }?.trim().orEmpty(),
            episodeNumber = listOf(
                dto.series_play_info?.series_aweme_index ?: 0,
                dto.mix_info?.statis?.current_episode ?: 0,
                dto.mix_info?.stats?.current_episode ?: 0,
                dto.mix_info?.statistics?.current_episode ?: 0,
            ).firstOrNull { it > 0 } ?: 0,
            totalEpisodes = listOf(
                dto.series_info?.stats?.total_episode ?: 0,
                dto.series_info?.stats?.updated_to_episode ?: 0,
                dto.mix_info?.statis?.updated_to_episode ?: 0,
                dto.mix_info?.statis?.total ?: 0,
                dto.mix_info?.stats?.updated_to_episode ?: 0,
                dto.mix_info?.stats?.total ?: 0,
                dto.mix_info?.statistics?.updated_to_episode ?: 0,
                dto.mix_info?.statistics?.total ?: 0,
                dto.mix_info?.aweme_count ?: 0,
                dto.mix_info?.video_count ?: 0,
            ).firstOrNull { it > 0 } ?: 0,
            episodeTitlePrefix = dto.series_play_info?.item_title_prefix?.text?.trim().orEmpty(),
        )
    }

    private fun remotePlaybackProgressMs(dto: AwemeDto): Long {
        val durationMs = dto.video?.duration?.coerceAtLeast(0L) ?: 0L
        val candidates = buildList {
            dto.play_progress?.play_progress
                ?.takeIf { it > 0L }
                ?.let(::add)
            dto.history_info?.watched_duration
                ?.takeIf { it > 0L }
                ?.let(::add)
            parseProgressRate(dto.history_info?.play_progress)
                ?.takeIf { it in 0.0..1.0 }
                ?.times(durationMs)
                ?.toLong()
                ?.takeIf { it > 0L }
                ?.let(::add)
            parseProgressRate(dto.history_progress_rate)
                ?.takeIf { it in 0.0..1.0 }
                ?.times(durationMs)
                ?.toLong()
                ?.takeIf { it > 0L }
                ?.let(::add)
        }
        val progress = candidates.maxOrNull() ?: 0L
        return if (durationMs > 0L) {
            progress.coerceIn(0L, durationMs)
        } else {
            progress.coerceAtLeast(0L)
        }
    }

    private fun mapCollection(dto: MixInfoDto): VideoCollection? {
        val mixId = dto.mix_id.trim()
        if (mixId.isBlank()) return null
        val stats = dto.statis ?: dto.stats ?: dto.statistics
        val cover = dto.cover_url ?: dto.cover
        return VideoCollection(
            id = mixId,
            name = listOf(dto.mix_name, dto.name, dto.title)
                .firstOrNull { it.isNotBlank() }
                ?.trim()
                ?: "未命名合集",
            description = listOf(dto.desc, dto.mix_desc)
                .firstOrNull { it.isNotBlank() }
                .orEmpty()
                .trim(),
            coverUrl = cover?.url_list?.firstOrNull()?.let(::forceHttps),
            videoCount = stats?.updated_to_episode?.takeIf { it > 0 }
                ?: dto.aweme_count.takeIf { it > 0 }
                ?: dto.video_count.takeIf { it > 0 }
                ?: stats?.total?.takeIf { it > 0 }
                ?: 0,
            playCount = stats?.play_vv?.takeIf { it > 0L }
                ?: stats?.play_count
                ?: 0L,
        )
    }

    private fun mapUserProfile(dto: UserProfileDto): UserProfile = UserProfile(
        nickname = dto.nickname.trim().ifBlank { "抖音用户" },
        uniqueId = dto.unique_id.trim().ifBlank { dto.short_id.trim() },
        secUid = dto.sec_uid.trim(),
        avatarUrl = dto.avatar_thumb?.url_list?.firstOrNull()?.let(::forceHttps),
        followerCount = dto.follower_count,
        followingCount = dto.following_count,
        totalFavorited = dto.total_favorited,
        likingCount = dto.favoriting_count,
        signature = dto.signature.trim(),
        uid = dto.uid.trim(),
        followStatus = dto.follow_status,
    )

    private fun mapComment(dto: CommentDto): ShortComment? {
        val text = dto.text.trim()
        if (dto.cid.isBlank() || text.isBlank()) return null
        return ShortComment(
            id = dto.cid,
            text = text,
            nickname = dto.user?.nickname.orEmpty().trim().ifBlank { "抖音用户" },
            avatarUrl = dto.user?.avatar_thumb?.url_list?.firstOrNull()?.let(::forceHttps),
            likeCount = dto.digg_count,
            replyCount = dto.reply_comment_total,
            ipLabel = dto.ip_label.trim(),
        )
    }

    private fun mapDanmaku(dto: DanmakuDto): DanmakuMessage? {
        val text = dto.text.trim()
        if (text.isBlank()) return null
        return DanmakuMessage(
            id = dto.danmaku_id.ifBlank { "${dto.offset_time}-$text" },
            text = text,
            offsetMs = dto.offset_time.coerceAtLeast(0),
        )
    }

    private fun mapShortDrama(dto: SeriesInfoDto): ShortDrama? {
        val id = dto.series_id.trim()
        val authorSecUid = dto.author?.sec_uid?.trim().orEmpty()
        if (id.isBlank() || authorSecUid.isBlank()) return null
        val stats = dto.stats
        return ShortDrama(
            id = id,
            name = listOf(dto.series_name, dto.real_name)
                .firstOrNull { it.isNotBlank() }
                ?.trim()
                ?: "未命名短剧",
            description = dto.desc.trim(),
            coverUrl = dto.cover_url?.url_list?.firstOrNull()?.let(::forceHttps),
            episodeCount = stats?.total_episode?.takeIf { it > 0 }
                ?: stats?.updated_to_episode
                ?: 0,
            statusText = dto.status?.status_desc.orEmpty().trim(),
            playCount = stats?.play_vv ?: 0L,
            authorName = dto.author?.nickname.orEmpty().trim(),
            authorSecUid = authorSecUid,
            authorAvatarUrl = dto.author?.avatar_thumb?.url_list?.firstOrNull()?.let(::forceHttps),
        )
    }

    private fun forceHttps(url: String): String = when {
        url.startsWith("http://") -> "https://" + url.removePrefix("http://")
        else -> url
    }

    companion object {
        private const val DANMAKU_MAX_PAGES = 200
        private const val DANMAKU_LIST_PAGE_SIZE = 200
        private const val DANMAKU_PAGE_DELAY_MS = 80L
        const val USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val WEB_HOST = "https://www.douyin.com"
        private const val WRITE_HOST = "https://www-hj.douyin.com"
        private const val DOUYIN_WEB_COOKIE_URL = "https://www.douyin.com"
        private const val IES_HOST = "https://www.iesdouyin.com"
        private const val JINGXUAN_THEATER_MODULE_ID = "3003101"
        private const val JINGXUAN_THEATER_TAG_ID = "300214"
        private val WEB_SEARCH_PARAMS = mapOf(
            "device_platform" to "webapp",
            "aid" to "6383",
            "channel" to "channel_pc_web",
        )
        private val FORM_MEDIA_TYPE = "application/x-www-form-urlencoded".toMediaType()
        private const val CSRF_TOKEN_TTL_MS = 5 * 60_000L
        private const val WRITE_CALL_TIMEOUT_SECONDS = 20L
    }
}

internal fun JsonElement?.asHasMore(): Boolean {
    val primitive = this as? JsonPrimitive ?: return false
    if (primitive.isString) {
        return primitive.content == "1" ||
            primitive.content.equals("true", ignoreCase = true)
    }
    return primitive.booleanOrNull == true || primitive.intOrNull == 1
}

internal fun SeriesInfoDto.isAiDrama(json: Json): Boolean {
    val extendedIcp = extra?.let {
        (runCatching { json.parseToJsonElement(it) }.getOrNull() as? JsonObject)
            ?.get("series_icp") as? JsonObject
    }
    val flag = series_icp?.get("is_ai")
        ?: (extendedIcp?.get("1128") as? JsonObject)?.get("is_ai")
        ?: extendedIcp?.get("is_ai")
    return flag.asHasMore()
}

private val AI_DRAMA_KEYWORDS = listOf(
    "ai短剧",
    "ai漫剧",
    "ai剧",
    "ai短片",
    "ai剧情",
    "ai动画",
    "ai创作",
    "即梦",
    "aigc",
    "seedance",
    "oiioii",
    "libtv",
    "可灵",
    "vidu",
)

private val NON_DRAMA_KEYWORDS = listOf(
    "翻唱",
    "歌单",
    "演唱会",
    "串烧",
)

internal fun AwemeDto.isAiDramaCandidate(json: Json): Boolean {
    val combined = buildString {
        append(desc)
        append(' ')
        append(mix_info?.mix_name.orEmpty())
        append(' ')
        append(series_info?.series_name.orEmpty())
        text_extra.orEmpty().forEach { extra ->
            extra.hashtag_name?.let { tag ->
                append(' ')
                append(tag)
            }
        }
    }.lowercase()
    if (NON_DRAMA_KEYWORDS.any(combined::contains)) return false
    if (series_info?.isAiDrama(json) == true || is_aigc_media) return true
    return AI_DRAMA_KEYWORDS.any(combined::contains)
}

internal fun accountUidParam(uid: String): String =
    MessageDigest.getInstance("MD5")
        .digest(uid.trim().toByteArray(Charsets.UTF_8))
        .joinToString("") { byte -> "%02x".format(byte) }

class ApiException(message: String) : Exception(message)
