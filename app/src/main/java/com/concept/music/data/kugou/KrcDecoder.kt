package com.concept.music.data.kugou

import com.concept.music.data.model.LyricData
import com.concept.music.data.model.LyricLine
import com.concept.music.data.model.LyricWord
import java.io.ByteArrayOutputStream
import java.util.Base64
import java.util.zip.Inflater

object KrcDecoder {
    private val XOR_KEY = intArrayOf(64, 71, 97, 119, 94, 50, 116, 71, 81, 54, 49, 45, 206, 210, 110, 105)
    private const val MAX_DECOMPRESSED_BYTES = 2 * 1024 * 1024 // 2 MB 解压上限防炸弹
    // 复用线程局部 Inflater 与可扩展输出缓冲，彻底消除每次解码的 native zlib 分配/释放与 ByteArrayOutputStream 二次拷贝
    private val INFLATER_TL: ThreadLocal<Inflater> = ThreadLocal.withInitial { Inflater() }
    private val OUT_BUF_TL: ThreadLocal<ByteArray> = ThreadLocal.withInitial { ByteArray(16384) }

    internal fun unescapeLyricEntities(raw: String): String {
        val firstAmp = raw.indexOf('&')
        if (firstAmp < 0) return raw
        val len = raw.length
        val sb = StringBuilder(len)
        sb.append(raw, 0, firstAmp)
        var i = firstAmp
        while (i < len) {
            val ch = raw[i]
            if (ch == '&') {
                val semi = raw.indexOf(';', i + 1)
                if (semi > i + 1 && semi - i <= 7) {
                    val replacement = when {
                        raw.regionMatches(i, "&apos;", 0, 6) -> '\''
                        raw.regionMatches(i, "&#39;", 0, 5) -> '\''
                        raw.regionMatches(i, "&#x27;", 0, 6) -> '\''
                        raw.regionMatches(i, "&quot;", 0, 6) -> '"'
                        raw.regionMatches(i, "&#34;", 0, 5) -> '"'
                        raw.regionMatches(i, "&lt;", 0, 4) -> '<'
                        raw.regionMatches(i, "&gt;", 0, 4) -> '>'
                        raw.regionMatches(i, "&nbsp;", 0, 6) -> ' '
                        raw.regionMatches(i, "&amp;", 0, 5) -> '&'
                        else -> '\u0000'
                    }
                    if (replacement != '\u0000') {
                        sb.append(replacement)
                        i = semi + 1
                        continue
                    }
                }
            }
            sb.append(ch)
            i++
        }
        return sb.toString()
    }

    /**
     * 直接解码原始 KRC 二进制载荷（跳过多余 Base64 编解码），保留 2MB 解压炸弹防护与原生 Inflater 确定性释放。
     */
    fun decodeKrcBytes(rawBytes: ByteArray): String = decodeKrcBytesInternal(rawBytes, mutateInPlace = false)

    fun decodeKrc(base64Content: String): String {
        return try {
            val rawBytes = Base64.getMimeDecoder().decode(base64Content.trim())
            decodeKrcBytesInternal(rawBytes, mutateInPlace = true)
        } catch (_: Exception) {
            ""
        }
    }

