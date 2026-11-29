package com.pocketfinancer.pipeline.sms

import java.math.BigInteger

/** Strict, deliberately small JSON parser for the frozen extractor wire shape.
 * org.json is unsuitable here because it accepts duplicate keys and trailing data. */
object SmsExtractorValidator {
    fun validate(
        raw: String,
        source: String,
        byteLimit: Int = 16_384,
        strictSpanCoordinates: Boolean = false
    ): SmsExtractorResult {
        val root = strictDocument(raw, byteLimit)
        val objectValue = root as? JsonValue.Obj ?: fail("extractor_output_not_object")
        val decision = string(
            objectValue,
            "decision",
            "extractor_decision_type_invalid"
        )
        return when (decision) {
            "none" -> {
                exactKeys(
                    objectValue,
                    setOf("decision"),
                    "extractor_non_posted_extra_fields"
                )
                SmsExtractorResult.None
            }
            "abstain" -> {
                exactKeys(
                    objectValue,
                    setOf("decision"),
                    "extractor_non_posted_extra_fields"
                )
                SmsExtractorResult.Abstain
            }
            "posted" -> posted(objectValue, source, strictSpanCoordinates)
            else -> fail("extractor_unknown_decision")
        }
    }

    /**
     * Independently validates fields from one strict posted document without
     * repairing or accepting the complete invalid extractor result.
     */
    fun collectGroundedFields(
        raw: String,
        source: String,
        primaryCurrency: String,
        enabledProfiles: List<String>,
        byteLimit: Int = 16_384,
        strictSpanCoordinates: Boolean = false
    ): List<SmsPartialFieldEvidence> = runCatching {
        val root = strictDocument(raw, byteLimit) as? JsonValue.Obj ?: return emptyList()
        val decision = (root.values["decision"] as? JsonValue.Str)?.value
        if (decision != "posted") return emptyList()
        buildList {
            partialAmount(
                root, source, primaryCurrency, enabledProfiles, strictSpanCoordinates
            )?.let(::add)
            partialDirection(root, source, strictSpanCoordinates)?.let(::add)
            partialAccount(root, source, strictSpanCoordinates)?.let(::add)
            partialCounterparty(root, source, strictSpanCoordinates)?.let(::add)
        }
    }.getOrDefault(emptyList())

    private fun partialAmount(
        root: JsonValue.Obj,
        source: String,
        primaryCurrency: String,
        enabledProfiles: List<String>,
        strictSpanCoordinates: Boolean
    ): SmsPartialFieldEvidence? = partialField {
        val amount = root.values["amount"] as? JsonValue.Obj
            ?: fail("extractor_amount_invalid")
        exactKeys(amount, setOf("value", "currency", "evidence"), "extractor_amount_invalid")
        val amountValue = nonEmptyString(amount, "value", "extractor_amount_invalid")
        val evidence = span(
            amount.values["evidence"],
            source,
            strictSpanCoordinates
        )
        val normalized = runCatching {
            val currency = nonEmptyString(amount, "currency", "extractor_currency_invalid")
            SmsExtractorNormalizer.normalizeAmountField(
                ExtractedAmount(amountValue, currency, evidence),
                primaryCurrency,
                enabledProfiles
            )
        }.getOrNull()
        SmsPartialFieldEvidence(
            field = "amount",
            sourceSpan = evidence,
            normalizedValueJson = normalized?.let {
                "{\"currency\":\"${it.currency}\",\"minor_units\":${it.minorUnits}}"
            },
            validationState = if (normalized == null) "grounded_only" else "valid",
            originatingStage = if (normalized == null) "extractor_validation" else "normalization"
        )
    }

    private fun partialDirection(
        root: JsonValue.Obj,
        source: String,
        strictSpanCoordinates: Boolean
    ): SmsPartialFieldEvidence? = partialField {
        val direction = root.values["direction"] as? JsonValue.Obj
            ?: fail("extractor_direction_invalid")
        exactKeys(direction, setOf("value", "evidence"), "extractor_direction_invalid")
        val extracted = ExtractedDirection(
            nonEmptyString(direction, "value", "extractor_direction_invalid"),
            span(
                direction.values["evidence"],
                source,
                strictSpanCoordinates
            )
        )
        val normalized = runCatching {
            SmsExtractorNormalizer.normalizeDirectionField(extracted)
        }.getOrNull()
        SmsPartialFieldEvidence(
            field = "direction",
            sourceSpan = extracted.evidence,
            normalizedValueJson = normalized?.let(org.json.JSONObject::quote),
            validationState = if (normalized == null) "grounded_only" else "valid",
            originatingStage = if (normalized == null) "extractor_validation" else "normalization"
        )
    }

