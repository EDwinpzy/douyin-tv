package com.dongpiandi.douyintv.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.SystemClock
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.dongpiandi.douyintv.ui.screens.DramaGridScreen
import com.dongpiandi.douyintv.ui.screens.LoginScreen
import com.dongpiandi.douyintv.ui.screens.ShortsScreen
import com.dongpiandi.douyintv.ui.components.AuthorProfileSidebar
import com.dongpiandi.douyintv.ui.components.MyHomeSidebar
import com.dongpiandi.douyintv.ui.components.SearchOverlay
import com.dongpiandi.douyintv.ui.components.SeriesPlaylistSidebar
import com.dongpiandi.douyintv.performance.DevicePerformanceProfile
import com.dongpiandi.douyintv.performance.LocalDevicePerformanceProfile
import com.dongpiandi.douyintv.ui.theme.Accent
import com.dongpiandi.douyintv.ui.theme.FocusRing
import com.dongpiandi.douyintv.ui.theme.Ink
import com.dongpiandi.douyintv.ui.theme.Panel
import com.dongpiandi.douyintv.ui.theme.TextPrimary
import com.dongpiandi.douyintv.ui.theme.TextSecondary

@Composable
fun DouyinTvApp(viewModel: MainViewModel) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val activity = context.findActivity()
    val sidebarReturn = state.sidebarPlaybackReturn
    val dramaSeriesVisible = state.series.visible && state.series.dramaId.isNotBlank()
    var lastExitBackAtMs by remember { mutableLongStateOf(0L) }
    val performanceProfile = remember(context) {
        DevicePerformanceProfile.detect(context)
    }

    CompositionLocalProvider(
        LocalDevicePerformanceProfile provides performanceProfile,
    ) {
        BackHandler {
            when {
                state.search.visible -> viewModel.closeSearch()
                state.loginVisible -> viewModel.closeLogin()
                state.accountMenuVisible -> viewModel.closeAccountMenu()
                dramaSeriesVisible -> viewModel.closeSeriesPlaylist()
                state.authorVideos.visible -> viewModel.closeAuthorVideos()
                state.series.visible -> viewModel.closeSeriesPlaylist()
                state.tab == MainTab.SHORTS && state.engagement.visible ->
                    viewModel.closeComments()
                state.tab == MainTab.SHORTS && state.overlayVisible -> viewModel.hideOverlay()
                state.tab == MainTab.SHORTS &&
                    state.shorts.source.isSidebarPlayback &&
                    sidebarReturn != null -> viewModel.restoreSidebarFromPlayback()
                state.tab == MainTab.SHORTS && state.shorts.source.isSidebarPlayback ->
                    viewModel.returnToRecommendation()
                state.tab == MainTab.SHORTS &&
                    state.shorts.source == ShortsSource.SERIES &&
                    state.series.dramaId.isNotBlank() ->
                    viewModel.returnToDramaSeries()
                state.tab == MainTab.SHORTS &&
                    state.shorts.source == ShortsSource.SERIES ->
                    viewModel.returnToRecommendation()
                else -> {
                    val now = SystemClock.elapsedRealtime()
                    val shouldExit = lastExitBackAtMs > 0L &&
                        now - lastExitBackAtMs <= EXIT_BACK_INTERVAL_MS
                    if (shouldExit) {
                        activity?.finish()
                    } else {
                        lastExitBackAtMs = now
                        Toast.makeText(
                            context,
                            "再按一次返回键退出应用",
                            Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Ink),
        ) {
        when {
            state.loginVisible -> {
                LoginScreen(
                    isSessionCookie = viewModel::hasSessionCookie,
                    onLoggedIn = viewModel::completeLogin,
                    onClose = viewModel::closeLogin,
                )
            }

            state.tab == MainTab.SHORTS -> {
                ShortsScreen(
                    state = state.shorts,
                    engagement = state.engagement,
                    danmakuEnabled = state.danmakuEnabled,
                    overlayVisible = state.overlayVisible,
                    sidePanelVisible =
                        state.accountMenuVisible ||
                            state.authorVideos.visible ||
                            state.series.visible,
                    searchVisible = state.search.visible,
                    isLoggedIn = state.isLoggedIn,
                    onSelectTab = viewModel::selectTab,
                    onAccountClick = { viewModel.showAccountMenu() },
                    onHistoryClick = {
                        if (state.isLoggedIn) {
                            viewModel.showAccountMenu(MyHomeTab.HISTORY)
                        } else {
                            viewModel.openLogin()
                        }
                    },
                    onSearchClick = viewModel::openSearch,
                    onShowOverlay = viewModel::showOverlay,
                    onHideOverlay = viewModel::hideOverlay,
                    onPrevious = viewModel::previousShort,
                    onNext = viewModel::nextShort,
                    onTogglePause = viewModel::toggleShortPause,
                    onEnded = viewModel::onShortEnded,
                    onPlaybackError = viewModel::onShortPlaybackError,
                    onRefresh = viewModel::refreshShorts,
                    onPrepareEngagement = viewModel::prepareEngagement,
                    onOpenComments = viewModel::openComments,
                    onCloseComments = viewModel::closeComments,
                    onLoadMoreComments = viewModel::loadMoreComments,
                    onRetryComments = viewModel::retryComments,
                    favoriteIds = state.favorites.ids,
                    favoritePendingIds = state.favorites.pendingIds,
                    onToggleFavorite = viewModel::toggleFavorite,
                    watchLaterIds = state.watchLater.ids,
                    watchLaterPendingIds = state.watchLater.pendingIds,
                    watchLaterError = state.watchLater.actionError,
                    onToggleWatchLater = viewModel::toggleWatchLater,
                    seriesLoading = state.series.loading &&
                        state.series.videoId == state.shorts.current?.id,
                    seriesError = state.series.error
                        ?.takeIf { state.series.videoId == state.shorts.current?.id },
                    onPlaySeries = { viewModel.openSeriesPlaylist() },
                    onOpenAuthor = viewModel::openAuthorVideos,
                    onPlaybackProgress = viewModel::recordPlaybackProgress,
                    onPlaybackResumeConsumed = viewModel::consumePlaybackResume,
                )
            }

            else -> {
                DramaGridScreen(
                    state = state.dramas,
                    isLoggedIn = state.isLoggedIn,
                    onSelectTab = viewModel::selectTab,
                    onAccountClick = { viewModel.showAccountMenu() },
                    onSearchClick = viewModel::openSearch,
                    onOpenDrama = viewModel::openShortDrama,
                    onFocusDrama = viewModel::rememberDramaFocus,
                    onFocusRestored = viewModel::consumeDramaFocusRestore,
                    onRetry = { viewModel.loadShortDramas(reset = true) },
                    onLoadMore = { viewModel.loadShortDramas(reset = false) },
                    focusEnabled = !state.accountMenuVisible &&
                        !state.search.visible &&
                        !state.authorVideos.visible &&
                        !state.series.visible,
                )
            }
        }

            if (state.accountMenuVisible) {
            MyHomeSidebar(
                selectedTab = state.myHomeTab,
                isLoggedIn = state.isLoggedIn,
                onLogin = viewModel::startLogin,
                accountChecking = state.accountChecking,
                profile = state.myProfile,
                history = state.history,
                accountHistory = state.accountHistory,
                watchLater = state.watchLater,
                favorites = state.favorites.videos,
                favoriteProgress = state.favorites.progress,
                favoritesLoading = state.favorites.loading,
                favoritesLoadingMore = state.favorites.loadingMore,
                favoritesError = state.favorites.error,
                favoritesHasMore = state.favorites.hasMore,
                onTabSelected = viewModel::selectMyHomeTab,
                onClose = viewModel::closeAccountMenu,
                onRetryHistory = viewModel::retryAccountHistory,
                onLoadMoreHistory = viewModel::loadMoreAccountHistory,
                onRetryWatchLater = viewModel::retryWatchLater,
                onLoadMoreWatchLater = viewModel::loadMoreWatchLater,
                onRetryMyVideos = viewModel::retryMyProfile,
                onLoadMoreMyVideos = viewModel::loadMoreMyVideos,
                onRetryFavorites = viewModel::retryFavorites,
                onLoadMoreFavorites = viewModel::loadMoreFavorites,
                onPlayHistory = viewModel::playHistoryVideo,
                onPlayWatchLater = viewModel::playWatchLater,
                onPlayFavorite = viewModel::playFavorite,
                onPlayMyVideo = viewModel::playMyVideo,
                onLogout = viewModel::logout,
                currentVideoId = state.shorts.current?.id,
                restoreFocusVideoId = sidebarReturn
                    ?.takeIf { it.kind == SidebarKind.MY_HOME }
                    ?.videoId,
                onFocusRestored = viewModel::consumeSidebarPlaybackReturn,
            )
        }

            if (state.authorVideos.visible && !dramaSeriesVisible) {
            AuthorProfileSidebar(
                profile = state.authorVideos.profile,
                fallbackName = state.authorVideos.authorName,
                fallbackAvatarUrl = state.authorVideos.authorAvatarUrl,
                profileLoading = state.authorVideos.profileLoading,
                profileError = state.authorVideos.profileError,
                videos = state.authorVideos.videos,
                progressByVideoId = state.authorVideos.progress,
                loading = state.authorVideos.loading,
                loadingMore = state.authorVideos.loadingMore,
                error = state.authorVideos.error,
                hasMore = state.authorVideos.hasMore,
                collections = state.authorVideos.collections,
                collectionsLoaded = state.authorVideos.collectionsLoaded,
                collectionsLoading = state.authorVideos.collectionsLoading,
                collectionsLoadingMore = state.authorVideos.collectionsLoadingMore,
                collectionsError = state.authorVideos.collectionsError,
                collectionsHasMore = state.authorVideos.collectionsHasMore,
                openingCollectionId = state.authorVideos.openingCollectionId,
                currentVideoId = state.shorts.current?.id,
                onClose = viewModel::closeAuthorVideos,
                onTabSelected = viewModel::selectAuthorTab,
                onRetryProfile = viewModel::retryAuthorProfile,
                onRetryVideos = viewModel::retryAuthorVideos,
                onLoadMore = viewModel::loadMoreAuthorVideos,
                onPlay = viewModel::playAuthorVideo,
                onRetryCollections = viewModel::retryAuthorCollections,
                onLoadMoreCollections = viewModel::loadMoreAuthorCollections,
                onPlayCollection = viewModel::playAuthorCollection,
                restoreTab = sidebarReturn
                    ?.takeIf { it.kind == SidebarKind.AUTHOR }
                    ?.authorTab,
                restoreFocusVideoId = sidebarReturn
                    ?.takeIf { it.kind == SidebarKind.AUTHOR }
                    ?.videoId,
                restoreFocusCollectionId = sidebarReturn
                    ?.takeIf { it.kind == SidebarKind.AUTHOR }
                    ?.collectionId,
                onFocusRestored = viewModel::consumeSidebarPlaybackReturn,
            )
            }

            if (state.search.visible) {
                SearchOverlay(
                    state = state.search,
                    onQueryChange = viewModel::updateSearchQuery,
                    onSubmit = viewModel::submitSearch,
                    onClose = viewModel::closeSearch,
                    onRetry = viewModel::retrySearch,
                    onLoadMore = viewModel::loadMoreSearch,
                    onPlay = viewModel::playSearchResult,
                )
            }

            if (state.series.visible) {
                SeriesPlaylistSidebar(
                    title = state.series.title.orEmpty(),
                    videos = state.series.videos,
                    progressByVideoId = state.series.progress,
                    currentVideoId = if (state.series.dramaId.isNotBlank()) {
                        state.series.focusVideoId
                    } else {
                        state.shorts.current?.id
                    },
                    loading = state.series.loading,
                    error = state.series.error,
                    onClose = viewModel::closeSeriesPlaylist,
                    onRetry = {
                        if (state.series.dramaId.isNotBlank()) {
                            viewModel.retryDramaEpisodes()
                        } else {
                            viewModel.openSeriesPlaylist(force = true)
                        }
                    },
                    onPlay = viewModel::playSeriesEpisode,
                )
            }
        }
    }
}

private const val EXIT_BACK_INTERVAL_MS = 2_000L

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}