    private fun decodeKrcBytesInternal(rawBytes: ByteArray, mutateInPlace: Boolean): String {
        return try {
            if (rawBytes.size <= 4) return ""
            // 校验 krc1 魔数头
            val isKrc1 = rawBytes[0] == 'k'.code.toByte() &&
                rawBytes[1] == 'r'.code.toByte() &&
                rawBytes[2] == 'c'.code.toByte() &&
                rawBytes[3] == '1'.code.toByte()
            if (!isKrc1) return ""

            val payloadLen = rawBytes.size - 4
            val workBuf: ByteArray
            val workOffset: Int
            if (mutateInPlace) {
                workBuf = rawBytes
                workOffset = 4
                for (i in 0 until payloadLen) {
                    workBuf[i + 4] = ((workBuf[i + 4].toInt() and 0xFF) xor XOR_KEY[i and 15]).toByte()
                }
            } else {
                workBuf = ByteArray(payloadLen)
                workOffset = 0
                for (i in 0 until payloadLen) {
                    workBuf[i] = ((rawBytes[i + 4].toInt() and 0xFF) xor XOR_KEY[i and 15]).toByte()
                }
            }

            val inflater = INFLATER_TL.get()!!
            inflater.reset()
            try {
                inflater.setInput(workBuf, workOffset, payloadLen)
                var outBuf = OUT_BUF_TL.get()!!
                var totalRead = 0
                while (!inflater.finished()) {
                    if (totalRead == outBuf.size) {
                        val nextCap = (outBuf.size * 2).coerceAtMost(MAX_DECOMPRESSED_BYTES + 1)
                        if (nextCap <= outBuf.size) {
                            throw IllegalStateException("KRC 解压体积超出安全上限")
                        }
                        outBuf = outBuf.copyOf(nextCap)
                        if (outBuf.size <= 131072) {
                            OUT_BUF_TL.set(outBuf)
                        }
                    }
                    val count = inflater.inflate(outBuf, totalRead, outBuf.size - totalRead)
                    if (count == 0) {
                        if (inflater.needsInput() || inflater.needsDictionary()) break
                        break
                    }
                    totalRead += count
                    if (totalRead > MAX_DECOMPRESSED_BYTES) {
                        throw IllegalStateException("KRC 解压体积超出安全上限")
                    }
                }
                String(outBuf, 0, totalRead, Charsets.UTF_8)
            } finally {
                inflater.reset()
            }
        } catch (_: Exception) {
            ""
        }
    }

    private fun parseSignedLong(s: String, start: Int, end: Int): Long {
        var idx = start
        var neg = false
        if (idx < end && s[idx] == '-') {
            neg = true
            idx++
        }
        var v = 0L
        while (idx < end) {
            v = v * 10L + (s[idx].code - '0'.code)
            idx++
        }
        return if (neg) -v else v
    }

    private fun parseUnsignedLong(s: String, start: Int, end: Int): Long {
        var v = 0L
        var idx = start
        while (idx < end) {
            v = v * 10L + (s[idx].code - '0'.code)
            idx++
        }
        return v
    }

    private fun stripAngleTagsAndTrim(s: String, start: Int, end: Int): String {
        val sb = StringBuilder(end - start)
        var i = start
        while (i < end) {
            val ch = s[i]
            if (ch == '<') {
                val close = s.indexOf('>', i + 1)
                if (close in (i + 2) until end) {
                    i = close + 1
                    continue
                }
            }
            sb.append(ch)
            i++
        }
        return sb.toString().trim()
    }

    private fun isAsciiDigit(ch: Char): Boolean = ch in '0'..'9'

