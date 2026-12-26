package com.concept.music.ui.components

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.concept.music.data.model.Song
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * 滑动感知的静默微批次渐进加载器（Scroll-Aware Silent Micro-Batch Progressive Loader）：
 * 1. 首屏瞬时呈现：队列到达瞬间仅挂载前 [initialBatchSize] 首（默认 15 首，刚好铺满首屏 + 预取缓冲），消除百首/五百首同时挂载带来的首帧卡顿。
 * 2. 静默微批次推进：后台按每批 [microBatchSize] 首（默认 10 首）的小粒度持续向 UI 列表静默追加，直至全量队列 100% 加载完毕。
 * 3. 滑动零掉帧保护：当用户手指正在滑动或惯性滚屏（`listState.isScrollInProgress == true`）且距离已渲染末尾尚有充足余量（> [bottomPreloadThreshold] 首）时，
 *    自动挂起列表追加，避免滚屏途中触发 LazyLayout 重测算导致掉帧；一旦滑动停歇或接近底部则立即无缝补齐。
 * 4. 增量分页无缝衔接：当后台分页拉取使 [sourceSongs] 从 100 首增长至 200/300/500 首时，自动保持已渲染进度并继续以 10 首微批次静默推进，绝不闪烁或重置。
 */
@Composable
fun rememberProgressiveSongList(
    sourceSongs: List<Song>,
    listState: LazyListState,
    resetKey: Any? = Unit,
    initialBatchSize: Int = 60,
    microBatchSize: Int = 100,
    frameIntervalMs: Long = 96L,
    bottomPreloadThreshold: Int = 24,
    minVisibleCount: Int = 0
): State<List<Song>> {
    val latestSource by rememberUpdatedState(sourceSongs)
    val effectiveInitial = maxOf(initialBatchSize, 200)
    val effectiveBatch = maxOf(microBatchSize, 200)
    val currentFirstIdentity = sourceSongs.firstOrNull()?.let { (it.id + "|" + it.hash).hashCode() } ?: 0
    val lastSmallListCountRef = remember(resetKey, currentFirstIdentity) { IntArray(1) }
    var renderedCount by remember(resetKey, currentFirstIdentity) {
        mutableIntStateOf(
            if (sourceSongs.size <= 500) sourceSongs.size
            else maxOf(effectiveInitial, minVisibleCount).coerceAtMost(sourceSongs.size)
        )
    }

    // 500 首以内 LazyColumn 原生仅组合与测量可视区 8~12 行，直接透传避免每 96ms 切片触发无意义重组；
    // 同时在分支之前保留 renderedCount 状态并同步推进，确保分页累计突破 500 首时单调不减，绝不回跳至 200 行。
    if (sourceSongs.size <= 500) {
        lastSmallListCountRef[0] = sourceSongs.size
        LaunchedEffect(resetKey, currentFirstIdentity, sourceSongs.size) {
            renderedCount = maxOf(renderedCount, sourceSongs.size).coerceAtMost(latestSource.size)
        }
        return rememberUpdatedState(sourceSongs)
    }

    LaunchedEffect(minVisibleCount, sourceSongs.size) {
        if (minVisibleCount > renderedCount) {
            renderedCount = minVisibleCount.coerceAtMost(latestSource.size)
        }
    }

    LaunchedEffect(resetKey, sourceSongs.size, currentFirstIdentity) {
        val total = latestSource.size
        if (total == 0) {
            renderedCount = 0
            return@LaunchedEffect
        }
        val smallFloor = maxOf(lastSmallListCountRef[0], minVisibleCount).coerceAtMost(total)
        if (renderedCount < smallFloor) {
            renderedCount = smallFloor
        }
        if (renderedCount > total) {
            renderedCount = total
        } else if (renderedCount < effectiveInitial && total > renderedCount) {
            renderedCount = total.coerceAtMost(effectiveInitial)
        }
        while (renderedCount < latestSource.size) {
            if (listState.isScrollInProgress) {
                val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
                val currentCap = renderedCount
                if (lastVisible < currentCap - bottomPreloadThreshold) {
                    snapshotFlow {
                        !listState.isScrollInProgress ||
                            (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= currentCap - bottomPreloadThreshold
                    }.first { it }
                }
            }
            delay(frameIntervalMs)
            val newTotal = latestSource.size
            if (renderedCount < newTotal) {
                renderedCount = (renderedCount + effectiveBatch).coerceAtMost(newTotal)
            }
        }
    }

    return remember(sourceSongs, minVisibleCount) {
        derivedStateOf {
            val total = sourceSongs.size
            val cap = maxOf(renderedCount, lastSmallListCountRef[0], minVisibleCount).coerceIn(0, total)
            if (cap >= total) {
                sourceSongs
            } else {
                sourceSongs.subList(0, cap)
            }
        }
    }
}
