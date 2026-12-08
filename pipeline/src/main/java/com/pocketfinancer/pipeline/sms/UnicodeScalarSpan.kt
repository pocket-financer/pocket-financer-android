package com.pocketfinancer.pipeline.sms

import java.util.Locale
import kotlin.math.abs

/** A half-open source range expressed in Unicode scalars, never UTF-16 units. */
data class UnicodeScalarSpan(val start: Int, val end: Int, val text: String) {
    init {
        require(start >= 0 && end > start && text.isNotEmpty())
    }
}

object UnicodeScalarSpans {
    fun slice(source: String, start: Int, end: Int): String? {
        if (start < 0 || end <= start || hasMalformedUtf16(source)) return null
        var scalar = 0
        var index = 0
        var startUtf16 = -1
        var endUtf16 = -1
        while (index < source.length) {
            if (scalar == start) startUtf16 = index
            if (scalar == end) {
                endUtf16 = index
                break
            }
            val codePoint = source.codePointAt(index)
            index += Character.charCount(codePoint)
            scalar++
        }
        if (scalar == end && endUtf16 < 0) endUtf16 = index
        return if (startUtf16 >= 0 && endUtf16 >= startUtf16) {
            source.substring(startUtf16, endUtf16)
        } else null
    }

    fun validate(source: String, start: Int, end: Int, exactText: String): UnicodeScalarSpan? {
        val slice = slice(source, start, end) ?: return null
        return if (slice == exactText) UnicodeScalarSpan(start, end, slice) else null
    }

    fun resolve(
        source: String,
        start: Int,
        end: Int,
        exactText: String,
        strictCoordinates: Boolean
    ): UnicodeScalarSpan? = resolve(
        source = source,
        start = start.toLong(),
        end = end.toLong(),
        exactText = exactText,
        strictCoordinates = strictCoordinates
    )

    fun resolve(
        source: String,
        start: Long,
        end: Long,
        exactText: String,
        strictCoordinates: Boolean
    ): UnicodeScalarSpan? {
        if (exactText.isEmpty() || hasMalformedUtf16(source) || hasMalformedUtf16(exactText)) {
            return null
        }
        if (strictCoordinates) {
            if (start !in 0L..Int.MAX_VALUE.toLong() || end !in 1L..Int.MAX_VALUE.toLong()) {
                return null
            }
            return validate(source, start.toInt(), end.toInt(), exactText)
        }
        if (
            start >= 0L &&
            end > start &&
            end <= Int.MAX_VALUE.toLong() &&
            slice(source, start.toInt(), end.toInt()) == exactText
        ) {
            return UnicodeScalarSpan(start.toInt(), end.toInt(), exactText)
        }
        val exactScalarCount = exactText.codePointCount(0, exactText.length)
        var bestStart = -1
        var bestEnd = -1
        var bestDistance = Long.MAX_VALUE
        var scalar = 0
        var index = 0
        while (index < source.length) {
            if (
                source.length - index >= exactText.length &&
                source.regionMatches(index, exactText, 0, exactText.length, ignoreCase = false)
            ) {
                val occEnd = scalar + exactScalarCount
                if (start < 0L) {
                    return UnicodeScalarSpan(scalar, occEnd, exactText)
                }
                val distance = abs(scalar.toLong() - start)
                if (distance < bestDistance) {
                    bestDistance = distance
                    bestStart = scalar
                    bestEnd = occEnd
                }
            }
            val codePoint = source.codePointAt(index)
            index += Character.charCount(codePoint)
            scalar++
        }
        if (bestStart >= 0) {
            return UnicodeScalarSpan(bestStart, bestEnd, exactText)
        }
        val flexOccurrences = findFlexibleOccurrences(source, exactText)
        if (flexOccurrences.isEmpty()) return null
        val (origStart, origEnd) = if (flexOccurrences.size == 1 || start < 0L) {
            flexOccurrences.first()
        } else {
            flexOccurrences.minWith(
                compareBy<Pair<Int, Int>>(
                    { abs(it.first.toLong() - start) },
                    { it.first },
                    { it.second }
                )
            )
        }
        val verbatim = slice(source, origStart, origEnd) ?: return null
        return UnicodeScalarSpan(origStart, origEnd, verbatim)
    }