    fun parseKrcText(text: String): LyricData {
        if (text.isBlank()) return LyricData()

        val (translations, phonetics) = extractKrcLanguageLayers(text)

        class ParsedKrcRow(
            val rawTimeIdx: Int,
            val startTimeMs: Long,
            val durationMs: Long,
            val text: String,
            val words: List<LyricWord>
        )

        val rows = ArrayList<ParsedKrcRow>(64)
        val lineTextBuilder = StringBuilder(64)
        var rawTimeLineIndex = 0
        val textLen = text.length
        var pos = 0

        while (pos < textLen) {
            var lineEnd = text.indexOf('\n', pos)
            if (lineEnd < 0) lineEnd = textLen
            var s = pos
            var e = lineEnd
            pos = lineEnd + 1
            if (e > s && text[e - 1] == '\r') e--
            while (s < e && text[s] <= ' ') s++
            while (e > s && text[e - 1] <= ' ') e--
            if (e - s < 5) continue
            // 快速识别 [start,dur]：以 '[' 开头且第 2 字符为数字，直接 O(1) 跳过全部元数据行
            if (text[s] != '[' || !isAsciiDigit(text[s + 1])) continue

            var cur = s + 1
            val startNumBegin = cur
            while (cur < e && isAsciiDigit(text[cur])) cur++
            if (cur == startNumBegin || cur >= e || text[cur] != ',') continue
            val startNumEnd = cur
            cur++ // skip ','

            val durNumBegin = cur
            while (cur < e && isAsciiDigit(text[cur])) cur++
            if (cur == durNumBegin || cur >= e || text[cur] != ']') continue
            val durNumEnd = cur
            val restStart = cur + 1

            val currentTimeIdx = rawTimeLineIndex++
            val lineStart = parseUnsignedLong(text, startNumBegin, startNumEnd)
            val lineDuration = parseUnsignedLong(text, durNumBegin, durNumEnd)

            // 单遍手写扫描 <offset,dur[,extra]>word，零正则与 MatchResult 分配
            var words: ArrayList<LyricWord>? = null
            lineTextBuilder.setLength(0)
            var wPos = restStart
            while (wPos < e) {
                val lt = text.indexOf('<', wPos)
                if (lt < 0 || lt >= e) break
                var p = lt + 1
                // 解析第 1 整数 (offset，可带负号)
                val offBegin = p
                if (p < e && text[p] == '-') p++
                val offDigitsStart = p
                while (p < e && isAsciiDigit(text[p])) p++
                if (p == offDigitsStart || p >= e || text[p] != ',') {
                    wPos = lt + 1
                    continue
                }
                val offEnd = p
                p++ // skip ','

                // 解析第 2 整数 (duration，可带负号)
                val wdBegin = p
                if (p < e && text[p] == '-') p++
                val wdDigitsStart = p
                while (p < e && isAsciiDigit(text[p])) p++
                if (p == wdDigitsStart || p >= e) {
                    wPos = lt + 1
                    continue
                }
                val wdEnd = p

                // 可选第 3 整数 (,extra)
                if (text[p] == ',') {
                    p++
                    if (p < e && text[p] == '-') p++
                    val extraDigitsStart = p
                    while (p < e && isAsciiDigit(text[p])) p++
                    if (p == extraDigitsStart || p >= e) {
                        wPos = lt + 1
                        continue
                    }
                }
                if (text[p] != '>') {
                    wPos = lt + 1
                    continue
                }
                val wordStart = p + 1
                val nextLt = text.indexOf('<', wordStart)
                val wordEnd = if (nextLt < 0 || nextLt > e) e else nextLt
                wPos = wordEnd

                if (wordEnd > wordStart) {
                    val rawWord = text.substring(wordStart, wordEnd)
                    val wordText = unescapeLyricEntities(rawWord)
                    if (wordText.isNotEmpty()) {
                        val offset = parseSignedLong(text, offBegin, offEnd)
                        val duration = parseSignedLong(text, wdBegin, wdEnd)
                        val list = words ?: ArrayList<LyricWord>(16).also { words = it }
                        list.add(LyricWord(lineStart + offset, duration, wordText))
                        lineTextBuilder.append(wordText)
                    }
                }
            }

            val wordList = words
            val lineText = if (wordList != null && wordList.isNotEmpty()) {
                lineTextBuilder.toString()
            } else {
                unescapeLyricEntities(stripAngleTagsAndTrim(text, restStart, e))
            }
            if (lineText.isNotEmpty()) {
                rows.add(
                    ParsedKrcRow(
                        rawTimeIdx = currentTimeIdx,
                        startTimeMs = lineStart,
                        durationMs = lineDuration,
                        text = lineText,
                        words = wordList ?: emptyList()
                    )
                )
            }
        }

        val totalTimeLines = rawTimeLineIndex
        val useRawTimeIndexForTrans = translations.size == totalTimeLines
        val useRawTimeIndexForPhonetic = phonetics.size == totalTimeLines
        val lines = ArrayList<LyricLine>(rows.size)
        for (i in 0 until rows.size) {
            val row = rows[i]
            val transIdx = if (useRawTimeIndexForTrans) row.rawTimeIdx else i
            val phoneticIdx = if (useRawTimeIndexForPhonetic) row.rawTimeIdx else i
            val translation = translations.getOrNull(transIdx)?.ifBlank { null }
            val phonetic = phonetics.getOrNull(phoneticIdx)?.ifBlank { null }
            lines.add(LyricLine(row.startTimeMs, row.durationMs, row.text, row.words, translation, phonetic))
        }

        lines.sortBy { it.startTimeMs }
        return LyricData(lines = lines, rawText = text, isKrc = true)
    }

