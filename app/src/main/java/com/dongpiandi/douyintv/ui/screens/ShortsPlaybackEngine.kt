@file:androidx.media3.common.util.UnstableApi

package com.dongpiandi.douyintv.ui.screens

import android.content.Context
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Log
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.DefaultRendererCapabilitiesList
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.preload.DefaultPreloadManager
import androidx.media3.exoplayer.source.preload.TargetPreloadStatusControl
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import androidx.media3.exoplayer.upstream.DefaultAllocator
import androidx.media3.exoplayer.upstream.DefaultBandwidthMeter
import com.dongpiandi.douyintv.data.SessionStore
import com.dongpiandi.douyintv.model.ShortVideo
import com.dongpiandi.douyintv.network.DouyinMediaSourceFactory
import com.dongpiandi.douyintv.performance.DevicePerformanceProfile

/**
 * Plays one short at a time and hands the player the preload manager's already-buffered
 * source when the user switches. Reusing that source avoids a second download: while a short is
 * preloading, its media cache range stays write-locked and a separate player source would bypass
 * the cache.
 */
internal class ShortsPlaybackEngine(
    context: Context,
    private val profile: DevicePerformanceProfile = DevicePerformanceProfile.STANDARD,
) {
    private val appContext = context.applicationContext
    private val renderersFactory = DefaultRenderersFactory(appContext)
        .setEnableDecoderFallback(true)
    private val trackSelector = DefaultTrackSelector(appContext)
    private val bandwidthMeter = DefaultBandwidthMeter.Builder(appContext).build()
    private val allocator = DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE)
    private val loadControl = DefaultLoadControl.Builder()
        .setAllocator(allocator)
        .setBufferDurationsMs(
            profile.minBufferMs,
            profile.maxBufferMs,
            BUFFER_FOR_PLAYBACK_MS,
            BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
        )
        .setTargetBufferBytes(profile.targetBufferBytes)
        .build()
    private val mediaSourceFactory = DouyinMediaSourceFactory.create(
        context = appContext,
        referer = DOUYIN_REFERER,
        cookieHeader = SessionStore(appContext).cookieHeader(),
        cacheMedia = true,
    )
    private val managedItems = linkedMapOf<String, ManagedItem>()
    private var currentIndex = C.INDEX_UNSET
    private var activeMediaId: String? = null
    private var switchStartedAtMs = 0L
    private var switchUsedPreload = false
    private val playbackThread = HandlerThread("ShortsPlayback").apply { start() }

    val player: ExoPlayer
    private val preloadManager: DefaultPreloadManager

    init {
        val playbackLooper = playbackThread.looper
        player = ExoPlayer.Builder(appContext)
            .setRenderersFactory(renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .setBandwidthMeter(bandwidthMeter)
            .setPlaybackLooper(playbackLooper)
            .build()
            .apply {
                setHandleAudioBecomingNoisy(true)
                addAnalyticsListener(StartupLogger())
            }
        preloadManager = DefaultPreloadManager(
            TargetPreloadStatusControl<Int> { index ->
                ShortsPreloadPolicy.targetDurationMs(index - currentIndex)?.let { durationMs ->
                    DefaultPreloadManager.Status(
                        DefaultPreloadManager.Status.STAGE_LOADED_TO_POSITION_MS,
                        durationMs,
                    )
                }
            },
            mediaSourceFactory,
            trackSelector,
            bandwidthMeter,
            DefaultRendererCapabilitiesList.Factory(renderersFactory),
            allocator,
            playbackLooper,
        )
    }

    fun updatePreloadWindow(videos: List<ShortVideo>, index: Int) {
        if (videos.isEmpty() || index !in videos.indices) {
            clearPreloadWindow()
            return
        }
        currentIndex = index
        preloadManager.setCurrentPlayingIndex(index)

        val retainedIndices = ShortsPreloadPolicy.retainedIndices(
            currentIndex = index,
            size = videos.size,
            forwardCount = profile.preloadForwardCount,
        )
        val iterator = managedItems.iterator()
        while (iterator.hasNext()) {
            val item = iterator.next().value
            if (item.index !in retainedIndices || videos[item.index].id != item.videoId) {
                preloadManager.remove(item.mediaItem)
                iterator.remove()
            }
        }

        val previousIndex = index - 1
        if (previousIndex >= 0) {
            addPreloadItem(videos[previousIndex], previousIndex)
        }
        for (nextIndex in ShortsPreloadPolicy.forwardIndices(
            currentIndex = index,
            size = videos.size,
            forwardCount = profile.preloadForwardCount,
        )) {
            addPreloadItem(videos[nextIndex], nextIndex)
        }
        preloadManager.invalidate()
    }

    /**
     * Plays [video] from the start and returns whether a new source was handed to the player.
     * A preloaded source is reused when the preload manager still holds the same media item, so
     * the already buffered data is played instead of being downloaded a second time.
     */
    fun play(video: ShortVideo, urlIndex: Int): Boolean {
        val url = video.playUrls.getOrNull(urlIndex)?.takeIf(String::isNotBlank) ?: return false
        val mediaItem = mediaItem(video, url, urlIndex)
        if (mediaItem.mediaId == activeMediaId && player.playbackState != Player.STATE_IDLE) {
            return false
        }
        val preloaded = managedItems.remove(mediaItem.mediaId)
            ?.takeIf { it.mediaItem == mediaItem }
            ?.let { preloadManager.getMediaSource(it.mediaItem) }
        switchStartedAtMs = SystemClock.elapsedRealtime()
        switchUsedPreload = preloaded != null
        if (preloaded != null) {
            player.setMediaSource(preloaded)
        } else {
            player.setMediaItem(mediaItem)
        }
        activeMediaId = mediaItem.mediaId
        if (player.playbackState == Player.STATE_IDLE) {
            player.prepare()
        }
        return true
    }

    fun isPreloaded(video: ShortVideo, urlIndex: Int): Boolean {
        val url = video.playUrls.getOrNull(urlIndex)?.takeIf(String::isNotBlank) ?: return false
        val mediaItem = mediaItem(video, url, urlIndex)
        val managed = managedItems[mediaItem.mediaId] ?: return false
        return managed.mediaItem == mediaItem
    }

    fun stop() {
        activeMediaId = null
        player.stop()
        player.clearMediaItems()
    }

    fun release() {
        clearPreloadWindow()
        preloadManager.release()
        player.release()
        playbackThread.quitSafely()
    }

    private fun clearPreloadWindow() {
        currentIndex = C.INDEX_UNSET
        managedItems.values.forEach { preloadManager.remove(it.mediaItem) }
        managedItems.clear()
        preloadManager.invalidate()
    }

    private fun addPreloadItem(video: ShortVideo, index: Int) {
        val url = video.playUrls.firstOrNull()?.takeIf(String::isNotBlank) ?: return
        val mediaItem = mediaItem(video, url, urlIndex = 0)
        val existing = managedItems[mediaItem.mediaId]
        if (existing?.mediaItem == mediaItem && existing.index == index) return
        if (existing != null) {
            preloadManager.remove(existing.mediaItem)
        }
        preloadManager.add(mediaItem, index)
        managedItems[mediaItem.mediaId] = ManagedItem(mediaItem, video.id, index)
    }

    private fun mediaItem(video: ShortVideo, url: String, urlIndex: Int): MediaItem =
        MediaItem.Builder()
            .setMediaId("${video.id}:$urlIndex")
            .setUri(url)
            .build()

    private inner class StartupLogger : AnalyticsListener {
        override fun onRenderedFirstFrame(
            eventTime: AnalyticsListener.EventTime,
            output: Any,
            renderTimeMs: Long,
        ) {
            if (switchStartedAtMs == 0L) return
            if (Log.isLoggable(PERF_TAG, Log.DEBUG)) {
                Log.d(
                    PERF_TAG,
                    "firstFrame=${SystemClock.elapsedRealtime() - switchStartedAtMs}ms " +
                        "preloaded=$switchUsedPreload",
                )
            }
            switchStartedAtMs = 0L
        }
    }

    private data class ManagedItem(
        val mediaItem: MediaItem,
        val videoId: String,
        val index: Int,
    )

    private companion object {
        const val DOUYIN_REFERER = "https://www.douyin.com/"
        const val PERF_TAG = "ShortsPerf"
        const val BUFFER_FOR_PLAYBACK_MS = 500
        const val BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS = 1_500
    }
}
