package com.scheduleplan.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlin.math.abs

/** 虚拟重复次数：保证双向无限滚动，边界项始终可选择。 */
private const val REPEAT = 200

/**
 * 循环滚轮选择器：首尾叠加虚拟重复项实现无限滚动，
 * 中心项高亮，松手吸附到中心，选中索引取模映射真实值。
 */
@Composable
fun WheelPicker(
    items: List<String>,
    initialIndex: Int,
    onIndexChange: (Int) -> Unit,
    modifier: Modifier = Modifier,
    itemHeight: Dp = 42.dp
) {
    if (items.isEmpty()) return

    val itemHeightPx = with(LocalDensity.current) { itemHeight.toPx() }
    val count = items.size
    val initialVirtual = (REPEAT / 2) * count + initialIndex.coerceIn(0, count - 1)
    val virtualItems = remember(items) {
        List(count * REPEAT) { items[it % count] }
    }
    val listState: LazyListState = rememberLazyListState(initialVirtual)
    var settled by remember { mutableStateOf(false) }

    val currentVirtualIndex by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            if (info.visibleItemsInfo.isEmpty()) {
                0
            } else {
                val center = info.viewportStartOffset + info.viewportEndOffset / 2
                info.visibleItemsInfo.minBy { abs(it.offset + it.size / 2 - center) }.index
            }
        }
    }
    val currentIndex = currentVirtualIndex % count

    // 首次布局后把目标项精确放到视口中心
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.viewportSize.height }
            .filter { it > 0 }
            .first()
        val viewportHeight = listState.layoutInfo.viewportSize.height
        listState.scrollToItem(
            initialVirtual,
            -(viewportHeight / 2 - itemHeightPx / 2).toInt()
        )
        withFrameNanos { }
        settled = true
    }

    // 滚动中实时上报中心项（定位完成前不回调）
    LaunchedEffect(currentVirtualIndex) {
        if (settled) {
            onIndexChange(currentIndex)
        }
    }

    // 松手后吸附：把中心项精确移动到视口中心
    LaunchedEffect(listState) {
        snapshotFlow { listState.isScrollInProgress }
            .filter { !it }
            .collect {
                if (!settled) {
                    return@collect
                }
                withFrameNanos { }
                val info = listState.layoutInfo
                if (info.visibleItemsInfo.isEmpty()) {
                    return@collect
                }
                val center = info.viewportStartOffset + info.viewportEndOffset / 2
                val centerItem = info.visibleItemsInfo.minBy {
                    abs(it.offset + it.size / 2 - center)
                }
                val centerOffset = (info.viewportSize.height / 2 - centerItem.size / 2).toInt()
                if (abs(centerOffset - centerItem.offset) > 1) {
                    listState.animateScrollToItem(centerItem.index, -centerOffset)
                }
            }
    }

    Box(modifier = modifier) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            itemsIndexed(virtualItems) { index, item ->
                val isSelected = index == currentVirtualIndex
                Text(
                    text = item,
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(itemHeight)
                        .wrapContentHeight(Alignment.CenterVertically)
                )
            }
        }

        // 上下渐变遮罩
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(itemHeight * 2)
                .align(Alignment.TopCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            MaterialTheme.colorScheme.background,
                            Color.Transparent
                        )
                    )
                )
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(itemHeight * 2)
                .align(Alignment.BottomCenter)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color.Transparent,
                            MaterialTheme.colorScheme.background
                        )
                    )
                )
        )
        // 中心选中线
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .align(Alignment.Center)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.35f))
        )
    }
}