    internal fun extractKrcLanguageLayers(text: String): Pair<List<String>, List<String>> {
        val tagIdx = text.indexOf("[language:")
        if (tagIdx < 0) return emptyList<String>() to emptyList()
        val valStart = tagIdx + 10
        val valEnd = text.indexOf(']', valStart)
        if (valEnd < 0) return emptyList<String>() to emptyList()
        val b64 = text.substring(valStart, valEnd).trim()
        if (b64.isEmpty()) return emptyList<String>() to emptyList()

        fun cleanLayerText(raw: String): String {
            val trimmed = unescapeLyricEntities(raw.trim())
            return if (trimmed == "//" || trimmed == "/") "" else trimmed
        }

        fun collapseSpacesFast(s: String): String {
            val len = s.length
            var hasMulti = false
            var prevWs = false
            for (i in 0 until len) {
                val ch = s[i]
                if (ch.isWhitespace()) {
                    if (prevWs || ch != ' ') {
                        hasMulti = true
                        break
                    }
                    prevWs = true
                } else {
                    prevWs = false
                }
            }
            if (!hasMulti) return s.trim()
            val sb = StringBuilder(len)
            prevWs = false
            for (i in 0 until len) {
                val ch = s[i]
                if (ch.isWhitespace()) {
                    if (sb.isNotEmpty() && !prevWs) {
                        sb.append(' ')
                        prevWs = true
                    }
                } else {
                    sb.append(ch)
                    prevWs = false
                }
            }
            if (sb.isNotEmpty() && sb[sb.length - 1] == ' ') sb.setLength(sb.length - 1)
            return sb.toString()
        }

        try {
            val padCount = (4 - b64.length % 4) % 4
            val padded = if (padCount == 0) b64 else b64 + "=".repeat(padCount)
            val decodedBytes = Base64.getMimeDecoder().decode(padded)
            val reader = com.google.gson.stream.JsonReader(
                java.io.InputStreamReader(java.io.ByteArrayInputStream(decodedBytes), Charsets.UTF_8)
            )
            reader.setStrictness(com.google.gson.Strictness.LENIENT)

            var translationLines: List<String>? = null
            var phoneticLines: List<String>? = null
            val joinBuf = StringBuilder(64)

            reader.beginObject()
            while (reader.hasNext()) {
                val topName = reader.nextName()
                if (topName == "content" && reader.peek() == com.google.gson.stream.JsonToken.BEGIN_ARRAY) {
                    reader.beginArray()
                    while (reader.hasNext()) {
                        if (reader.peek() != com.google.gson.stream.JsonToken.BEGIN_OBJECT) {
                            reader.skipValue()
                            continue
                        }
                        var typeVal = -1
                        var hasChinese = false
                        var multiTokenRowCount = 0
                        var nonEmptyRowCount = 0
                        var parsedRows: ArrayList<String>? = null

                        reader.beginObject()
                        while (reader.hasNext()) {
                            when (reader.nextName()) {
                                "type" -> {
                                    if (reader.peek() == com.google.gson.stream.JsonToken.NUMBER ||
                                        reader.peek() == com.google.gson.stream.JsonToken.STRING
                                    ) {
                                        typeVal = runCatching { reader.nextInt() }.getOrDefault(-1)
                                    } else {
                                        reader.skipValue()
                                    }
                                }
                                "lyricContent" -> {
                                    if (reader.peek() == com.google.gson.stream.JsonToken.BEGIN_ARRAY) {
                                        val rows = ArrayList<String>(64)
                                        reader.beginArray()
                                        while (reader.hasNext()) {
                                            when (reader.peek()) {
                                                com.google.gson.stream.JsonToken.BEGIN_ARRAY -> {
                                                    reader.beginArray()
                                                    joinBuf.setLength(0)
                                                    var arrSize = 0
                                                    var rowHasToken = false
                                                    while (reader.hasNext()) {
                                                        val rawTok = if (reader.peek() == com.google.gson.stream.JsonToken.STRING ||
                                                            reader.peek() == com.google.gson.stream.JsonToken.NUMBER
                                                        ) reader.nextString() else {
                                                            reader.skipValue(); ""
                                                        }
                                                        arrSize++
                                                        val trimmedTok = rawTok.trim()
                                                        if (trimmedTok.isNotEmpty() && trimmedTok != "//") {
                                                            rowHasToken = true
                                                            if (!hasChinese) {
                                                                for (ci in 0 until trimmedTok.length) {
                                                                    if (trimmedTok[ci] in '\u4e00'..'\u9fff') {
                                                                        hasChinese = true
                                                                        break
                                                                    }
                                                                }
                                                            }
                                                        }
                                                        val cleanedTok = cleanLayerText(trimmedTok)
                                                        if (cleanedTok.isNotEmpty()) {
                                                            if (joinBuf.isNotEmpty()) joinBuf.append(' ')
                                                            joinBuf.append(cleanedTok)
                                                        }
                                                    }
                                                    reader.endArray()
                                                    if (rowHasToken) {
                                                        nonEmptyRowCount++
                                                        if (arrSize > 1) multiTokenRowCount++
                                                    }
                                                    rows.add(
                                                        if (joinBuf.isEmpty()) "" else cleanLayerText(collapseSpacesFast(joinBuf.toString()))
                                                    )
                                                }
                                                com.google.gson.stream.JsonToken.STRING,
                                                com.google.gson.stream.JsonToken.NUMBER -> {
                                                    val rawItem = reader.nextString()
                                                    val s = rawItem.trim()
                                                    if (s.isNotEmpty() && s != "//") {
                                                        nonEmptyRowCount++
                                                        if (!hasChinese) {
                                                            for (ci in 0 until s.length) {
                                                                if (s[ci] in '\u4e00'..'\u9fff') {
                                                                    hasChinese = true
                                                                    break
                                                                }
                                                            }
                                                        }
                                                    }
                                                    rows.add(cleanLayerText(s))
                                                }
                                                else -> {
                                                    reader.skipValue()
                                                    rows.add("")
                                                }
                                            }
                                        }
                                        reader.endArray()
                                        parsedRows = rows
                                    } else {
                                        reader.skipValue()
                                    }
                                }
                                else -> reader.skipValue()
                            }
                        }
                        reader.endObject()

                        val rows = parsedRows
                        if (rows != null && rows.isNotEmpty()) {
                            val isMultiTokenPerLine = nonEmptyRowCount > 0 && multiTokenRowCount * 2 >= nonEmptyRowCount
                            when {
                                hasChinese && !isMultiTokenPerLine -> {
                                    if (translationLines == null || typeVal == 1) {
                                        translationLines = rows
                                    } else if (phoneticLines == null) {
                                        phoneticLines = rows
                                    }
                                }
                                !hasChinese || isMultiTokenPerLine || typeVal == 0 -> {
                                    if (phoneticLines == null || typeVal == 0) {
                                        phoneticLines = rows
                                    } else if (translationLines == null && hasChinese) {
                                        translationLines = rows
                                    }
                                }
                                typeVal == 1 -> {
                                    if (translationLines == null) translationLines = rows
                                }
                            }
                        }
                    }
                    reader.endArray()
                } else {
                    reader.skipValue()
                }
            }
            reader.endObject()
            return (translationLines ?: emptyList()) to (phoneticLines ?: emptyList())
        } catch (_: Exception) {
            return emptyList<String>() to emptyList()
        }
    }

