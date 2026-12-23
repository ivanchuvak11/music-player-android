package com.musicplayer.android.core.audio

/**
 * Single word timing inside a synchronized lyrics line.
 */
data class LyricsWord(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val trailingSpace: Boolean = true
)

/**
 * Single timestamped line from a synchronized `.lrc`, NetEase `.yrc`, or LRCLIB `lyricsfile`.
 */
data class LyricsLine(
    val timestampMs: Long,
    val text: String,
    val words: List<LyricsWord> = emptyList(),
    val endTimestampMs: Long? = null
)

enum class LyricsSource {
    LOCAL_LRC,
    LRCLIB_SYNCED,
    LRCLIB_PLAIN,
    NETEASE_SYNCED,
    NETEASE_PLAIN,
    LYRICS_OVH_PLAIN,
    CACHE
}

sealed interface LyricsUiState {
    data object Idle : LyricsUiState
    data class Loading(val trackId: String) : LyricsUiState
    data class Ready(
        val trackId: String,
        val syncedLines: List<LyricsLine>,
        val plainLyrics: String?,
        val source: LyricsSource,
        val isInstrumental: Boolean = false,
        val syncOffsetMs: Long = 0L,
        val tempoScale: Double = 1.0,
        val isAudioCalibrated: Boolean = false
    ) : LyricsUiState
    data class NotFound(val trackId: String) : LyricsUiState
    data class Error(val trackId: String, val message: String) : LyricsUiState
}

/**
 * Parses synchronized lyrics in:
 * - Standard `.lrc` (`[mm:ss.xx]`, `[mm:ss.xxx]`, `[mm:ss]`) and Enhanced LRC (`<mm:ss.xx>` words)
 * - NetEase `.yrc` word-synced format (`[startMs,durMs](wordStartMs,wordDurMs,0)word`)
 * - LRCLIB `lyricsfile` YAML format (`lines:` with `start_ms`, `end_ms`, and `words:`)
 */
object LrcParser {

    private val TIMESTAMP_REGEX = Regex("""\[(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?]""")
    private val WORD_TIMESTAMP_REGEX = Regex("""<(\d{1,3}):(\d{2})(?:[.:](\d{1,3}))?>""")
    private val YRC_LINE_REGEX = Regex("""^\[(\d+),(\d+)](.*)$""")
    private val YRC_WORD_REGEX = Regex("""\((\d+),(\d+),\d+\)""")
    private val OFFSET_REGEX = Regex("""\[offset:\s*([+-]?\d+)\s*]""", RegexOption.IGNORE_CASE)
    private val METADATA_TAG_REGEX = Regex("""^\[[a-zA-Z]+:.*]$""")
    private val CJK_CHAR_REGEX = Regex("""[\p{IsHan}\p{IsHiragana}\p{IsKatakana}\p{IsHangul}]""")
    private val VOWEL_GROUP_REGEX = Regex("""[aeiouyаеєиіїоуюяёэы]+""", RegexOption.IGNORE_CASE)
    private val PUNCT_PAUSE_LIGHT = setOf(',', '、')
    private val PUNCT_PAUSE_MEDIUM = setOf(';', ':')
    private val PUNCT_PAUSE_HEAVY = setOf('.', '!', '?', '。', '！', '？', '—', '…')
    private val CJK_ATTACH_PUNCT = setOf('、', '。', '！', '？', '」', '』', '）', '・', '…', '〜', 'ー', ',', '.', '!', '?')

    fun parse(content: String): List<LyricsLine> {
        if (content.isBlank()) return emptyList()

        val trimmedStart = content.trimStart()
        if (looksLikeLyricsFile(trimmedStart)) {
            val fromLyricsFile = parseLyricsFile(content)
            if (fromLyricsFile.isNotEmpty()) return fromLyricsFile
        }

        val hasYrcLines = content.lineSequence().any { YRC_LINE_REGEX.matches(it.trim()) }
        if (hasYrcLines) {
            val fromYrc = parseYrc(content)
            if (fromYrc.isNotEmpty()) return fromYrc
        }

        return parseLrc(content)
    }

    private fun looksLikeLyricsFile(trimmedStart: String): Boolean =
        trimmedStart.startsWith("lines:") ||
            (trimmedStart.startsWith("version:") && trimmedStart.contains("\nlines:"))

