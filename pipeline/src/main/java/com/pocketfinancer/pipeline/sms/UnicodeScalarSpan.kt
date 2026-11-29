package com.pocketfinancer.pipeline.sms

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
        return if (bestStart >= 0) UnicodeScalarSpan(bestStart, bestEnd, exactText) else null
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