    private fun partialAccount(
        root: JsonValue.Obj,
        source: String,
        strictSpanCoordinates: Boolean
    ): SmsPartialFieldEvidence? = partialField {
        val account = root.values["account"] as? JsonValue.Obj
            ?: fail("extractor_account_reference_invalid")
        exactKeys(
            account,
            setOf("reference", "evidence"),
            "extractor_account_reference_invalid"
        )
        val extracted = ExtractedAccount(
            nonEmptyString(account, "reference", "extractor_account_reference_invalid"),
            span(
                account.values["evidence"],
                source,
                strictSpanCoordinates
            )
        )
        val normalized = runCatching {
            SmsExtractorNormalizer.normalizeAccountField(extracted)
        }.getOrNull()
        SmsPartialFieldEvidence(
            field = "account",
            sourceSpan = extracted.evidence,
            normalizedValueJson = normalized?.let(org.json.JSONObject::quote),
            validationState = if (normalized == null) "grounded_only" else "valid",
            originatingStage = if (normalized == null) "extractor_validation" else "normalization"
        )
    }

    private fun partialCounterparty(
        root: JsonValue.Obj,
        source: String,
        strictSpanCoordinates: Boolean
    ): SmsPartialFieldEvidence? {
        if (root.values["counterparty"] == null || root.values["counterparty"] == JsonValue.Null) {
            return null
        }
        return partialField {
            val counterparty = root.values["counterparty"] as? JsonValue.Obj
                ?: fail("extractor_counterparty_invalid")
            exactKeys(
                counterparty,
                setOf("value", "evidence"),
                "extractor_counterparty_invalid"
            )
            val extracted = ExtractedCounterparty(
                nonEmptyString(counterparty, "value", "extractor_counterparty_invalid"),
                span(
                    counterparty.values["evidence"],
                    source,
                    strictSpanCoordinates
                )
            )
            val normalized = runCatching {
                SmsExtractorNormalizer.normalizeCounterpartyField(extracted)
            }.getOrNull()
            SmsPartialFieldEvidence(
                field = "counterparty",
                sourceSpan = extracted.evidence,
                normalizedValueJson = normalized?.let(org.json.JSONObject::quote),
                validationState = if (normalized == null) "grounded_only" else "valid",
                originatingStage = if (normalized == null) "extractor_validation" else "normalization"
            )
        }
    }

    private inline fun partialField(
        block: () -> SmsPartialFieldEvidence
    ): SmsPartialFieldEvidence? = try {
        block()
    } catch (_: SmsExtractorValidationException) {
        null
    }

    private fun strictDocument(raw: String, byteLimit: Int): JsonValue {
        if (UnicodeScalarSpans.hasMalformedUtf16(raw)) fail("extractor_malformed_json")
        if (raw.toByteArray(Charsets.UTF_8).size > byteLimit) fail("runtime_output_truncated")
        return try {
            StrictJson(raw).document()
        } catch (error: StrictJsonFailure) {
            fail(error.reasonCode)
        }
    }

