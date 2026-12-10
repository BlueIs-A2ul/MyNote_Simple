package com.mynote.app.ui.notes

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 计算正文编辑区为了把光标露出来需要滚动到的目标位置（像素）。
 *
 * 键盘弹出/收起会改变可视高度，光标可能落到键盘下方；Compose 的单行文本滚动只在
 * 文本或选区变化时跟着光标走，视口变小时不会补一次。这里统一按「光标下边缘距可视
 * 底部至少 [marginPx]，上边缘距顶部至少 [marginPx]」计算，返回 null 表示无需滚动。
 */
internal fun cursorRevealTarget(
    cursorTopPx: Float,
    cursorBottomPx: Float,
    viewportHeightPx: Float,
    scrollOffsetPx: Int,
    maxScrollPx: Int,
    marginPx: Float
): Int? {
    if (viewportHeightPx <= 0f || maxScrollPx <= 0) return null
    val margin = marginPx.coerceIn(0f, viewportHeightPx / 4f)
    val visibleTop = scrollOffsetPx.toFloat()
    val visibleBottom = visibleTop + viewportHeightPx
    val target = when {
        cursorBottomPx > visibleBottom - margin -> cursorBottomPx - viewportHeightPx + margin
        cursorTopPx < visibleTop + margin -> cursorTopPx - margin
        else -> return null
    }
    val clamped = target.roundToInt().coerceIn(0, maxScrollPx)
    return if (abs(clamped - scrollOffsetPx) <= 1) null else clamped
}
