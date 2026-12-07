package com.mynote.app.ui.freewriting

import androidx.compose.ui.text.input.TextFieldValue
import java.util.Locale

/**
 * 自由写作的纯逻辑：可见窗口、追加校验、噪声预览、计时格式与时长校验。
 *
 * 可见窗口只保留「最后一个换行之后」的内容，且最多 [MAX_VISIBLE_CHARS] 字；
 * 隐藏边界只会前进，不会因为用户移动光标而回退。
 */
object FreewritingRules {

    /** 输入区最多保留的可见字符数（当前行过长时只留末尾这么多）。 */
    const val MAX_VISIBLE_CHARS = 80

    /** 噪声预览最多展示的隐藏字符数。 */
    const val PREVIEW_CHARS = 240

    const val MIN_CUSTOM_MINUTES = 1
    const val MAX_CUSTOM_MINUTES = 120

    /** 噪声字形：刻意避开常见中文与标点，避免看起来像正文。 */
    private const val MASK_GLYPHS = "▓▒░█▚▞▙▟"

    fun isValidMinutes(minutes: Int): Boolean = minutes in MIN_CUSTOM_MINUTES..MAX_CUSTOM_MINUTES

    /**
     * 计算隐藏边界：取「旧边界 / 最后一个换行之后 / 全文末尾 80 字」三者最大。
     * IME 组合输入期间不推进窗口，避免把正在组合的拼音藏掉。
     */
    fun committedLengthAfter(
        fullText: String,
        currentCommitted: Int,
        composing: Boolean = false
    ): Int {
        if (composing) return currentCommitted.coerceIn(0, fullText.length)
        val lineStart = fullText.lastIndexOf('\n') + 1
        val capped = (fullText.length - MAX_VISIBLE_CHARS).coerceAtLeast(0)
        return maxOf(currentCommitted, lineStart, capped).coerceIn(0, fullText.length)
    }

    /** 一次可见行编辑的结果：新的完整正文、新的隐藏边界、新的可见文本。 */
    data class FreewritingEdit(
        val fullText: String,
        val committedLength: Int,
        val visibleText: String
    )

    /**
     * 把可见行的一次输入合并回完整正文，并推进隐藏边界。
     * 输入区只改可见后缀，隐藏前缀原样保留；组合输入期间窗口不推进。
     */
    fun applyVisibleEdit(
        fullText: String,
        committedLength: Int,
        visible: String,
        composing: Boolean
    ): FreewritingEdit {
        val safeCommitted = committedLength.coerceIn(0, fullText.length)
        val newFull = fullText.substring(0, safeCommitted) + visible
        val newCommitted = committedLengthAfter(newFull, safeCommitted, composing)
        return FreewritingEdit(
            fullText = newFull,
            committedLength = newCommitted,
            visibleText = newFull.substring(newCommitted)
        )
    }

    /**
     * 是否允许这次输入：
     * - 文本没变（只是移动光标）允许；
     * - 只在末尾追加允许；
     * - IME 组合区内的替换允许（拼音 -> 汉字会变短）；
     * - 删除、选中替换、任意修改已有文本拒绝。
     */
    fun allowEdit(old: TextFieldValue, new: TextFieldValue): Boolean {
        if (new.text == old.text) return true
        if (new.text.startsWith(old.text)) return true
        val composition = old.composition ?: return false
        if (composition.start < 0 || composition.end > old.text.length ||
            composition.start > composition.end
        ) {
            return false
        }
        val prefix = old.text.substring(0, composition.start)
        val suffix = old.text.substring(composition.end)
        return new.text.length >= prefix.length + suffix.length &&
            new.text.startsWith(prefix) &&
            new.text.endsWith(suffix)
    }

    /**
     * 把隐藏内容变成等长噪声：保留换行，其余字符用固定字形按 [seed] 映射，
     * 同一段内容每次渲染结果一致，不会闪烁。
     */
    fun maskPreview(hidden: String, seed: Long, maxChars: Int = PREVIEW_CHARS): String {
        if (hidden.isEmpty() || maxChars <= 0) return ""
        val start = (hidden.length - maxChars).coerceAtLeast(0)
        val source = hidden.substring(start)
        val builder = StringBuilder(source.length)
        source.forEachIndexed { index, char ->
            if (char == '\n') {
                builder.append(char)
            } else {
                val slot = Math.floorMod(
                    seed + index * 31L + char.code,
                    MASK_GLYPHS.length.toLong()
                ).toInt()
                builder.append(MASK_GLYPHS[slot])
            }
        }
        return builder.toString()
    }

    fun remainingMs(durationMs: Long, elapsedMs: Long): Long =
        (durationMs - elapsedMs).coerceAtLeast(0L)

    /** 倒计时格式 mm:ss；秒数向下取整，到点显示 00:00。 */
    fun formatRemaining(remainingMs: Long): String {
        val totalSeconds = remainingMs.coerceAtLeast(0L) / 1000
        return String.format(Locale.US, "%02d:%02d", totalSeconds / 60, totalSeconds % 60)
    }
}