    private fun parseLrc(lrcContent: String): List<LyricsLine> {
        val offsetMs = OFFSET_REGEX.find(lrcContent)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
        val rawEntries = mutableListOf<LyricsLine>()

        lrcContent.lineSequence().forEach { rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty()) return@forEach

            val matches = TIMESTAMP_REGEX.findAll(trimmed).toList()
            if (matches.isEmpty()) {
                if (METADATA_TAG_REGEX.matches(trimmed)) return@forEach
                return@forEach
            }

            val timestamps = matches.mapNotNull { parseTimestampMs(it, offsetMs) }
            val baseTs = timestamps.firstOrNull() ?: return@forEach

            val rawBody = TIMESTAMP_REGEX.replace(trimmed, "").trim()
            val (plainText, enhancedWords) = parseEnhancedWords(rawBody, offsetMs, baseTs)

            for (adjustedMs in timestamps) {
                val shiftedWords = if (enhancedWords.isEmpty()) {
                    emptyList()
                } else {
                    val delta = adjustedMs - baseTs
                    if (delta == 0L) {
                        enhancedWords
                    } else {
                        enhancedWords.map { word ->
                            val newStart = (word.startMs + delta).coerceAtLeast(0L)
                            val newEnd = (word.endMs + delta).coerceAtLeast(newStart + 40L)
                            word.copy(startMs = newStart, endMs = newEnd)
                        }
                    }
                }
                rawEntries.add(
                    LyricsLine(
                        timestampMs = adjustedMs,
                        text = plainText,
                        words = shiftedWords
                    )
                )
            }
        }