    internal fun findFlexibleOccurrences(source: String, text: String): List<Pair<Int, Int>> {
        if (text.isEmpty() || hasMalformedUtf16(source) || hasMalformedUtf16(text)) {
            return emptyList()
        }
        val targetScalars = collapseWhitespaceAndCaseFoldWithMap(text).scalars
        if (targetScalars.isEmpty()) return emptyList()
        val collapsedSource = collapseWhitespaceAndCaseFoldWithMap(source)
        val srcScalars = collapsedSource.scalars
        val targetLen = targetScalars.size
        val sourceLen = srcScalars.size
        if (targetLen > sourceLen) return emptyList()

        val occurrences = mutableListOf<Pair<Int, Int>>()
        val maxStart = sourceLen - targetLen
        for (found in 0..maxStart) {
            var matched = true
            for (k in 0 until targetLen) {
                if (srcScalars[found + k] != targetScalars[k]) {
                    matched = false
                    break
                }
            }
            if (!matched) continue
            val matchEnd = found + targetLen
            val splitsLeft = found > 0 &&
                collapsedSource.spanStarts[found] == collapsedSource.spanStarts[found - 1] &&
                collapsedSource.spanEnds[found] == collapsedSource.spanEnds[found - 1]
            val splitsRight = matchEnd < sourceLen &&
                collapsedSource.spanStarts[matchEnd - 1] == collapsedSource.spanStarts[matchEnd] &&
                collapsedSource.spanEnds[matchEnd - 1] == collapsedSource.spanEnds[matchEnd]
            if (!splitsLeft && !splitsRight) {
                occurrences.add(
                    collapsedSource.spanStarts[found] to collapsedSource.spanEnds[matchEnd - 1]
                )
            }
        }
        return occurrences
    }

    private class CollapsedScalars(
        val scalars: IntArray,
        val spanStarts: IntArray,
        val spanEnds: IntArray
    )

    private fun collapseWhitespaceAndCaseFoldWithMap(source: String): CollapsedScalars {
        val scalars = ArrayList<Int>()
        val spanStarts = ArrayList<Int>()
        val spanEnds = ArrayList<Int>()
        var scalarIndex = 0
        var utf16Index = 0
        var pendingWsStart = -1
        while (utf16Index < source.length) {
            val codePoint = source.codePointAt(utf16Index)
            if (isUnicodeWhitespace(codePoint)) {
                if (scalars.isNotEmpty() && pendingWsStart < 0) {
                    pendingWsStart = scalarIndex
                }
            } else {
                if (pendingWsStart >= 0) {
                    scalars.add(' '.code)
                    spanStarts.add(pendingWsStart)
                    spanEnds.add(scalarIndex)
                    pendingWsStart = -1
                }
                val folded = frozenCaseFoldCodePoint(codePoint)
                var foldedIdx = 0
                while (foldedIdx < folded.length) {
                    val foldedCp = folded.codePointAt(foldedIdx)
                    scalars.add(foldedCp)
                    spanStarts.add(scalarIndex)
                    spanEnds.add(scalarIndex + 1)
                    foldedIdx += Character.charCount(foldedCp)
                }
            }
            utf16Index += Character.charCount(codePoint)
            scalarIndex++
        }
        return CollapsedScalars(
            scalars = IntArray(scalars.size) { scalars[it] },
            spanStarts = IntArray(spanStarts.size) { spanStarts[it] },
            spanEnds = IntArray(spanEnds.size) { spanEnds[it] }
        )
    }

    private fun isUnicodeWhitespace(codePoint: Int): Boolean =
        Character.isWhitespace(codePoint) ||
            Character.isSpaceChar(codePoint) ||
            codePoint == 0x0085

    private fun frozenCaseFoldCodePoint(codePoint: Int): String {
        val mapped = String(Character.toChars(codePoint)).lowercase(Locale.ROOT)
        return when (mapped) {
            "ß" -> "ss"
            "ς" -> "σ"
            else -> mapped
        }
    }

    internal fun hasMalformedUtf16(source: String): Boolean {
        var index = 0
        while (index < source.length) {
            val current = source[index]
            when {
                Character.isHighSurrogate(current) -> {
                    if (
                        index + 1 >= source.length ||
                        !Character.isLowSurrogate(source[index + 1])
                    ) {
                        return true
                    }
                    index += 2
                }
                Character.isLowSurrogate(current) -> return true
                else -> index += 1
            }
        }
        return false
    }
}