    private fun posted(
        root: JsonValue.Obj,
        source: String,
        strictSpanCoordinates: Boolean
    ): SmsExtractorResult.Posted {
        val required = setOf("decision", "amount", "direction", "account", "counterparty")
        if (root.values.keys != required) {
            when {
                "amount" !in root.values -> fail("extractor_missing_amount")
                "direction" !in root.values -> fail("extractor_missing_direction")
                "account" !in root.values -> fail("extractor_missing_account")
                else -> fail("extractor_posted_field_set_invalid")
            }
        }
        val amount = obj(root, "amount", "extractor_amount_invalid").also {
            exactKeys(
                it,
                setOf("value", "currency", "evidence"),
                "extractor_amount_invalid"
            )
        }
        val amountValue = nonEmptyString(amount, "value", "extractor_amount_invalid")
        val amountEvidence = span(
            amount.values["evidence"],
            source,
            strictSpanCoordinates
        )
        val currency = nonEmptyString(amount, "currency", "extractor_currency_invalid")

        val direction = obj(root, "direction", "extractor_direction_invalid").also {
            exactKeys(it, setOf("value", "evidence"), "extractor_direction_invalid")
        }
        val directionValue = nonEmptyString(
            direction,
            "value",
            "extractor_direction_invalid"
        )
        val directionEvidence = span(
            direction.values["evidence"],
            source,
            strictSpanCoordinates
        )

        val account = obj(root, "account", "extractor_account_reference_invalid").also {
            exactKeys(
                it,
                setOf("reference", "evidence"),
                "extractor_account_reference_invalid"
            )
        }
        val accountReference = nonEmptyString(
            account,
            "reference",
            "extractor_account_reference_invalid"
        )
        val accountEvidence = span(
            account.values["evidence"],
            source,
            strictSpanCoordinates
        )

        val counterpartyValue = root.values.getValue("counterparty")
        val counterparty = if (counterpartyValue == JsonValue.Null) {
            null
        } else {
            (counterpartyValue as? JsonValue.Obj)?.let {
                exactKeys(it, setOf("value", "evidence"), "extractor_counterparty_invalid")
                ExtractedCounterparty(
                    nonEmptyString(it, "value", "extractor_counterparty_invalid"),
                    span(
                        it.values["evidence"],
                        source,
                        strictSpanCoordinates
                    )
                )
            } ?: fail("extractor_counterparty_invalid")
        }

        if (
            !Regex("^[A-Z]{3}$").matches(currency) ||
            currency !in CurrencyProfileRegistry.scales
        ) {
            fail("extractor_currency_invalid")
        }
        return SmsExtractorResult.Posted(
            ExtractedAmount(amountValue, currency, amountEvidence),
            ExtractedDirection(directionValue, directionEvidence),
            ExtractedAccount(accountReference, accountEvidence),
            counterparty
        )
    }

    private fun span(
        rawValue: JsonValue?,
        source: String,
        strictSpanCoordinates: Boolean
    ): UnicodeScalarSpan {
        val value = rawValue as? JsonValue.Obj ?: fail("extractor_evidence_invalid")
        exactKeys(
            value,
            setOf("start_scalar", "end_scalar", "text"),
            "extractor_evidence_invalid"
        )
        val start = coordinate(value, "start_scalar", allowOutOfIntRange = !strictSpanCoordinates)
        val end = coordinate(value, "end_scalar", allowOutOfIntRange = !strictSpanCoordinates)
        if (strictSpanCoordinates) {
            if (start !in 0L..Int.MAX_VALUE.toLong() || end !in 1L..Int.MAX_VALUE.toLong()) {
                fail("extractor_evidence_out_of_bounds")
            }
            val exact = UnicodeScalarSpans.slice(source, start.toInt(), end.toInt())
                ?: fail("extractor_evidence_out_of_bounds")
            val text = string(value, "text", "extractor_evidence_mismatch")
            if (text != exact) fail("extractor_evidence_mismatch")
            return UnicodeScalarSpan(start.toInt(), end.toInt(), exact)
        }
        val text = nonEmptyString(value, "text", "extractor_evidence_mismatch")
        if (UnicodeScalarSpans.hasMalformedUtf16(source)) {
            fail("extractor_evidence_out_of_bounds")
        }
        return UnicodeScalarSpans.resolve(
            source = source,
            start = start,
            end = end,
            exactText = text,
            strictCoordinates = false
        ) ?: fail("extractor_evidence_mismatch")
    }

    private fun exactKeys(
        value: JsonValue.Obj,
        expected: Set<String>,
        reason: String
    ) {
        if (value.values.keys != expected) fail(reason)
    }
    private fun obj(value: JsonValue.Obj, key: String, reason: String): JsonValue.Obj =
        value.values[key] as? JsonValue.Obj ?: fail(reason)
    private fun string(value: JsonValue.Obj, key: String, reason: String): String =
        (value.values[key] as? JsonValue.Str)?.value ?: fail(reason)
    private fun nonEmptyString(value: JsonValue.Obj, key: String, reason: String): String =
        string(value, key, reason).takeIf { it.isNotEmpty() } ?: fail(reason)
    private fun coordinate(
        value: JsonValue.Obj,
        key: String,
        allowOutOfIntRange: Boolean
    ): Long {
        val parsed = (value.values[key] as? JsonValue.Num)?.raw
            ?.takeIf { '.' !in it && 'e' !in it && 'E' !in it }
            ?.toBigIntegerOrNull()
            ?: fail("extractor_evidence_out_of_bounds")
        if (!allowOutOfIntRange && (parsed < BigInteger.ZERO || parsed > MAX_INT_BIG)) {
            fail("extractor_evidence_out_of_bounds")
        }
        return parsed.coerceIn(MIN_COORD_BIG, MAX_COORD_BIG).toLong()
    }
    private fun fail(reason: String): Nothing = throw SmsExtractorValidationException(reason)