        if (rawEntries.none { it.text.isNotBlank() }) return emptyList()
        return collapseBlankMarkersAndRefineWords(rawEntries.sortedBy { it.timestampMs })
    }

    /**
     * Parses NetEase `yrc` word-by-word karaoke format:
     * `[lineStartMs,lineDurMs](wordStartMs,wordDurMs,0)word...`
     */
    private fun parseYrc(yrcContent: String): List<LyricsLine> {
        val offsetMs = OFFSET_REGEX.find(yrcContent)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
        val rawEntries = mutableListOf<LyricsLine>()

        yrcContent.lineSequence().forEach { rawLine ->
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || (trimmed.startsWith("{") && trimmed.endsWith("}"))) return@forEach

            val lineMatch = YRC_LINE_REGEX.matchEntire(trimmed) ?: return@forEach
            val lineStartMs = ((lineMatch.groupValues[1].toLongOrNull() ?: return@forEach) - offsetMs).coerceAtLeast(0L)
            val lineDurMs = (lineMatch.groupValues[2].toLongOrNull() ?: 0L).coerceAtLeast(0L)
            val lineEndMs = if (lineDurMs > 0L) lineStartMs + lineDurMs else null
            val body = lineMatch.groupValues[3]

            val wordMatches = YRC_WORD_REGEX.findAll(body).toList()
            if (wordMatches.isEmpty()) {
                val cleanBody = body.trim()
                rawEntries.add(
                    LyricsLine(
                        timestampMs = lineStartMs,
                        text = cleanBody,
                        words = emptyList(),
                        endTimestampMs = lineEndMs
                    )
                )
                return@forEach
            }

            val words = mutableListOf<LyricsWord>()
            for (i in wordMatches.indices) {
                val m = wordMatches[i]
                val wStart = ((m.groupValues[1].toLongOrNull() ?: continue) - offsetMs).coerceAtLeast(0L)
                val wDur = (m.groupValues[2].toLongOrNull() ?: 250L).coerceAtLeast(40L)
                val segStart = m.range.last + 1
                val segEnd = if (i < wordMatches.lastIndex) wordMatches[i + 1].range.first else body.length
                val rawSeg = body.substring(segStart, segEnd)
                if (rawSeg.isEmpty()) continue

                if (rawSeg.first().isWhitespace() && words.isNotEmpty()) {
                    words[words.lastIndex] = words.last().copy(trailingSpace = true)
                }
                val segText = rawSeg.trim()
                if (segText.isEmpty()) continue

                words.add(
                    LyricsWord(
                        startMs = wStart,
                        endMs = wStart + wDur,
                        text = segText,
                        trailingSpace = rawSeg.last().isWhitespace()
                    )
                )
            }

            val reconstructed = buildLineTextFromWords(words)
            rawEntries.add(
                LyricsLine(
                    timestampMs = lineStartMs,
                    text = reconstructed,
                    words = words,
                    endTimestampMs = lineEndMs
                )
            )
        }

        if (rawEntries.none { it.text.isNotBlank() }) return emptyList()
        return collapseBlankMarkersAndRefineWords(rawEntries.sortedBy { it.timestampMs })
    }

    /**
     * Parses LRCLIB `lyricsfile` YAML format containing `lines:` with `start_ms`, optional `end_ms`,
     * and optional word-level `words:` timings.
     */
    private fun parseLyricsFile(yamlContent: String): List<LyricsLine> {
        data class MutableWord(var rawText: String? = null, var startMs: Long? = null, var endMs: Long? = null)
        data class MutableLine(
            var text: String? = null,
            var startMs: Long? = null,
            var endMs: Long? = null,
            val words: MutableList<MutableWord> = mutableListOf()
        )

        val items = mutableListOf<MutableLine>()
        var inLinesSection = false
        var inWordsList = false
        var currentLine: MutableLine? = null
        var currentWord: MutableWord? = null

        fun flushWord() {
            val w = currentWord ?: return
            if (w.rawText != null && w.startMs != null) {
                currentLine?.words?.add(w)
            }
            currentWord = null
        }

        fun flushLine() {
            flushWord()
            val line = currentLine ?: return
            if (line.startMs != null) {
                items.add(line)
            }
            currentLine = null
            inWordsList = false
        }

        var lineIndent = -1
        yamlContent.lineSequence().forEach { raw ->
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) return@forEach

            val indent = raw.indexOfFirst { !it.isWhitespace() }.let { if (it < 0) 0 else it }

            if (indent == 0 && !trimmed.startsWith("-")) {
                if (trimmed == "lines:") {
                    inLinesSection = true
                    lineIndent = -1
                } else if (inLinesSection) {
                    // Exited lines: section (e.g. plain: |)
                    flushLine()
                    inLinesSection = false
                }
                return@forEach
            }

            if (!inLinesSection) return@forEach

            if (trimmed.startsWith("- ") && (lineIndent < 0 || indent <= lineIndent || !inWordsList)) {
                if (lineIndent < 0) lineIndent = indent
                flushLine()
                currentLine = MutableLine()
                parseYamlKeyValue(trimmed.removePrefix("- ").trim())?.let { (k, v) ->
                    when (k) {
                        "text" -> currentLine?.text = unquoteYamlString(v)
                        "start_ms" -> currentLine?.startMs = v.toLongOrNull()
                        "end_ms" -> currentLine?.endMs = v.toLongOrNull()
                    }
                }
                return@forEach
            }

            val activeLine = currentLine ?: return@forEach
            if (inWordsList && trimmed.startsWith("- ")) {
                flushWord()
                currentWord = MutableWord()
                parseYamlKeyValue(trimmed.removePrefix("- ").trim())?.let { (k, v) ->
                    when (k) {
                        "text" -> currentWord?.rawText = unquoteYamlString(v)
                        "start_ms" -> currentWord?.startMs = v.toLongOrNull()
                        "end_ms" -> currentWord?.endMs = v.toLongOrNull()
                    }
                }
                return@forEach
            }

            val kv = parseYamlKeyValue(trimmed) ?: return@forEach
            val (key, value) = kv

            val wordChildMinIndent = (lineIndent.coerceAtLeast(0)) + 3
            if (currentWord != null && indent >= wordChildMinIndent) {
                when (key) {
                    "text" -> currentWord?.rawText = unquoteYamlString(value)
                    "start_ms" -> currentWord?.startMs = value.toLongOrNull()
                    "end_ms" -> currentWord?.endMs = value.toLongOrNull()
                }
            } else {
                if (key != "words") flushWord()
                when (key) {
                    "words" -> inWordsList = true
                    "text" -> {
                        inWordsList = false
                        activeLine.text = unquoteYamlString(value)
                    }
                    "start_ms" -> {
                        inWordsList = false
                        activeLine.startMs = value.toLongOrNull()
                    }
                    "end_ms" -> {
                        inWordsList = false
                        activeLine.endMs = value.toLongOrNull()
                    }
                }
            }
        }
        flushLine()

        if (items.isEmpty()) return emptyList()

        val rawEntries = items.mapNotNull { item ->
            val startMs = item.startMs?.coerceAtLeast(0L) ?: return@mapNotNull null
            val endMs = item.endMs?.takeIf { it > startMs }
            val words = buildList<LyricsWord> {
                for (idx in item.words.indices) {
                    val mw = item.words[idx]
                    val rawWordText = mw.rawText ?: continue
                    val wStart = (mw.startMs ?: continue).coerceAtLeast(0L)
                    if (rawWordText.isNotEmpty() && rawWordText.first().isWhitespace() && isNotEmpty()) {
                        this[lastIndex] = last().copy(trailingSpace = true)
                    }
                    val trimmedWord = rawWordText.trim()
                    if (trimmedWord.isEmpty()) continue
                    val nextStart = item.words.getOrNull(idx + 1)?.startMs
                    val wEnd = mw.endMs
                        ?: when {
                            nextStart != null && nextStart > wStart -> nextStart
                            endMs != null && endMs > wStart -> endMs
                            else -> wStart + 550L
                        }
                    add(
                        LyricsWord(
                            startMs = wStart,
                            endMs = wEnd.coerceAtLeast(wStart + 40L),
                            text = trimmedWord,
                            trailingSpace = rawWordText.lastOrNull()?.isWhitespace() == true
                        )
                    )
                }
            }
            val lineText = (item.text?.trim()?.takeIf { it.isNotEmpty() }
                ?: if (words.isNotEmpty()) buildLineTextFromWords(words) else "")
            LyricsLine(
                timestampMs = startMs,
                text = lineText,
                words = words,
                endTimestampMs = endMs
            )
        }

        if (rawEntries.none { it.text.isNotBlank() }) return emptyList()
        return collapseBlankMarkersAndRefineWords(rawEntries.sortedBy { it.timestampMs })
    }

    private fun parseYamlKeyValue(line: String): Pair<String, String>? {
        val colonIdx = line.indexOf(':')
        if (colonIdx <= 0) return null
        val key = line.substring(0, colonIdx).trim()
        val value = line.substring(colonIdx + 1).trimStart()
        return key to value
    }

    private fun unquoteYamlString(raw: String): String {
        val trimmed = raw.trimEnd()
        if (trimmed.length >= 2 && trimmed.startsWith("'") && trimmed.endsWith("'")) {
            return trimmed.substring(1, trimmed.length - 1).replace("''", "'")
        }
        if (trimmed.length >= 2 && trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            return trimmed.substring(1, trimmed.length - 1)
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")
        }
        return trimmed
    }

    private fun buildLineTextFromWords(words: List<LyricsWord>): String = buildString {
        words.forEachIndexed { idx, w ->
            append(w.text)
            if (w.trailingSpace && idx < words.lastIndex) append(' ')
        }
    }

    /**
     * Converts blank interlude marker lines (`[01:20.00]`) into explicit [LyricsLine.endTimestampMs]
     * on the preceding sung line so instrumental breaks don't hold active word highlights, and caps
     * synthetic enhanced-LRC final-word end times to the next line boundary.
     */
    private fun collapseBlankMarkersAndRefineWords(sorted: List<LyricsLine>): List<LyricsLine> {
        val cleaned = mutableListOf<LyricsLine>()
        for (entry in sorted) {
            if (entry.text.isBlank()) {
                if (cleaned.isNotEmpty()) {
                    val prev = cleaned.last()
                    if (entry.timestampMs > prev.timestampMs) {
                        val refinedEnd = prev.endTimestampMs?.let { minOf(it, entry.timestampMs) } ?: entry.timestampMs
                        cleaned[cleaned.lastIndex] = prev.copy(endTimestampMs = refinedEnd)
                    }
                }
            } else {
                cleaned.add(entry)
            }
        }

        for (i in cleaned.indices) {
            val line = cleaned[i]
            if (line.words.isEmpty()) continue
            val nextStart = cleaned.getOrNull(i + 1)?.timestampMs
            val ceiling = minOf(
                line.endTimestampMs ?: Long.MAX_VALUE,
                nextStart ?: Long.MAX_VALUE
            )
            val lastWord = line.words.last()
            if (ceiling != Long.MAX_VALUE && lastWord.endMs > ceiling) {
                val adjustedLast = lastWord.copy(
                    endMs = ceiling.coerceAtLeast(lastWord.startMs + 40L)
                )
                cleaned[i] = line.copy(words = line.words.dropLast(1) + adjustedLast)
            }
        }
        return cleaned
    }

    /**
     * Returns timed words for [line]: uses true word-level timestamps (`yrc`, `lyricsfile`, `<mm:ss.xx>`)
     * when present, or estimates natural vocal cadence weighting syllables/vowels and punctuation pauses
     * while capping the active vocal window before long instrumental breaks.
     */
    fun getWordsForLine(line: LyricsLine, nextLineTimestampMs: Long?): List<LyricsWord> {
        if (line.words.isNotEmpty()) {
            val ceiling = minOf(
                nextLineTimestampMs ?: Long.MAX_VALUE,
                line.endTimestampMs ?: Long.MAX_VALUE
            )
            return if (ceiling != Long.MAX_VALUE && line.words.last().endMs > ceiling) {
                val last = line.words.last()
                line.words.dropLast(1) + last.copy(endMs = ceiling.coerceAtLeast(last.startMs + 40L))
            } else {
                line.words
            }
        }

        val clean = line.text.trim()
        if (clean.isEmpty()) return emptyList()

        val rawWords = clean.split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (rawWords.isEmpty()) return emptyList()

        // Split long space-less CJK segments (Japanese/Chinese) into 2-char chunks without spaces
        val tokens = buildList {
            for (word in rawWords) {
                val chunks = splitCjkChunksIfNeeded(word)
                chunks.forEachIndexed { idx, chunk ->
                    add(chunk to (idx == chunks.lastIndex))
                }
            }
        }
        if (tokens.isEmpty()) return emptyList()

        val vocalUnits = tokens.mapIndexed { idx, (text, _) ->
            val base = estimateVocalUnits(text)
            if (tokens.size >= 3 && idx == tokens.lastIndex) (base * 12) / 10 else base
        }
        val pauseUnits = tokens.mapIndexed { idx, (text, _) -> estimatePauseUnits(text, idx == tokens.lastIndex) }
        val estimatedSyllables = tokens.sumOf { (text, _) -> estimateSyllableCount(text) }.coerceAtLeast(1)

        val startMs = line.timestampMs
        val fallbackEnd = startMs + (estimatedSyllables * 380L + tokens.size * 220L).coerceIn(2_000L, 6_000L)
        val rawEndMs = minOf(
            nextLineTimestampMs ?: Long.MAX_VALUE,
            line.endTimestampMs ?: Long.MAX_VALUE
        ).let { if (it == Long.MAX_VALUE) fallbackEnd else it }

        val rawGapMs = (rawEndMs - startMs).coerceAtLeast(500L)
        val maxExpectedVocalMs = (estimatedSyllables * 370L + tokens.size * 260L + 950L).coerceIn(2_100L, 6_800L)
        val hasDistinctEndBoundary = line.endTimestampMs != null &&
            (nextLineTimestampMs == null || line.endTimestampMs < nextLineTimestampMs - 200L)
        val durationMs = if (hasDistinctEndBoundary && line.endTimestampMs!! <= (nextLineTimestampMs ?: Long.MAX_VALUE)) {
            rawGapMs.coerceAtMost(maxOf(maxExpectedVocalMs, 6_000L))
        } else {
            minOf(rawGapMs, maxExpectedVocalMs)
        }.coerceAtLeast(500L)

        val totalSlotWeight = tokens.indices.sumOf { vocalUnits[it] + pauseUnits[it] }.coerceAtLeast(1)
        val result = ArrayList<LyricsWord>(tokens.size)
        var cursorMs = startMs
        var accumulatedWeight = 0

        for (i in tokens.indices) {
            val (tokenText, trailingSpace) = tokens[i]
            val vocalWeight = vocalUnits[i]
            val pauseWeight = pauseUnits[i]
            val slotWeight = vocalWeight + pauseWeight

            val slotEndWeight = accumulatedWeight + slotWeight
            val vocalEndWeight = accumulatedWeight + vocalWeight
            val isLast = i == tokens.lastIndex

            val nextCursorMs = if (isLast) {
                startMs + durationMs
            } else {
                startMs + (durationMs * slotEndWeight) / totalSlotWeight
            }

            val wordEndMs = if (isLast || pauseWeight == 0) {
                nextCursorMs
            } else {
                startMs + (durationMs * vocalEndWeight) / totalSlotWeight
            }

            result.add(
                LyricsWord(
                    startMs = cursorMs,
                    endMs = wordEndMs.coerceIn(cursorMs + 40L, maxOf(cursorMs + 40L, nextCursorMs)),
                    text = tokenText,
                    trailingSpace = trailingSpace
                )
            )
            accumulatedWeight = slotEndWeight
            cursorMs = nextCursorMs
        }
        return result
    }

    internal fun estimateLineMinVocalMs(text: String): Long {
        val tokens = text.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return 1_100L
        val syllables = tokens.sumOf { estimateSyllableCount(it) }.coerceAtLeast(1)
        return (syllables * 170L + tokens.size * 100L + 400L).coerceIn(1_100L, 4_200L)
    }

    private fun estimateSyllableCount(token: String): Int {
        val cjkCount = CJK_CHAR_REGEX.findAll(token).count()
        if (cjkCount > 0) return cjkCount

        val lettersOnly = token.filter { it.isLetterOrDigit() }
        if (lettersOnly.isEmpty()) return 1

        val vowelGroups = VOWEL_GROUP_REGEX.findAll(lettersOnly).count()
        if (vowelGroups > 0) return vowelGroups
        return ((lettersOnly.length + 1) / 2).coerceAtLeast(1)
    }

    private fun estimateVocalUnits(token: String): Int {
        val cjkCount = CJK_CHAR_REGEX.findAll(token).count()
        if (cjkCount > 0) {
            return (cjkCount * 14).coerceAtLeast(10)
        }
        val letters = token.count { it.isLetterOrDigit() }
        val syllables = estimateSyllableCount(token)
        return (syllables * 10 + minOf(letters, syllables * 3)).coerceAtLeast(8)
    }

    private fun estimatePauseUnits(token: String, isLastToken: Boolean): Int {
        val lastChar = token.lastOrNull() ?: return 0
        if (isLastToken) return if (lastChar in PUNCT_PAUSE_HEAVY) 3 else 0
        return when (lastChar) {
            in PUNCT_PAUSE_HEAVY -> 8
            in PUNCT_PAUSE_MEDIUM -> 6
            in PUNCT_PAUSE_LIGHT -> 4
            else -> 0
        }
    }

    private fun splitCjkChunksIfNeeded(word: String): List<String> {
        if (word.length <= 2 || !CJK_CHAR_REGEX.containsMatchIn(word)) return listOf(word)
        val chunks = mutableListOf<String>()
        var i = 0
        while (i < word.length) {
            var end = (i + 2).coerceAtMost(word.length)
            // Avoid leaving a 1-char tail or punctuation orphaned at the start of the next chunk
            if (word.length - end == 1 || (end < word.length && word[end] in CJK_ATTACH_PUNCT)) {
                end = word.length.coerceAtMost(end + 1)
            }
            chunks.add(word.substring(i, end))
            i = end
        }
        return chunks
    }

    private fun parseEnhancedWords(rawBody: String, offsetMs: Long, lineStartMs: Long): Pair<String, List<LyricsWord>> {
        val wordMatches = WORD_TIMESTAMP_REGEX.findAll(rawBody).toList()
        if (wordMatches.isEmpty()) {
            return rawBody to emptyList()
        }

        val cleanText = WORD_TIMESTAMP_REGEX.replace(rawBody, "").replace(Regex("""\s{2,}"""), " ").trim()
        val words = mutableListOf<LyricsWord>()
        val leadingRaw = rawBody.substring(0, wordMatches[0].range.first)
        val leadingText = leadingRaw.trim()
        if (leadingText.isNotEmpty()) {
            val firstWordStart = parseTimestampMs(wordMatches[0], offsetMs) ?: (lineStartMs + 450L)
            words.add(
                LyricsWord(
                    startMs = lineStartMs,
                    endMs = firstWordStart.coerceAtLeast(lineStartMs + 40L),
                    text = leadingText,
                    trailingSpace = leadingRaw.lastOrNull()?.isWhitespace() == true
                )
            )
        }
        for (i in wordMatches.indices) {
            val match = wordMatches[i]
            val startMs = parseTimestampMs(match, offsetMs) ?: continue
            val segmentStart = match.range.last + 1
            val segmentEnd = if (i < wordMatches.lastIndex) wordMatches[i + 1].range.first else rawBody.length
            val rawSegment = rawBody.substring(segmentStart, segmentEnd)
            if (rawSegment.isNotEmpty() && rawSegment.first().isWhitespace() && words.isNotEmpty()) {
                words[words.lastIndex] = words.last().copy(trailingSpace = true)
            }
            val segmentText = rawSegment.trim()
            if (segmentText.isEmpty()) continue
            val endMs = if (i < wordMatches.lastIndex) {
                (parseTimestampMs(wordMatches[i + 1], offsetMs) ?: (startMs + 450L)).coerceAtLeast(startMs + 40L)
            } else {
                startMs + 650L
            }
            words.add(
                LyricsWord(
                    startMs = startMs,
                    endMs = endMs,
                    text = segmentText,
                    trailingSpace = rawSegment.lastOrNull()?.isWhitespace() == true
                )
            )
        }
        return cleanText to words
    }

    private fun parseTimestampMs(match: MatchResult, offsetMs: Long): Long? {
        val minutes = match.groupValues[1].toLongOrNull() ?: return null
        val seconds = match.groupValues[2].toLongOrNull() ?: return null
        if (seconds >= 60L) return null

        val fractionRaw = match.groupValues[3]
        val millis = when (fractionRaw.length) {
            0 -> 0L
            1 -> fractionRaw.toLong() * 100L
            2 -> fractionRaw.toLong() * 10L
            else -> fractionRaw.take(3).toLong()
        }

        val rawTimestampMs = (minutes * 60_000L) + (seconds * 1_000L) + millis
        return (rawTimestampMs - offsetMs).coerceAtLeast(0L)
    }

    /**
     * Returns the index of the active line for [positionMs], or `-1` before the first line.
     */
    fun findActiveLineIndex(lines: List<LyricsLine>, positionMs: Long): Int {
        if (lines.isEmpty() || positionMs < lines.first().timestampMs) return -1

        var low = 0
        var high = lines.lastIndex
        var result = -1

        while (low <= high) {
            val mid = (low + high) ushr 1
            if (lines[mid].timestampMs <= positionMs) {
                result = mid
                low = mid + 1
            } else {
                high = mid - 1
            }
        }
        return result
    }

    /**
     * Scales timestamps by [tempoScale] (for speed-up / slowed uploads) and shifts them by [offsetMs]
     * (positive = lyrics appear later, e.g. video intro SFX; negative = lyrics appear earlier).
     */
    fun transformLines(
        lines: List<LyricsLine>,
        tempoScale: Double = 1.0,
        offsetMs: Long = 0L
    ): List<LyricsLine> {
        if (lines.isEmpty()) return emptyList()
        val safeScale = if (tempoScale.isFinite() && tempoScale > 0.25 && tempoScale < 4.0) tempoScale else 1.0
        if (kotlin.math.abs(safeScale - 1.0) < 0.001 && offsetMs == 0L) return lines

        fun mapMs(ms: Long): Long = kotlin.math.round(ms * safeScale + offsetMs).toLong().coerceAtLeast(0L)

        return lines.map { line ->
            val newStart = mapMs(line.timestampMs)
            val newEnd = line.endTimestampMs?.let { rawEnd ->
                mapMs(rawEnd).coerceAtLeast(newStart + 250L)
            }
            val newWords = if (line.words.isEmpty()) {
                emptyList()
            } else {
                line.words.map { word ->
                    val wStart = mapMs(word.startMs).coerceAtLeast(newStart)
                    val wEnd = mapMs(word.endMs).coerceAtLeast(wStart + 40L)
                    word.copy(startMs = wStart, endMs = wEnd)
                }
            }
            line.copy(
                timestampMs = newStart,
                words = newWords,
                endTimestampMs = newEnd
            )
        }
    }
}
