package com.dongpiandi.douyintv.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.dongpiandi.douyintv.model.ShortDrama
import com.dongpiandi.douyintv.ui.DramaListUiState
import com.dongpiandi.douyintv.ui.MainTab
import com.dongpiandi.douyintv.ui.components.HudHint
import com.dongpiandi.douyintv.ui.components.TopChrome
import com.dongpiandi.douyintv.ui.formatCount
import com.dongpiandi.douyintv.ui.theme.Accent
import com.dongpiandi.douyintv.ui.theme.FocusRing
import com.dongpiandi.douyintv.ui.theme.Ink
import com.dongpiandi.douyintv.ui.theme.Panel
import com.dongpiandi.douyintv.ui.theme.TextPrimary
import com.dongpiandi.douyintv.ui.theme.TextSecondary
import kotlinx.coroutines.delay

private const val DRAMA_LOAD_MORE_THRESHOLD = 6

@Composable
fun DramaGridScreen(
    state: DramaListUiState,
    isLoggedIn: Boolean,
    onSelectTab: (MainTab) -> Unit,
    onAccountClick: () -> Unit,
    onSearchClick: () -> Unit,
    onOpenDrama: (ShortDrama) -> Unit,
    onFocusDrama: (String) -> Unit,
    onFocusRestored: () -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    focusEnabled: Boolean = true,
) {
    val gridState = rememberLazyGridState()
    val requesters = remember { mutableStateMapOf<String, FocusRequester>() }
    val retryFocusRequester = remember { FocusRequester() }

    LaunchedEffect(
        state.dramas.isEmpty(),
        state.restoreFocusDramaId,
        focusEnabled,
    ) {
        if (!focusEnabled || state.dramas.isEmpty()) return@LaunchedEffect
        val targetId = state.restoreFocusDramaId
            ?: state.lastFocusedDramaId
            ?: state.dramas.first().id
        val targetIndex = state.dramas.indexOfFirst { it.id == targetId }.coerceAtLeast(0)
        val resolvedId = state.dramas[targetIndex].id
        gridState.scrollToItem(targetIndex)
        delay(180)
        runCatching { requesters[resolvedId]?.requestFocus() }
        if (state.restoreFocusDramaId != null) onFocusRestored()
    }

    LaunchedEffect(state.error, focusEnabled) {
        if (focusEnabled && state.error != null && state.dramas.isEmpty()) {
            delay(80)
            runCatching { retryFocusRequester.requestFocus() }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF10131B), Ink),
                ),
            ),
    ) {
        TopChrome(
            selectedTab = MainTab.DRAMA,
            isLoggedIn = isLoggedIn,
            onSelectTab = onSelectTab,
            onAccountClick = onAccountClick,
            onSearchClick = onSearchClick,
            focusEnabled = focusEnabled,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 30.dp, vertical = 8.dp),
            verticalAlignment = Alignment.Bottom,
        ) {
            Text(
                text = "热门短剧",
                color = TextPrimary,
                style = MaterialTheme.typography.headlineLarge,
            )
            Spacer(Modifier.weight(1f))
            if (state.dramas.isNotEmpty()) {
                HudHint("OK 进入博主主页的剧集列表")
            }
        }
        Spacer(Modifier.height(4.dp))

        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 30.dp),
        ) {
            val columnCount = if (maxWidth >= 800.dp) 6 else 5
            if (state.dramas.isNotEmpty()) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(columnCount),
                    state = gridState,
                    contentPadding = PaddingValues(bottom = 30.dp, top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    itemsIndexed(
                        items = state.dramas,
                        key = { _, drama -> drama.id },
                    ) { index, drama ->
                        val requester = remember(drama.id) {
                            FocusRequester().also { requesters[drama.id] = it }
                        }
                        DramaCard(
                            drama = drama,
                            focusRequester = requester,
                            focusEnabled = focusEnabled,
                            onFocus = {
                                onFocusDrama(drama.id)
                                if (
                                    state.hasMore &&
                                    index >= state.dramas.size - DRAMA_LOAD_MORE_THRESHOLD
                                ) {
                                    onLoadMore()
                                }
                            },
                            onClick = { onOpenDrama(drama) },
                        )
                    }
                    if (state.loadingMore) {
                        item(span = { GridItemSpan(maxLineSpan) }) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 12.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(28.dp),
                                    color = FocusRing,
                                )
                            }
                        }
                    }
                }
            }

            if (state.loading && state.dramas.isEmpty()) {
                CircularProgressIndicator(
                    modifier = Modifier.align(Alignment.Center),
                    color = FocusRing,
                )
            }

            state.error?.takeIf { focusEnabled && state.dramas.isEmpty() }?.let { error ->
                ErrorPanel(
                    message = error,
                    focusRequester = retryFocusRequester,
                    actionLabel = "重试",
                    onAction = onRetry,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
    }
}

@Composable
private fun DramaCard(
    drama: ShortDrama,
    focusRequester: FocusRequester,
    focusEnabled: Boolean,
    onFocus: () -> Unit,
    onClick: () -> Unit,
) {
    var focused by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Panel)
            .border(
                BorderStroke(
                    if (focused) 3.dp else 1.dp,
                    if (focused) FocusRing else Color.Transparent,
                ),
                RoundedCornerShape(16.dp),
            )
            .focusRequester(focusRequester)
            .onFocusChanged {
                focused = it.isFocused
                if (it.isFocused) onFocus()
            }
            .then(
                if (focusEnabled) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                },
            )
            .padding(4.dp),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(3f / 4f)
                .clip(RoundedCornerShape(12.dp))
                .background(Color(0xFF202635)),
        ) {
            drama.coverUrl?.let { cover ->
                AsyncImage(
                    model = cover,
                    contentDescription = drama.name,
                    modifier = Modifier.fillMaxSize(),
                    contentScale = ContentScale.Crop,
                )
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            0f to Color.Transparent,
                            0.62f to Color.Transparent,
                            1f to Color.Black.copy(alpha = 0.86f),
                        ),
                    ),
            )
            val badge = drama.statusText.ifBlank {
                if (drama.episodeCount > 0) "${drama.episodeCount}集" else ""
            }
            if (badge.isNotBlank()) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(7.dp),
                    color = Accent,
                    shape = RoundedCornerShape(7.dp),
                ) {
                    Text(
                        text = badge,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                        color = Color.White,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
            if (drama.playCount > 0L) {
                Text(
                    text = "${formatCount(drama.playCount)} 播放",
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(horizontal = 9.dp, vertical = 7.dp),
                    color = TextPrimary,
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        Text(
            text = drama.name,
            modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 7.dp),
            color = TextPrimary,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = "@${drama.authorName.ifBlank { "抖音短剧" }}",
            modifier = Modifier.padding(start = 6.dp, end = 6.dp, top = 2.dp, bottom = 6.dp),
            color = TextSecondary,
            style = MaterialTheme.typography.bodySmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