    /**
     * 解析标准与扩展 LRC 文本：
     * 1. 支持单行多时间标签（如 `[00:15.00][01:30.00]副歌`）全量展开；
     * 2. 先按时间戳稳定排序，再合并相同时间戳的双语分离块（上半块原文 + 下半块译文），最后计算精确的每句持续时长。
     */
    fun parseLrcText(text: String): LyricData {
        if (text.isBlank()) return LyricData()

        class RawLrcEntry(val order: Int, val line: LyricLine)
        val rawParsed = ArrayList<RawLrcEntry>(64)
        var seqOrder = 0
        var tagTimes = LongArray(8)
        val textLen = text.length
        var pos = 0

        while (pos < textLen) {
            var lineEnd = text.indexOf('\n', pos)
            if (lineEnd < 0) lineEnd = textLen
            var s = pos
            var e = lineEnd
            pos = lineEnd + 1
            if (e > s && text[e - 1] == '\r') e--
            while (s < e && text[s] <= ' ') s++
            while (e > s && text[e - 1] <= ' ') e--
            // 最短合法标签如 [0:00] 至少 6 字符，且首字符必须为 '[' 后紧跟数字
            if (e - s < 6 || text[s] != '[' || !isAsciiDigit(text[s + 1])) continue

            var cur = s
            var tagCount = 0
            while (cur + 5 < e && text[cur] == '[') {
                var p = cur + 1
                // 1~2 位分钟
                if (!isAsciiDigit(text[p])) break
                var min = (text[p].code - '0'.code).toLong()
                p++
                if (p < e && isAsciiDigit(text[p])) {
                    min = min * 10L + (text[p].code - '0'.code)
                    p++
                }
                if (p + 2 >= e || text[p] != ':') break
                p++ // skip ':'
                // 严格 2 位秒
                if (!isAsciiDigit(text[p]) || !isAsciiDigit(text[p + 1])) break
                val sec = ((text[p].code - '0'.code) * 10 + (text[p + 1].code - '0'.code)).toLong()
                p += 2

                var ms = 0L
                if (p < e && text[p] == '.') {
                    p++
                    val fracStart = p
                    var fracVal = 0L
                    while (p < e && isAsciiDigit(text[p]) && p - fracStart < 3) {
                        fracVal = fracVal * 10L + (text[p].code - '0'.code)
                        p++
                    }
                    val fracLen = p - fracStart
                    if (fracLen == 0) break
                    ms = when (fracLen) {
                        1 -> fracVal * 100L
                        2 -> fracVal * 10L
                        else -> fracVal
                    }
                }
                if (p >= e || text[p] != ']') break
                val startTimeMs = min * 60_000L + sec * 1000L + ms
                if (tagCount == tagTimes.size) {
                    tagTimes = tagTimes.copyOf(tagTimes.size * 2)
                }
                tagTimes[tagCount++] = startTimeMs
                cur = p + 1
            }
            if (tagCount == 0) continue

            while (cur < e && text[cur] <= ' ') cur++
            if (cur >= e) continue
            val rawPayload = text.substring(cur, e)
            val lineText = unescapeLyricEntities(rawPayload)
            if (lineText.isEmpty() || lineText == "//") continue

            var mainText = lineText
            var transText: String? = null
            var phoneticText: String? = null
            val ds1 = lineText.indexOf(" // ")
            if (ds1 >= 0) {
                val p0 = lineText.substring(0, ds1).trim()
                val ds2 = lineText.indexOf(" // ", ds1 + 4)
                if (ds2 >= 0) {
                    val p1 = lineText.substring(ds1 + 4, ds2).trim()
                    val p2 = lineText.substring(ds2 + 4).trim()
                    if (p0.isNotEmpty() && p0 != "//" && p1.isNotEmpty() && p1 != "//" && p2.isNotEmpty() && p2 != "//") {
                        mainText = p0
                        phoneticText = p1
                        transText = p2
                    } else {
                        val validA = p0.takeIf { it.isNotEmpty() && it != "//" }
                        val validB = p1.takeIf { it.isNotEmpty() && it != "//" }
                        val validC = p2.takeIf { it.isNotEmpty() && it != "//" }
                        val first = validA ?: validB ?: validC
                        val second = when (first) {
                            validA -> validB ?: validC
                            validB -> validC
                            else -> null
                        }
                        if (first != null && second != null) {
                            mainText = first
                            transText = second
                        }
                    }
                } else {
                    val p1 = lineText.substring(ds1 + 4).trim()
                    if (p0.isNotEmpty() && p0 != "//" && p1.isNotEmpty() && p1 != "//") {
                        mainText = p0
                        transText = p1
                    }
                }
            } else {
                val ss = lineText.indexOf(" / ")
                if (ss >= 0) {
                    var hasCjk = false
                    for (ci in 0 until lineText.length) {
                        if (lineText[ci] in '\u4e00'..'\u9fff') {
                            hasCjk = true
                            break
                        }
                    }
                    if (hasCjk) {
                        mainText = lineText.substring(0, ss).trim()
                        transText = lineText.substring(ss + 3).trim()
                    }
                }
            }

            for (ti in 0 until tagCount) {
                val startTimeMs = tagTimes[ti]
                rawParsed.add(RawLrcEntry(seqOrder++, LyricLine(startTimeMs, 0L, mainText, translation = transText, phonetic = phoneticText)))
            }
        }

        // 先按时间戳与原始行序稳定排序，以支持“前半段全原文、后半段全翻译”的分块式双语 LRC
        rawParsed.sortWith(Comparator { a, b ->
            val c = a.line.startTimeMs.compareTo(b.line.startTimeMs)
            if (c != 0) c else a.order.compareTo(b.order)
        })

        val lines = ArrayList<LyricLine>(rawParsed.size)
        for (i in 0 until rawParsed.size) {
            val entry = rawParsed[i].line
            val last = if (lines.isNotEmpty()) lines[lines.size - 1] else null
            if (last != null && kotlin.math.abs(last.startTimeMs - entry.startTimeMs) <= 100L) {
                if (last.translation == null) {
                    lines[lines.size - 1] = last.copy(translation = entry.text)
                } else if (last.phonetic == null) {
                    lines[lines.size - 1] = last.copy(phonetic = last.translation, translation = entry.text)
                } else {
                    lines.add(entry)
                }
            } else {
                lines.add(entry)
            }
        }

        for (i in 0 until lines.size - 1) {
            val current = lines[i]
            val next = lines[i + 1]
            val duration = (next.startTimeMs - current.startTimeMs).coerceAtLeast(500L)
            lines[i] = current.copy(durationMs = duration)
        }
        if (lines.isNotEmpty()) {
            val last = lines[lines.size - 1]
            lines[lines.size - 1] = last.copy(durationMs = 5000L)
        }

        return LyricData(lines = lines, rawText = text, isKrc = false)
    }

    fun parseAuto(content: String, isBase64Krc: Boolean = false): LyricData {
        if (isBase64Krc) {
            val decoded = decodeKrc(content)
            if (decoded.isNotBlank()) {
                val data = parseKrcText(decoded)
                if (data.lines.isNotEmpty()) return data
            }
        }
        val fromKrc = parseKrcText(content)
        if (fromKrc.lines.isNotEmpty()) return fromKrc
        return parseLrcText(content)
    }
}