    private val MAX_INT_BIG = BigInteger.valueOf(Int.MAX_VALUE.toLong())
    private val MIN_COORD_BIG = BigInteger.valueOf(-1L)
    private val MAX_COORD_BIG = BigInteger.valueOf(Int.MAX_VALUE.toLong() + 1L)
}

private sealed interface JsonValue {
    data class Obj(val values: Map<String, JsonValue>) : JsonValue
    data class Arr(val values: List<JsonValue>) : JsonValue
    data class Str(val value: String) : JsonValue
    data class Num(val raw: String) : JsonValue
    data object Bool : JsonValue
    data object Null : JsonValue
}

private class StrictJsonFailure(val reasonCode: String) : IllegalArgumentException(reasonCode)

private class StrictJson(private val input: String) {
    private var at = 0
    fun document(): JsonValue {
        val value = value()
        whitespace()
        if (at != input.length) {
            throw StrictJsonFailure("extractor_extra_content")
        }
        return value
    }
    private fun value(): JsonValue { whitespace(); return when (peek()) {
        '{' -> obj(); '[' -> arr(); '"' -> JsonValue.Str(string()); 'n' -> literal("null", JsonValue.Null)
        't' -> literal("true", JsonValue.Bool); 'f' -> literal("false", JsonValue.Bool)
        '-', in '0'..'9' -> number(); else -> bad()
    }}
    private fun obj(): JsonValue.Obj { take('{'); whitespace(); val map = linkedMapOf<String, JsonValue>(); if (consume('}')) return JsonValue.Obj(map)
        while (true) { whitespace(); if (peek() != '"') bad(); val key = string(); if (map.containsKey(key)) throw StrictJsonFailure("extractor_duplicate_json_key"); whitespace(); take(':'); map[key] = value(); whitespace(); if (consume('}')) return JsonValue.Obj(map); take(',') }
    }
    private fun arr(): JsonValue.Arr {
        take('[')
        whitespace()
        val items = mutableListOf<JsonValue>()
        if (consume(']')) return JsonValue.Arr(items)
        while (true) {
            items += value()
            whitespace()
            if (consume(']')) return JsonValue.Arr(items)
            take(',')
        }
    }
    private fun string(): String { take('"'); val out = StringBuilder(); while (at < input.length) { val c = input[at++]; when (c) { '"' -> return out.toString(); '\\' -> { val e = next(); when (e) { '"','\\','/' -> out.append(e); 'b' -> out.append('\b'); 'f' -> out.append('\u000c'); 'n' -> out.append('\n'); 'r' -> out.append('\r'); 't' -> out.append('\t'); 'u' -> { val high = hex(); if (high in 0xD800..0xDBFF) { if (next() != '\\' || next() != 'u') bad(); val low = hex(); if (low !in 0xDC00..0xDFFF) bad(); out.appendCodePoint(Character.toCodePoint(high.toChar(), low.toChar())) } else if (high in 0xDC00..0xDFFF) bad() else out.append(high.toChar()) }; else -> bad() } }; else -> { if (c.code < 0x20) bad(); out.append(c) } } }; bad() }
    private fun number(): JsonValue.Num { val start = at; consume('-'); if (consume('0')) { } else { digit1(); while (peekOrNull()?.isDigit() == true) at++ }; if (consume('.')) { digit1(); while (peekOrNull()?.isDigit() == true) at++ }; if (peekOrNull() in listOf('e','E')) { at++; if (peekOrNull() in listOf('+','-')) at++; digit1(); while (peekOrNull()?.isDigit() == true) at++ }; return JsonValue.Num(input.substring(start, at)) }
    private fun literal(text: String, value: JsonValue): JsonValue { if (!input.regionMatches(at, text, 0, text.length)) bad(); at += text.length; return value }
    private fun whitespace() {
        while (peekOrNull() in setOf('\t', '\n', '\r', ' ')) at++
    }
    private fun hex(): Int { if (at + 4 > input.length) bad(); val s = input.substring(at, at + 4); at += 4; return s.toIntOrNull(16) ?: bad() }
    private fun digit1() { if (peekOrNull()?.isDigit() != true) bad(); at++ }
    private fun consume(c: Char): Boolean = if (peekOrNull() == c) { at++; true } else false
    private fun take(c: Char) { if (!consume(c)) bad() }
    private fun peek(): Char = peekOrNull() ?: bad()
    private fun peekOrNull(): Char? = input.getOrNull(at)
    private fun next(): Char = if (at < input.length) input[at++] else bad()
    private fun bad(): Nothing = throw StrictJsonFailure("extractor_malformed_json")
}
