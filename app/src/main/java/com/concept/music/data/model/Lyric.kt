package com.concept.music.data.model

import androidx.compose.runtime.Immutable

@Immutable
data class LyricWord(
    val startTimeMs: Long,
    val durationMs: Long,
    val text: String
) {
    @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
    fun sanitizeFromJson(): LyricWord = LyricWord(
        startTimeMs = startTimeMs,
        durationMs = durationMs,
        text = ((text as Any?) as? String) ?: ""
    )
}

@Immutable
data class LyricLine(
    val startTimeMs: Long,
    val durationMs: Long,
    val text: String,
    val words: List<LyricWord> = emptyList(),
    val translation: String? = null,
    val phonetic: String? = null
) {
    val hasWordTiming: Boolean get() = words.isNotEmpty()

    /**
     * 当前行实际人声唱诵结束时间戳（毫秒）：
     * 优先取 KRC 最后一个字词的精确结束时间 (startTimeMs + durationMs)，否则取行级持续时长。
     */
    val effectiveEndTimeMs: Long
        get() = words.lastOrNull()?.let { (it.startTimeMs + it.durationMs).coerceAtLeast(startTimeMs) }
            ?: (startTimeMs + durationMs.coerceAtLeast(0L))

    @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
    fun sanitizeFromJson(): LyricLine {
        val rawWords = (words as Any?) as? Iterable<*>
        val cleanWords = rawWords?.filterIsInstance<LyricWord>()?.map { it.sanitizeFromJson() } ?: emptyList()
        return LyricLine(
            startTimeMs = startTimeMs,
            durationMs = durationMs,
            text = ((text as Any?) as? String) ?: "",
            words = cleanWords,
            translation = (translation as Any?) as? String,
            phonetic = (phonetic as Any?) as? String
        )
    }
}

enum class LyricInterludeKind {
    /** 前奏（歌曲开始到第一句歌词前的纯器乐段，默认 >= 3s） */
    PRELUDE,
    /** 句间间奏（两句唱词之间的鼓声、笛声、过门、吉他 Solo 等无歌词段，默认 >= 3s） */
    BREAK,
    /** 尾奏（最后一句唱词结束至歌曲结束的纯器乐段，默认 >= 5s） */
    OUTRO
}

/**
 * 持久化歌词展示时间轴节点：
 * 将原始人声唱词 ([Vocal]) 与自动探测到的前奏/句间间奏/尾奏 ([Interlude]) 统一编排进同一无缝时间流，
 * 既让三点成为歌词列表的常驻组成部分（无临时弹出/消失引起的布局跳动），又保持 [LyricData.lines] 原始数据纯净。
 */
@Immutable
sealed interface LyricTimelineItem {
    val stableKey: String
    val startTimeMs: Long
    val endTimeMs: Long
    val durationMs: Long get() = (endTimeMs - startTimeMs).coerceAtLeast(0L)

    @Immutable
    data class Vocal(
        val lyricLineIndex: Int,
        val line: LyricLine,
        override val endTimeMs: Long
    ) : LyricTimelineItem {
        override val startTimeMs: Long get() = line.startTimeMs
        override val stableKey: String get() = "vocal_${lyricLineIndex}_${line.startTimeMs}"
    }

    @Immutable
    data class Interlude(
        val interludeIndex: Int,
        val kind: LyricInterludeKind,
        override val startTimeMs: Long,
        override val endTimeMs: Long,
        /** 该间奏结束后即将开唱的下一句人声在 [LyricData.lines] 中的索引；尾奏时为 null */
        val nextVocalLineIndex: Int?
    ) : LyricTimelineItem {
        override val stableKey: String get() = "interlude_${interludeIndex}_${startTimeMs}"
    }
}

@Immutable
data class LyricTimeline(
    val items: List<LyricTimelineItem> = emptyList()
) {
    val isEmpty: Boolean get() = items.isEmpty()

    /**
     * O(log N) 二分查找当前播放时刻所处的时间轴节点索引（可能是 [LyricTimelineItem.Vocal] 或 [LyricTimelineItem.Interlude]）。
     */
    fun getItemIndexAt(positionMs: Long): Int {
        if (items.isEmpty() || positionMs < 0L) return -1
        var low = 0
        var high = items.size - 1
        var candidate = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val item = items[mid]
            if (item.startTimeMs <= positionMs) {
                candidate = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return candidate
    }

    /**
     * 计算指定间奏节点在 [positionMs] 处的严格连续归一化进度 [0f, 1f]。
     * 不在末尾 150ms 提前截断，确保第三颗圆点平滑走完 100% 后无缝滚动至下一句唱词。
     */
    fun getInterludeProgressAt(itemIndex: Int, positionMs: Long): Float {
        val item = items.getOrNull(itemIndex) as? LyricTimelineItem.Interlude ?: return 0f
        val dur = item.durationMs
        if (dur <= 0L) return if (positionMs >= item.startTimeMs) 1f else 0f
        return ((positionMs - item.startTimeMs).toFloat() / dur.toFloat()).coerceIn(0f, 1f)
    }

    /**
     * 返回严格大于 [positionMs] 的下一个时间轴切换边界时间戳（用于按边界休眠唤醒，消除非间奏期高频轮询）。
     */
    fun nextBoundaryMsAfter(positionMs: Long): Long? {
        if (items.isEmpty()) return null
        var low = 0
        var high = items.size - 1
        var answer: Long? = null
        while (low <= high) {
            val mid = (low + high) ushr 1
            val start = items[mid].startTimeMs
            if (start > positionMs) {
                answer = start
                high = mid - 1
            } else {
                low = mid + 1
            }
        }
        return answer
    }

    companion object {
        val Empty = LyricTimeline()
    }
}

@Immutable
data class LyricData(
    val lines: List<LyricLine> = emptyList(),
    val rawText: String = "",
    val isKrc: Boolean = false
) {
    @Transient
    private var _hasTranslationCache: Int = -1
    @Transient
    private var _hasPhoneticCache: Int = -1

    val hasTranslation: Boolean
        get() {
            val cached = _hasTranslationCache
            if (cached >= 0) return cached == 1
            val computed = lines.any { !it.translation.isNullOrBlank() }
            _hasTranslationCache = if (computed) 1 else 0
            return computed
        }

    val hasPhonetic: Boolean
        get() {
            val cached = _hasPhoneticCache
            if (cached >= 0) return cached == 1
            val computed = lines.any { !it.phonetic.isNullOrBlank() }
            _hasPhoneticCache = if (computed) 1 else 0
            return computed
        }

    fun getLineIndexAt(positionMs: Long): Int {
        if (lines.isEmpty()) return -1
        var low = 0
        var high = lines.size - 1
        var candidate = -1
        while (low <= high) {
            val mid = (low + high) ushr 1
            val line = lines[mid]
            if (line.startTimeMs <= positionMs) {
                candidate = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return candidate
    }

    /**
     * 计算当前播放位置是否处于「前奏等待」或「器乐间奏（≥ minGapMs 空白间隔）」区间：
     * - 若处于前奏或间奏区间且距离下一句开唱还有至少 150ms，返回归一化进度 [0f, 1f]；
     * - 否则返回 -1f。
     * 深度利用酷狗 KRC 歌词的逐字结束时间戳与行级持续时长 (durationMs) 精准识别人声空白期。
     */
    /**
     * O(1) 快速预判当前歌词行索引是否可能处于前奏（≥3s）或器乐间奏（≥ minGapMs）候选区间：
     * 供 UI 组件门控 120Hz `withFrameMillis` 帧循环，使 95% 以上的非间奏普通歌词时段完全零帧循环唤醒。
     */
    fun hasInterludeCandidateAt(
        currentIndex: Int,
        minGapMs: Long = 4000L
    ): Boolean {
        if (lines.isEmpty()) return false
        val firstStart = lines.first().startTimeMs
        if (currentIndex <= 0 && firstStart >= 3000L) return true
        val currentLine = lines.getOrNull(currentIndex) ?: return false
        val nextLine = lines.getOrNull(currentIndex + 1) ?: return false
        val vocalEndMs = when {
            currentLine.words.isNotEmpty() -> currentLine.effectiveEndTimeMs
            isKrc && currentLine.durationMs > 0L -> currentLine.startTimeMs + currentLine.durationMs
            else -> -1L
        }
        if (vocalEndMs <= currentLine.startTimeMs) return false
        return (nextLine.startTimeMs - vocalEndMs) >= minGapMs
    }

    fun getInterludeProgressAt(
        positionMs: Long,
        currentIndex: Int = getLineIndexAt(positionMs),
        minGapMs: Long = 4000L
    ): Float {
        if (lines.isEmpty() || positionMs < 0L) return -1f
        val firstStart = lines.first().startTimeMs
        // 1. 前奏区间 (Prelude)
        if (currentIndex < 0 || positionMs < firstStart) {
            if (firstStart >= 3000L && positionMs < firstStart - 150L) {
                return (positionMs.toFloat() / firstStart.toFloat()).coerceIn(0f, 1f)
            }
            return -1f
        }
        // 2. 行间器乐间奏区间 (Instrumental Interlude)
        val currentLine = lines.getOrNull(currentIndex) ?: return -1f
        val nextLine = lines.getOrNull(currentIndex + 1) ?: return -1f
        val vocalEndMs = when {
            currentLine.words.isNotEmpty() -> currentLine.effectiveEndTimeMs
            isKrc && currentLine.durationMs > 0L -> currentLine.startTimeMs + currentLine.durationMs
            else -> -1L
        }
        if (vocalEndMs <= currentLine.startTimeMs) return -1f
        val gapMs = nextLine.startTimeMs - vocalEndMs
        if (gapMs >= minGapMs && positionMs in vocalEndMs..(nextLine.startTimeMs - 150L)) {
            return ((positionMs - vocalEndMs).toFloat() / gapMs.toFloat()).coerceIn(0f, 1f)
        }
        return -1f
    }

    /**
     * 返回当前前奏或间奏距离下一句开唱的剩余秒数（向上取整），若不在前奏/间奏区间则返回 0。
     */
    fun getInterludeRemainingSecondsAt(
        positionMs: Long,
        currentIndex: Int = getLineIndexAt(positionMs),
        minGapMs: Long = 4000L
    ): Int {
        val progress = getInterludeProgressAt(positionMs, currentIndex, minGapMs)
        if (progress < 0f) return 0
        val nextStart = if (currentIndex < 0 || positionMs < lines.first().startTimeMs) {
            lines.first().startTimeMs
        } else {
            lines.getOrNull(currentIndex + 1)?.startTimeMs ?: return 0
        }
        val remainMs = (nextStart - positionMs).coerceAtLeast(0L)
        return ((remainMs + 999L) / 1000L).toInt()
    }

    /**
     * 自动分析整首歌曲的时间轴，构建包含「前奏 / 句间器乐间奏 / 尾奏」持久化节点的无缝歌词时间轴：
     * - 前奏 (PRELUDE)：第一句歌词起始时间 >= [minInterludeMs]（默认 3s）；
     * - 句间间奏 (BREAK)：
     *   1) KRC 逐字歌词优先取末字精确结束时间，或行级结束时间，空档 >= [minInterludeMs]（默认 3s）即生成间奏三点；
     *   2) 普通 LRC 歌词在相邻两句跨度 >= 9s 且扣除估算人声唱诵时长后仍留白 >= 3.5s 时智能推断生成间奏三点；
     * - 尾奏 (OUTRO)：当已知 [songDurationMs] 且最后一句人声结束后剩余纯伴奏 >= [minOutroMs]（默认 5s）时，在末尾追加尾奏三点。
     */
    fun buildTimeline(
        songDurationMs: Long = 0L,
        minInterludeMs: Long = DEFAULT_INTERLUDE_THRESHOLD_MS,
        minOutroMs: Long = DEFAULT_OUTRO_THRESHOLD_MS
    ): LyricTimeline {
        if (lines.isEmpty()) return LyricTimeline.Empty

        val safeMinInterlude = minInterludeMs.coerceAtLeast(1_500L)
        val safeMinOutro = minOutroMs.coerceAtLeast(2_000L)
        val result = ArrayList<LyricTimelineItem>(lines.size + 8)
        var interludeIdx = 0

        // 1. 前奏 (Prelude)
        val firstStart = lines.first().startTimeMs
        if (firstStart >= safeMinInterlude) {
            result.add(
                LyricTimelineItem.Interlude(
                    interludeIndex = interludeIdx++,
                    kind = LyricInterludeKind.PRELUDE,
                    startTimeMs = 0L,
                    endTimeMs = firstStart,
                    nextVocalLineIndex = 0
                )
            )
        }

        // 2. 逐句编排人声与句间间奏 (Vocal + Break)
        for (i in lines.indices) {
            val line = lines[i]
            val nextLine = lines.getOrNull(i + 1)

            val rawVocalEndMs: Long = when {
                line.words.isNotEmpty() -> {
                    val wordEnd = line.effectiveEndTimeMs
                    if (wordEnd > line.startTimeMs) wordEnd
                    else line.startTimeMs + line.durationMs.coerceAtLeast(0L)
                }
                isKrc && line.durationMs > 0L -> line.startTimeMs + line.durationMs
                nextLine != null -> {
                    // 普通 LRC 无逐字结束时间：当句间距 >= 9s 时按字数估算人声时长，智能识别长间奏
                    val rawSpan = nextLine.startTimeMs - line.startTimeMs
                    if (rawSpan >= 9_000L) {
                        val charCount = line.text.trim().length.coerceAtLeast(1)
                        val estimatedVocalMs = (charCount * 360L).coerceIn(2_200L, 6_000L)
                        val remainGap = rawSpan - estimatedVocalMs
                        if (remainGap >= maxOf(safeMinInterlude, 3_500L)) {
                            line.startTimeMs + estimatedVocalMs
                        } else {
                            nextLine.startTimeMs
                        }
                    } else {
                        nextLine.startTimeMs
                    }
                }
                else -> {
                    // 普通 LRC 最后一句：用于估算尾奏起点
                    val charCount = line.text.trim().length.coerceAtLeast(1)
                    val estimatedVocalMs = (charCount * 360L).coerceIn(2_500L, 6_000L)
                    line.startTimeMs + estimatedVocalMs
                }
            }

            if (nextLine != null) {
                val safeNextStart = maxOf(line.startTimeMs, nextLine.startTimeMs)
                val clampedVocalEnd = rawVocalEndMs.coerceIn(line.startTimeMs, safeNextStart)
                val gapMs = safeNextStart - clampedVocalEnd
                val hasBreak = clampedVocalEnd > line.startTimeMs && gapMs >= safeMinInterlude

                result.add(
                    LyricTimelineItem.Vocal(
                        lyricLineIndex = i,
                        line = line,
                        endTimeMs = if (hasBreak) clampedVocalEnd else safeNextStart
                    )
                )

                if (hasBreak) {
                    result.add(
                        LyricTimelineItem.Interlude(
                            interludeIndex = interludeIdx++,
                            kind = LyricInterludeKind.BREAK,
                            startTimeMs = clampedVocalEnd,
                            endTimeMs = safeNextStart,
                            nextVocalLineIndex = i + 1
                        )
                    )
                }
            } else {
                // 3. 最后一句与尾奏 (Outro)
                val clampedVocalEnd = if (songDurationMs > line.startTimeMs) {
                    rawVocalEndMs.coerceIn(line.startTimeMs, songDurationMs)
                } else {
                    rawVocalEndMs.coerceAtLeast(line.startTimeMs)
                }
                val outroGapMs = if (songDurationMs > clampedVocalEnd) songDurationMs - clampedVocalEnd else 0L
                val hasOutro = songDurationMs > 0L &&
                    clampedVocalEnd > line.startTimeMs &&
                    outroGapMs >= safeMinOutro

                result.add(
                    LyricTimelineItem.Vocal(
                        lyricLineIndex = i,
                        line = line,
                        endTimeMs = if (hasOutro) clampedVocalEnd else maxOf(clampedVocalEnd, songDurationMs)
                    )
                )

                if (hasOutro) {
                    result.add(
                        LyricTimelineItem.Interlude(
                            interludeIndex = interludeIdx++,
                            kind = LyricInterludeKind.OUTRO,
                            startTimeMs = clampedVocalEnd,
                            endTimeMs = songDurationMs,
                            nextVocalLineIndex = null
                        )
                    )
                }
            }
        }

        return LyricTimeline(items = result)
    }

    @Suppress("USELESS_CAST", "USELESS_ELVIS", "SENSELESS_COMPARISON")
    fun sanitizeFromJson(): LyricData {
        val rawLines = (lines as Any?) as? Iterable<*>
        val cleanLines = rawLines?.filterIsInstance<LyricLine>()?.map { it.sanitizeFromJson() } ?: emptyList()
        return LyricData(
            lines = cleanLines,
            rawText = ((rawText as Any?) as? String) ?: "",
            isKrc = isKrc
        )
    }

    companion object {
        const val DEFAULT_INTERLUDE_THRESHOLD_MS = 3_000L
        const val DEFAULT_OUTRO_THRESHOLD_MS = 5_000L
        val Empty = LyricData()
    }
}
