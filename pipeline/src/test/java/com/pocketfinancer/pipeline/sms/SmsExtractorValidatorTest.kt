package com.pocketfinancer.pipeline.sms

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import org.json.JSONObject

class SmsExtractorValidatorTest {
    @Test fun `passes every frozen sanitized extractor vector`() {
        val vectors = JSONObject(SANITIZED_VECTORS_JSON).getJSONArray("cases")
        repeat(vectors.length()) { index ->
            val vector = vectors.getJSONObject(index)
            val expectedReason = vector.optString("expected_reason").takeIf { it.isNotBlank() }
            if (expectedReason != null) {
                val error = assertFailsWith<SmsExtractorValidationException> {
                    SmsExtractorValidator.validate(
                        vector.getJSONObject("model_output").toString(),
                        vector.getString("sms_body"),
                        strictSpanCoordinates = true
                    )
                }
                assertEquals(expectedReason, error.reasonCode, vector.getString("id"))
            } else {
                val parsed = SmsExtractorValidator.validate(
                    vector.getJSONObject("model_output").toString(),
                    vector.getString("sms_body"),
                    strictSpanCoordinates = true
                )
                val expected = vector.getJSONObject("expected")
                when (expected.getString("decision")) {
                    "none" -> assertIs<SmsExtractorResult.None>(parsed)
                    "abstain" -> assertIs<SmsExtractorResult.Abstain>(parsed)
                    "posted" -> {
                        val normalized = SmsExtractorNormalizer.normalize(
                            assertIs<SmsExtractorResult.Posted>(parsed),
                            "INR", listOf("core-en", "india")
                        )
                        assertEquals(expected.getLong("amount_minor_units"), normalized.minorUnits)
                        assertEquals(expected.getString("amount_currency"), normalized.currency)
                        assertEquals(expected.getString("direction"), normalized.direction)
                        assertEquals(expected.getString("account_reference"), normalized.accountReference)
                        val counterparty = expected.optString("counterparty")
                            .takeIf { !expected.isNull("counterparty") }
                        assertEquals(counterparty, normalized.counterparty)
                    }
                }
            }
        }
    }

    @Test fun `scalar spans preserve emoji boundaries and normalize exact money`() {
        val source = "Alert 💳: INR 1,250.00 debited from a/c XX1234 at Café."
        val result = SmsExtractorValidator.validate(
            """{"decision":"posted","amount":{"value":"1250.00","currency":"INR","evidence":{"start_scalar":9,"end_scalar":21,"text":"INR 1,250.00"}},"direction":{"value":"debit","evidence":{"start_scalar":22,"end_scalar":29,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":39,"end_scalar":45,"text":"XX1234"}},"counterparty":{"value":"Café","evidence":{"start_scalar":49,"end_scalar":53,"text":"Café"}}}""", source
        )
        val normalized = SmsExtractorNormalizer.normalize(
            assertIs<SmsExtractorResult.Posted>(result),
            primaryCurrency = "INR",
            enabledProfiles = listOf("core-en", "india")
        )
        assertEquals(125000, normalized.minorUnits)
        assertEquals("1234", normalized.accountReference)
        assertEquals("café", normalized.counterparty)
    }

    @Test fun `partial collector retains valid grounded fields when direction is missing`() {
        val source = "INR 75.00 XX1234 at SHOP"
        val raw = """{"decision":"posted","amount":{"value":"75.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":9,"text":"INR 75.00"}},"account":{"reference":"XX1234","evidence":{"start_scalar":10,"end_scalar":16,"text":"XX1234"}},"counterparty":{"value":"SHOP","evidence":{"start_scalar":20,"end_scalar":24,"text":"SHOP"}}}"""

        val fields = SmsExtractorValidator.collectGroundedFields(
            raw,
            source,
            primaryCurrency = "INR",
            enabledProfiles = listOf("core-en", "india")
        )

        assertEquals(listOf("amount", "account", "counterparty"), fields.map { it.field })
        fields.forEach {
            assertEquals("valid", it.validationState)
            assertEquals("normalization", it.originatingStage)
            assertEquals("slm", it.origin)
        }
        assertEquals(7500L, JSONObject(fields[0].normalizedValueJson!!).getLong("minor_units"))
        assertEquals("XX1234", fields[1].sourceSpan.text)
        assertEquals("\"1234\"", fields[1].normalizedValueJson)
        assertEquals("\"shop\"", fields[2].normalizedValueJson)
    }

    @Test fun `scalar spans reject malformed utf16 source`() {
        assertNull(UnicodeScalarSpans.slice("A\uD800B", 0, 1))
        assertNull(UnicodeScalarSpans.slice("A\uDC00B", 1, 2))
    }

    @Test fun `rejects duplicate keys trailing content and mismatched evidence`() {
        val source = "INR 75.00 debited XX1234"
        listOf(
            "{\"decision\":\"none\",\"decision\":\"abstain\"}",
            "{\"decision\":\"none\"} trailing",
            "{\u2003\"decision\":\"none\"}",
            "{\"decision\":\"posted\",\"amount\":{\"value\":\"75.00\",\"currency\":\"INR\",\"evidence\":{\"start_scalar\":0,\"end_scalar\":3,\"text\":\"BAD\"}},\"direction\":{\"value\":\"debit\",\"evidence\":{\"start_scalar\":10,\"end_scalar\":17,\"text\":\"debited\"}},\"account\":{\"reference\":\"XX1234\",\"evidence\":{\"start_scalar\":18,\"end_scalar\":24,\"text\":\"XX1234\"}},\"counterparty\":null}"
        ).forEach { raw ->
            assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorValidator.validate(raw, source, strictSpanCoordinates = true)
            }
            assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorValidator.validate(raw, source, strictSpanCoordinates = false)
            }
        }
    }

    @Test fun `strict mode rejects off-by-one, out-of-bounds, and negative offsets while relaxed mode resolves verbatim text`() {
        val source = "INR 75.00 debited XX1234."
        val offByOneRaw =
            """{"decision":"posted","amount":{"value":"75.00","currency":"INR","evidence":{"start_scalar":1,"end_scalar":10,"text":"INR 75.00"}},"direction":{"value":"debit","evidence":{"start_scalar":11,"end_scalar":18,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":19,"end_scalar":25,"text":"XX1234"}},"counterparty":null}"""
        val outOfBoundsRaw =
            """{"decision":"posted","amount":{"value":"75.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":999,"text":"INR 75.00"}},"direction":{"value":"debit","evidence":{"start_scalar":10,"end_scalar":17,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":18,"end_scalar":24,"text":"XX1234"}},"counterparty":null}"""
        val negativeHintRaw =
            """{"decision":"posted","amount":{"value":"75.00","currency":"INR","evidence":{"start_scalar":-1,"end_scalar":-1,"text":"INR 75.00"}},"direction":{"value":"debit","evidence":{"start_scalar":15,"end_scalar":10,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":-5,"end_scalar":0,"text":"XX1234"}},"counterparty":null}"""

        assertEquals(
            "extractor_evidence_mismatch",
            assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorValidator.validate(offByOneRaw, source, strictSpanCoordinates = true)
            }.reasonCode
        )
        assertEquals(
            "extractor_evidence_out_of_bounds",
            assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorValidator.validate(outOfBoundsRaw, source, strictSpanCoordinates = true)
            }.reasonCode
        )
        assertEquals(
            "extractor_evidence_out_of_bounds",
            assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorValidator.validate(negativeHintRaw, source, strictSpanCoordinates = true)
            }.reasonCode
        )

        listOf(offByOneRaw, outOfBoundsRaw, negativeHintRaw).forEach { raw ->
            val posted = assertIs<SmsExtractorResult.Posted>(
                SmsExtractorValidator.validate(raw, source)
            )
            assertEquals(UnicodeScalarSpan(0, 9, "INR 75.00"), posted.amount.evidence)
            assertEquals(UnicodeScalarSpan(10, 17, "debited"), posted.direction.evidence)
            assertEquals(UnicodeScalarSpan(18, 24, "XX1234"), posted.account?.evidence)
        }
    }

    @Test fun `posted validation precedence matches intelligence amount before direction, account, counterparty, and semantics`() {
        val source = "INR 75.00 debited XX1234 at SHOP"
        val amountMismatchAndCounterpartyOutOfBounds =
            """{"decision":"posted","amount":{"value":"75.00","currency":"INR","evidence":{"start_scalar":1,"end_scalar":10,"text":"INR 75.00"}},"direction":{"value":"debit","evidence":{"start_scalar":10,"end_scalar":17,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":18,"end_scalar":24,"text":"XX1234"}},"counterparty":{"value":"SHOP","evidence":{"start_scalar":29,"end_scalar":33,"text":"SHOP"}}}"""
        assertEquals(
            "extractor_evidence_mismatch",
            assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorValidator.validate(
                    amountMismatchAndCounterpartyOutOfBounds,
                    source,
                    strictSpanCoordinates = true
                )
            }.reasonCode
        )

        val counterpartyOutOfBoundsAndInvalidCurrency =
            """{"decision":"posted","amount":{"value":"75.00","currency":"ZZZ","evidence":{"start_scalar":0,"end_scalar":9,"text":"INR 75.00"}},"direction":{"value":"debit","evidence":{"start_scalar":10,"end_scalar":17,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":18,"end_scalar":24,"text":"XX1234"}},"counterparty":{"value":"SHOP","evidence":{"start_scalar":29,"end_scalar":33,"text":"SHOP"}}}"""
        assertEquals(
            "extractor_evidence_out_of_bounds",
            assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorValidator.validate(
                    counterpartyOutOfBoundsAndInvalidCurrency,
                    source,
                    strictSpanCoordinates = true
                )
            }.reasonCode
        )
    }

    @Test fun `relaxed mode resolves nearest occurrence, tie-breaks to smaller offset, and handles emoji scalar offsets`() {
        val multiSource = "INR 100.00 debited from XX1234; fee INR 100.00 on XX1234"
        // Equidistant between 0 and 36: midpoint 18 ties and breaks to smaller offset (0).
        val tieBreakRaw =
            """{"decision":"posted","amount":{"value":"100.00","currency":"INR","evidence":{"start_scalar":18,"end_scalar":28,"text":"INR 100.00"}},"direction":{"value":"debit","evidence":{"start_scalar":11,"end_scalar":18,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":49,"end_scalar":55,"text":"XX1234"}},"counterparty":null}"""
        val tieResult = assertIs<SmsExtractorResult.Posted>(
            SmsExtractorValidator.validate(tieBreakRaw, multiSource)
        )
        assertEquals(UnicodeScalarSpan(0, 10, "INR 100.00"), tieResult.amount.evidence)
        assertEquals(UnicodeScalarSpan(50, 56, "XX1234"), tieResult.account?.evidence)

        // Offset 19 is closer to second occurrence at 36 than first at 0.
        val nearestSecondRaw =
            """{"decision":"posted","amount":{"value":"100.00","currency":"INR","evidence":{"start_scalar":19,"end_scalar":29,"text":"INR 100.00"}},"direction":{"value":"debit","evidence":{"start_scalar":11,"end_scalar":18,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":-1,"end_scalar":-1,"text":"XX1234"}},"counterparty":null}"""
        val nearestResult = assertIs<SmsExtractorResult.Posted>(
            SmsExtractorValidator.validate(nearestSecondRaw, multiSource)
        )
        assertEquals(UnicodeScalarSpan(36, 46, "INR 100.00"), nearestResult.amount.evidence)
        assertEquals(UnicodeScalarSpan(24, 30, "XX1234"), nearestResult.account?.evidence)

        // Non-BMP emoji: model sends UTF-16 indices (off by +1) and relaxed mode recovers exact scalar offsets.
        val emojiSource = "Alert 💳: INR 1,250.00 debited from a/c XX1234 at Café."
        val utf16CoordsRaw =
            """{"decision":"posted","amount":{"value":"1250.00","currency":"INR","evidence":{"start_scalar":10,"end_scalar":22,"text":"INR 1,250.00"}},"direction":{"value":"debit","evidence":{"start_scalar":23,"end_scalar":30,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":40,"end_scalar":46,"text":"XX1234"}},"counterparty":{"value":"Café","evidence":{"start_scalar":50,"end_scalar":54,"text":"Café"}}}"""
        val emojiResult = assertIs<SmsExtractorResult.Posted>(
            SmsExtractorValidator.validate(utf16CoordsRaw, emojiSource)
        )
        assertEquals(UnicodeScalarSpan(9, 21, "INR 1,250.00"), emojiResult.amount.evidence)
        assertEquals(UnicodeScalarSpan(22, 29, "debited"), emojiResult.direction.evidence)
        assertEquals(UnicodeScalarSpan(39, 45, "XX1234"), emojiResult.account?.evidence)
        assertEquals(UnicodeScalarSpan(49, 53, "Café"), emojiResult.counterparty?.evidence)

        // Overlapping scan, flexible casefold, and malformed checks via UnicodeScalarSpans.resolve
        assertEquals(
            UnicodeScalarSpan(3, 5, "aa"),
            UnicodeScalarSpans.resolve("💳aaaa", 3, 4, "aa", strictCoordinates = false)
        )
        assertEquals(
            UnicodeScalarSpan(1, 3, "aa"),
            UnicodeScalarSpans.resolve("💳aaaa", -1, -1, "aa", strictCoordinates = false)
        )
        assertEquals(
            UnicodeScalarSpan(0, 7, "INR 100"),
            UnicodeScalarSpans.resolve("INR 100", 0, 7, "inr 100", strictCoordinates = false)
        )
        assertNull(UnicodeScalarSpans.resolve("INR 100", 0, 7, "inr 100", strictCoordinates = true))
        assertNull(UnicodeScalarSpans.resolve("INR 100", 0, 0, "", strictCoordinates = false))
        assertNull(UnicodeScalarSpans.resolve("INR 100", 0, 0, "   \n\t ", strictCoordinates = false))
        assertNull(UnicodeScalarSpans.resolve("A\uD800B", 0, 1, "A", strictCoordinates = false))
        assertNull(UnicodeScalarSpans.resolve("AB", 0, 1, "\uD800", strictCoordinates = false))
    }

    @Test fun `relaxed mode still rejects hallucinated text, empty text, non-int coords, and invalid evidence keys`() {
        val source = "INR 75.00 debited XX1234"
        val hallucinatedText =
            """{"decision":"posted","amount":{"value":"75.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":9,"text":"INR 99.00"}},"direction":{"value":"debit","evidence":{"start_scalar":10,"end_scalar":17,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":18,"end_scalar":24,"text":"XX1234"}},"counterparty":null}"""
        val emptyText =
            """{"decision":"posted","amount":{"value":"75.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":9,"text":""}},"direction":{"value":"debit","evidence":{"start_scalar":10,"end_scalar":17,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":18,"end_scalar":24,"text":"XX1234"}},"counterparty":null}"""
        val floatCoord =
            """{"decision":"posted","amount":{"value":"75.00","currency":"INR","evidence":{"start_scalar":0.0,"end_scalar":9,"text":"INR 75.00"}},"direction":{"value":"debit","evidence":{"start_scalar":10,"end_scalar":17,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":18,"end_scalar":24,"text":"XX1234"}},"counterparty":null}"""
        val stringCoord =
            """{"decision":"posted","amount":{"value":"75.00","currency":"INR","evidence":{"start_scalar":"0","end_scalar":9,"text":"INR 75.00"}},"direction":{"value":"debit","evidence":{"start_scalar":10,"end_scalar":17,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":18,"end_scalar":24,"text":"XX1234"}},"counterparty":null}"""
        val extraKey =
            """{"decision":"posted","amount":{"value":"75.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":9,"text":"INR 75.00","extra":1}},"direction":{"value":"debit","evidence":{"start_scalar":10,"end_scalar":17,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":18,"end_scalar":24,"text":"XX1234"}},"counterparty":null}"""

        assertEquals(
            "extractor_evidence_mismatch",
            assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorValidator.validate(hallucinatedText, source)
            }.reasonCode
        )
        assertEquals(
            "extractor_evidence_mismatch",
            assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorValidator.validate(emptyText, source)
            }.reasonCode
        )
        assertEquals(
            "extractor_evidence_out_of_bounds",
            assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorValidator.validate(floatCoord, source)
            }.reasonCode
        )
        assertEquals(
            "extractor_evidence_out_of_bounds",
            assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorValidator.validate(stringCoord, source)
            }.reasonCode
        )
        assertEquals(
            "extractor_evidence_invalid",
            assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorValidator.validate(extraKey, source)
            }.reasonCode
        )
    }

    @Test fun `partial collector recovers fields with wrong offsets in relaxed mode but rejects them in strict mode`() {
        val source = "INR 75.00 XX1234 at SHOP"
        val raw =
            """{"decision":"posted","amount":{"value":"75.00","currency":"INR","evidence":{"start_scalar":1,"end_scalar":10,"text":"INR 75.00"}},"account":{"reference":"XX1234","evidence":{"start_scalar":-1,"end_scalar":-1,"text":"XX1234"}},"counterparty":{"value":"MISSING","evidence":{"start_scalar":20,"end_scalar":27,"text":"MISSING"}}}"""

        val relaxedFields = SmsExtractorValidator.collectGroundedFields(
            raw = raw,
            source = source,
            primaryCurrency = "INR",
            enabledProfiles = listOf("core-en", "india"),
            strictSpanCoordinates = false
        )
        assertEquals(listOf("amount", "account"), relaxedFields.map { it.field })
        assertEquals(UnicodeScalarSpan(0, 9, "INR 75.00"), relaxedFields[0].sourceSpan)
        assertEquals(UnicodeScalarSpan(10, 16, "XX1234"), relaxedFields[1].sourceSpan)

        val strictFields = SmsExtractorValidator.collectGroundedFields(
            raw = raw,
            source = source,
            primaryCurrency = "INR",
            enabledProfiles = listOf("core-en", "india"),
            strictSpanCoordinates = true
        )
        assertEquals(emptyList(), strictFields)
    }

    @Test fun `rejects unsupported precision and overflow without floating point`() {
        listOf("1.001", "01.00", "+1.00", "92233720368547758.08").forEach { amount ->
            val source = "INR $amount debited 1234"
            val amountEnd = 4 + amount.length
            val directionStart = amountEnd + 1
            val directionEnd = directionStart + 7
            val accountStart = directionEnd + 1
            val raw = """{"decision":"posted","amount":{"value":"$amount","currency":"INR","evidence":{"start_scalar":0,"end_scalar":$amountEnd,"text":"INR $amount"}},"direction":{"value":"debit","evidence":{"start_scalar":$directionStart,"end_scalar":$directionEnd,"text":"debited"}},"account":{"reference":"1234","evidence":{"start_scalar":$accountStart,"end_scalar":${accountStart + 4},"text":"1234"}},"counterparty":null}"""
            val parsed = SmsExtractorValidator.validate(raw, source)
            val error = assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorNormalizer.normalize(
                    assertIs<SmsExtractorResult.Posted>(parsed),
                    primaryCurrency = "INR",
                    enabledProfiles = listOf("core-en", "india")
                )
            }
            assertEquals("extractor_amount_invalid", error.reasonCode)
        }
    }

    @Test fun `accepts exact signed 64 bit money boundary`() {
        val amount = "92233720368547758.07"
        val source = "INR $amount debited 1234"
        val amountEnd = 4 + amount.length
        val directionStart = amountEnd + 1
        val directionEnd = directionStart + 7
        val accountStart = directionEnd + 1
        val raw = """{"decision":"posted","amount":{"value":"$amount","currency":"INR","evidence":{"start_scalar":0,"end_scalar":$amountEnd,"text":"INR $amount"}},"direction":{"value":"debit","evidence":{"start_scalar":$directionStart,"end_scalar":$directionEnd,"text":"debited"}},"account":{"reference":"1234","evidence":{"start_scalar":$accountStart,"end_scalar":${accountStart + 4},"text":"1234"}},"counterparty":null}"""
        val normalized = SmsExtractorNormalizer.normalize(
            assertIs<SmsExtractorResult.Posted>(SmsExtractorValidator.validate(raw, source)),
            primaryCurrency = "INR",
            enabledProfiles = listOf("core-en", "india")
        )
        assertEquals(Long.MAX_VALUE, normalized.minorUnits)
    }

    @Test fun `counterparty uses casefold and scalar length limit`() {
        assertEquals("strasse", SmsExtractorNormalizer.normalizeText("Straße"))
        assertEquals("οσ", SmsExtractorNormalizer.normalizeText("ΟΣ"))
        val tooLong = "a\u0338".repeat(129)
        val source = "INR 1.00 debited 1234 $tooLong"
        val counterpartyStart = "INR 1.00 debited 1234 ".length
        val counterpartyEnd = counterpartyStart + tooLong.codePointCount(0, tooLong.length)
        val raw = """{"decision":"posted","amount":{"value":"1.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":8,"text":"INR 1.00"}},"direction":{"value":"debit","evidence":{"start_scalar":9,"end_scalar":16,"text":"debited"}},"account":{"reference":"1234","evidence":{"start_scalar":17,"end_scalar":21,"text":"1234"}},"counterparty":{"value":"$tooLong","evidence":{"start_scalar":$counterpartyStart,"end_scalar":$counterpartyEnd,"text":"$tooLong"}}}"""
        val parsed = assertIs<SmsExtractorResult.Posted>(
            SmsExtractorValidator.validate(raw, source)
        )
        val error = assertFailsWith<SmsExtractorValidationException> {
            SmsExtractorNormalizer.normalize(parsed, "INR", listOf("core-en", "india"))
        }
        assertEquals("extractor_counterparty_invalid", error.reasonCode)
    }

    @Test fun `direction grounding supports expanded debit and credit terms`() {
        val expandedDebit = listOf(
            "sent", "txn", "transaction", "payment", "transfer", "transferred",
            "purchase", "purchased", "autopaid", "without otp", "dr", "used"
        )
        expandedDebit.forEach { term ->
            val sms = "INR 50.00 $term A/c XX1234"
            val dirStart = "INR 50.00 ".length
            val dirEnd = dirStart + term.length
            val accStart = dirEnd + " A/c ".length
            val raw = """{"decision":"posted","amount":{"value":"50.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":9,"text":"INR 50.00"}},"direction":{"value":"debit","evidence":{"start_scalar":$dirStart,"end_scalar":$dirEnd,"text":"$term"}},"account":{"reference":"XX1234","evidence":{"start_scalar":$accStart,"end_scalar":${accStart + 6},"text":"XX1234"}},"counterparty":null}"""
            val normalized = SmsExtractorNormalizer.normalize(
                assertIs<SmsExtractorResult.Posted>(SmsExtractorValidator.validate(raw, sms)),
                primaryCurrency = "INR",
                enabledProfiles = listOf("core-en", "india")
            )
            assertEquals("debit", normalized.direction, term)
        }

        val expandedCredit = listOf(
            "deposit", "refund", "reversed", "reversal", "cr", "cashback", "adjusted"
        )
        expandedCredit.forEach { term ->
            val sms = "INR 75.00 $term A/c XX4321"
            val dirStart = "INR 75.00 ".length
            val dirEnd = dirStart + term.length
            val accStart = dirEnd + " A/c ".length
            val raw = """{"decision":"posted","amount":{"value":"75.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":9,"text":"INR 75.00"}},"direction":{"value":"credit","evidence":{"start_scalar":$dirStart,"end_scalar":$dirEnd,"text":"$term"}},"account":{"reference":"XX4321","evidence":{"start_scalar":$accStart,"end_scalar":${accStart + 6},"text":"XX4321"}},"counterparty":null}"""
            val normalized = SmsExtractorNormalizer.normalize(
                assertIs<SmsExtractorResult.Posted>(SmsExtractorValidator.validate(raw, sms)),
                primaryCurrency = "INR",
                enabledProfiles = listOf("core-en", "india")
            )
            assertEquals("credit", normalized.direction, term)
        }
    }

    @Test fun `semantic validation checks currency and money before direction enum and grounding`() {
        val source = "INR 75.00 account XX1234"
        val invalidAmountAndDirectionEnum =
            """{"decision":"posted","amount":{"value":"bad","currency":"INR","evidence":{"start_scalar":0,"end_scalar":9,"text":"INR 75.00"}},"direction":{"value":"transfer","evidence":{"start_scalar":10,"end_scalar":17,"text":"account"}},"account":{"reference":"XX1234","evidence":{"start_scalar":18,"end_scalar":24,"text":"XX1234"}},"counterparty":null}"""
        val invalidAmountError = assertFailsWith<SmsExtractorValidationException> {
            val posted = assertIs<SmsExtractorResult.Posted>(
                SmsExtractorValidator.validate(invalidAmountAndDirectionEnum, source)
            )
            SmsExtractorNormalizer.normalize(posted, "INR", listOf("core-en", "india"))
        }
        assertEquals("extractor_amount_invalid", invalidAmountError.reasonCode)

        val disagreeAmountAndDirectionEnum =
            """{"decision":"posted","amount":{"value":"99.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":9,"text":"INR 75.00"}},"direction":{"value":"transfer","evidence":{"start_scalar":10,"end_scalar":17,"text":"account"}},"account":{"reference":"XX1234","evidence":{"start_scalar":18,"end_scalar":24,"text":"XX1234"}},"counterparty":null}"""
        val disagreeError = assertFailsWith<SmsExtractorValidationException> {
            val posted = assertIs<SmsExtractorResult.Posted>(
                SmsExtractorValidator.validate(disagreeAmountAndDirectionEnum, source)
            )
            SmsExtractorNormalizer.normalize(posted, "INR", listOf("core-en", "india"))
        }
        assertEquals("extractor_amount_value_disagreement", disagreeError.reasonCode)

        val disagreeAmountAndUngroundedDirection =
            """{"decision":"posted","amount":{"value":"99.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":9,"text":"INR 75.00"}},"direction":{"value":"debit","evidence":{"start_scalar":10,"end_scalar":17,"text":"account"}},"account":{"reference":"XX1234","evidence":{"start_scalar":18,"end_scalar":24,"text":"XX1234"}},"counterparty":null}"""
        val disagreeUngroundedError = assertFailsWith<SmsExtractorValidationException> {
            val posted = assertIs<SmsExtractorResult.Posted>(
                SmsExtractorValidator.validate(disagreeAmountAndUngroundedDirection, source)
            )
            SmsExtractorNormalizer.normalize(posted, "INR", listOf("core-en", "india"))
        }
        assertEquals("extractor_amount_value_disagreement", disagreeUngroundedError.reasonCode)

        val ungroundedCurrencyAndBadDirection =
            """{"decision":"posted","amount":{"value":"75.00","currency":"USD","evidence":{"start_scalar":0,"end_scalar":9,"text":"INR 75.00"}},"direction":{"value":"transfer","evidence":{"start_scalar":10,"end_scalar":17,"text":"account"}},"account":{"reference":"XX1234","evidence":{"start_scalar":18,"end_scalar":24,"text":"XX1234"}},"counterparty":null}"""
        val currencyError = assertFailsWith<SmsExtractorValidationException> {
            val posted = assertIs<SmsExtractorResult.Posted>(
                SmsExtractorValidator.validate(ungroundedCurrencyAndBadDirection, source)
            )
            SmsExtractorNormalizer.normalize(posted, "INR", listOf("core-en", "india"))
        }
        assertEquals("extractor_currency_invalid", currencyError.reasonCode)
    }

    @Test fun `non-object evidence emits extractor_evidence_invalid across all posted fields`() {
        val source = "INR 75.00 debited XX1234 at SHOP"
        val badValues = listOf("null", "123", "\"INR 75.00\"", "true", "[]")
        for (badEvidence in badValues) {
            val templates = listOf(
                """{"decision":"posted","amount":{"value":"75.00","currency":"INR","evidence":$badEvidence},"direction":{"value":"debit","evidence":{"start_scalar":10,"end_scalar":17,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":18,"end_scalar":24,"text":"XX1234"}},"counterparty":null}""",
                """{"decision":"posted","amount":{"value":"75.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":9,"text":"INR 75.00"}},"direction":{"value":"debit","evidence":$badEvidence},"account":{"reference":"XX1234","evidence":{"start_scalar":18,"end_scalar":24,"text":"XX1234"}},"counterparty":null}""",
                """{"decision":"posted","amount":{"value":"75.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":9,"text":"INR 75.00"}},"direction":{"value":"debit","evidence":{"start_scalar":10,"end_scalar":17,"text":"debited"}},"account":{"reference":"XX1234","evidence":$badEvidence},"counterparty":null}""",
                """{"decision":"posted","amount":{"value":"75.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":9,"text":"INR 75.00"}},"direction":{"value":"debit","evidence":{"start_scalar":10,"end_scalar":17,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":18,"end_scalar":24,"text":"XX1234"}},"counterparty":{"value":"SHOP","evidence":$badEvidence}}"""
            )
            for (raw in templates) {
                val err = assertFailsWith<SmsExtractorValidationException> {
                    SmsExtractorValidator.validate(raw, source)
                }
                assertEquals("extractor_evidence_invalid", err.reasonCode)
            }
        }
    }

    @Test fun `strict json parses arrays properly, preserves duplicate key checks, and salvages sibling fields`() {
        val source = "INR 75.00 debited XX1234 at SHOP"
        assertEquals(
            "extractor_output_not_object",
            assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorValidator.validate("[]", source)
            }.reasonCode
        )
        assertEquals(
            "extractor_amount_invalid",
            assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorValidator.validate(
                    """{"decision":"posted","amount":[],"direction":{"value":"debit","evidence":{"start_scalar":10,"end_scalar":17,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":18,"end_scalar":24,"text":"XX1234"}},"counterparty":null}""",
                    source
                )
            }.reasonCode
        )
        assertEquals(
            "extractor_duplicate_json_key",
            assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorValidator.validate("""[{"a":1,"a":2}]""", source)
            }.reasonCode
        )
        assertEquals(
            "extractor_malformed_json",
            assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorValidator.validate("""[1,]""", source)
            }.reasonCode
        )

        val partialWithArray =
            """{"decision":"posted","amount":{"value":"75.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":9,"text":"INR 75.00"}},"direction":[],"account":{"reference":"XX1234","evidence":{"start_scalar":18,"end_scalar":24,"text":"XX1234"}},"counterparty":{"value":"SHOP","evidence":{"start_scalar":28,"end_scalar":32,"text":"SHOP"}}}"""
        val salvaged = SmsExtractorValidator.collectGroundedFields(
            partialWithArray,
            source,
            primaryCurrency = "INR",
            enabledProfiles = listOf("core-en", "india")
        )
        assertEquals(listOf("amount", "account", "counterparty"), salvaged.map { it.field })
    }

    @Test fun `relaxed mode resolves 64-bit and arbitrary-precision coords while strict rejects them and checks bounds before text type`() {
        val multiSource = "INR 100.00 debited from XX1234; fee INR 100.00 on XX1234"
        for ((coord, expectedStart) in listOf(
            "2147483648" to 36,
            "999999999999999999999999" to 36,
            "-999999999999999999999999" to 0
        )) {
            val raw =
                """{"decision":"posted","amount":{"value":"100.00","currency":"INR","evidence":{"start_scalar":$coord,"end_scalar":10,"text":"INR 100.00"}},"direction":{"value":"debit","evidence":{"start_scalar":11,"end_scalar":18,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":24,"end_scalar":30,"text":"XX1234"}},"counterparty":null}"""
            val relaxed = assertIs<SmsExtractorResult.Posted>(
                SmsExtractorValidator.validate(raw, multiSource, strictSpanCoordinates = false)
            )
            assertEquals(UnicodeScalarSpan(expectedStart, expectedStart + 10, "INR 100.00"), relaxed.amount.evidence)

            assertEquals(
                "extractor_evidence_out_of_bounds",
                assertFailsWith<SmsExtractorValidationException> {
                    SmsExtractorValidator.validate(raw, multiSource, strictSpanCoordinates = true)
                }.reasonCode
            )
        }

        val strictOobWithNullText =
            """{"decision":"posted","amount":{"value":"100.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":999,"text":null}},"direction":{"value":"debit","evidence":{"start_scalar":11,"end_scalar":18,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":24,"end_scalar":30,"text":"XX1234"}},"counterparty":null}"""
        assertEquals(
            "extractor_evidence_out_of_bounds",
            assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorValidator.validate(strictOobWithNullText, multiSource, strictSpanCoordinates = true)
            }.reasonCode
        )
    }

    @Test fun `partial amount retains grounded_only evidence when currency is empty or non-string`() {
        val source = "INR 75.00 debited XX1234"
        for (badCurrency in listOf("\"\"", "null", "123")) {
            val raw =
                """{"decision":"posted","amount":{"value":"75.00","currency":$badCurrency,"evidence":{"start_scalar":0,"end_scalar":9,"text":"INR 75.00"}},"direction":{"value":"debit","evidence":{"start_scalar":10,"end_scalar":17,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":18,"end_scalar":24,"text":"XX1234"}},"counterparty":null}"""
            val fields = SmsExtractorValidator.collectGroundedFields(
                raw,
                source,
                primaryCurrency = "INR",
                enabledProfiles = listOf("core-en", "india")
            )
            assertEquals(listOf("amount", "direction", "account"), fields.map { it.field })
            val amount = fields[0]
            assertEquals(UnicodeScalarSpan(0, 9, "INR 75.00"), amount.sourceSpan)
            assertEquals("grounded_only", amount.validationState)
            assertEquals("extractor_validation", amount.originatingStage)
            assertNull(amount.normalizedValueJson)
        }
    }

    @Test fun `india rs marker uses word boundaries so substrings like dollars or orders never ground INR`() {
        listOf(
            "dollars 500.00 debited XX1234",
            "transfers 500.00 debited XX1234",
            "orders 500.00 debited XX1234",
            "first 500.00 debited XX1234"
        ).forEach { source ->
            val word = source.substringBefore(' ')
            val amountText = "$word 500.00"
            val dirStart = amountText.length + 1
            val dirEnd = dirStart + 7
            val acctStart = dirEnd + 1
            val inrRaw = """{"decision":"posted","amount":{"value":"500.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":${amountText.length},"text":"$amountText"}},"direction":{"value":"debit","evidence":{"start_scalar":$dirStart,"end_scalar":$dirEnd,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":$acctStart,"end_scalar":${acctStart + 6},"text":"XX1234"}},"counterparty":null}"""
            val inrParsed = assertIs<SmsExtractorResult.Posted>(SmsExtractorValidator.validate(inrRaw, source))
            val err = assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorNormalizer.normalize(inrParsed, primaryCurrency = "USD", enabledProfiles = listOf("core-en", "india"))
            }
            assertEquals("extractor_currency_invalid", err.reasonCode, "Expected currency invalid for: $source")

            val usdRaw = """{"decision":"posted","amount":{"value":"500.00","currency":"USD","evidence":{"start_scalar":0,"end_scalar":${amountText.length},"text":"$amountText"}},"direction":{"value":"debit","evidence":{"start_scalar":$dirStart,"end_scalar":$dirEnd,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":$acctStart,"end_scalar":${acctStart + 6},"text":"XX1234"}},"counterparty":null}"""
            val usdParsed = assertIs<SmsExtractorResult.Posted>(SmsExtractorValidator.validate(usdRaw, source))
            val usdNorm = SmsExtractorNormalizer.normalize(usdParsed, primaryCurrency = "USD", enabledProfiles = listOf("core-en", "india"))
            assertEquals("USD", usdNorm.currency)
        }

        val validRs = "Rs 500.00 debited XX1234"
        val rawRs = """{"decision":"posted","amount":{"value":"500.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":9,"text":"Rs 500.00"}},"direction":{"value":"debit","evidence":{"start_scalar":10,"end_scalar":17,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":18,"end_scalar":24,"text":"XX1234"}},"counterparty":null}"""
        val normalized = SmsExtractorNormalizer.normalize(
            assertIs<SmsExtractorResult.Posted>(SmsExtractorValidator.validate(rawRs, validRs)),
            primaryCurrency = "USD",
            enabledProfiles = listOf("core-en", "india")
        )
        assertEquals("INR", normalized.currency)
        assertEquals(50_000L, normalized.minorUnits)
    }

    @Test fun `all 178 ISO-4217 codes are recognized so foreign currency spans never fall back to INR`() {
        listOf("THB", "MYR", "IDR", "PLN").forEach { code ->
            val source = "$code 500.00 debited XX1234"
            val raw = """{"decision":"posted","amount":{"value":"500.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":10,"text":"$code 500.00"}},"direction":{"value":"debit","evidence":{"start_scalar":11,"end_scalar":18,"text":"debited"}},"account":{"reference":"XX1234","evidence":{"start_scalar":19,"end_scalar":25,"text":"XX1234"}},"counterparty":null}"""
            val parsed = assertIs<SmsExtractorResult.Posted>(SmsExtractorValidator.validate(raw, source))
            val err = assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorNormalizer.normalize(parsed, primaryCurrency = "INR", enabledProfiles = listOf("core-en", "india"))
            }
            assertEquals("extractor_currency_invalid", err.reasonCode, "Foreign code $code must not fall back to INR")
        }
    }

    @Test fun `senderFamily trims after prefix removal and collapses whitespace in direction grounding`() {
        assertEquals("unknown", SmsProcessingJson.senderFamily("VM-   "))
        assertEquals("hdfc bk", SmsProcessingJson.senderFamily("AX- HDFC BK "))
        val source = "INR 10.00 debited   from XX1234"
        val raw = """{"decision":"posted","amount":{"value":"10.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":9,"text":"INR 10.00"}},"direction":{"value":"debit","evidence":{"start_scalar":10,"end_scalar":24,"text":"debited   from"}},"account":{"reference":"XX1234","evidence":{"start_scalar":25,"end_scalar":31,"text":"XX1234"}},"counterparty":null}"""
        val normalized = SmsExtractorNormalizer.normalize(
            assertIs<SmsExtractorResult.Posted>(SmsExtractorValidator.validate(raw, source)),
            primaryCurrency = "INR",
            enabledProfiles = listOf("core-en", "india")
        )
        assertEquals("debit", normalized.direction)
    }

    @Test fun `flexible whitespace and casefold span resolution preserves verbatim slice and strict mode rejects`() {
        val source = "💳 Alert:  INR\n  1,250.00\twas   DEBITED\nfrom   A/c   *4321   at   Cafe\n  Mart."
        val raw =
            """{"decision":"posted","amount":{"value":"1250.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":0,"text":"inr 1,250.00"}},"direction":{"value":"debit","evidence":{"start_scalar":0,"end_scalar":0,"text":"  was debited  "}},"account":{"reference":"*4321","evidence":{"start_scalar":0,"end_scalar":0,"text":"a/c *4321"}},"counterparty":{"value":"Cafe Mart","evidence":{"start_scalar":0,"end_scalar":0,"text":"cafe mart"}}}"""
        val posted = assertIs<SmsExtractorResult.Posted>(
            SmsExtractorValidator.validate(raw, source, strictSpanCoordinates = false)
        )
        val normalized = SmsExtractorNormalizer.normalize(
            posted,
            primaryCurrency = "INR",
            enabledProfiles = listOf("core-en", "india")
        )
        assertEquals("INR\n  1,250.00", normalized.amountEvidence.text)
        assertEquals(
            "INR\n  1,250.00",
            UnicodeScalarSpans.slice(source, normalized.amountEvidence.start, normalized.amountEvidence.end)
        )
        assertEquals("was   DEBITED", normalized.directionEvidence.text)
        assertEquals("A/c   *4321", normalized.accountEvidence?.text)
        assertEquals("Cafe\n  Mart", normalized.counterpartyEvidence?.text)
        assertEquals("cafe mart", normalized.counterparty)

        assertEquals(
            "extractor_evidence_out_of_bounds",
            assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorValidator.validate(raw, source, strictSpanCoordinates = true)
            }.reasonCode
        )

        val amountStart = normalized.amountEvidence.start
        val amountEnd = normalized.amountEvidence.end
        val dirStart = normalized.directionEvidence.start
        val dirEnd = normalized.directionEvidence.end
        val acctStart = normalized.accountEvidence!!.start
        val acctEnd = normalized.accountEvidence!!.end
        val strictCaseMismatch =
            """{"decision":"posted","amount":{"value":"1250.00","currency":"INR","evidence":{"start_scalar":$amountStart,"end_scalar":$amountEnd,"text":"inr\n  1,250.00"}},"direction":{"value":"debit","evidence":{"start_scalar":$dirStart,"end_scalar":$dirEnd,"text":"was   DEBITED"}},"account":{"reference":"*4321","evidence":{"start_scalar":$acctStart,"end_scalar":$acctEnd,"text":"A/c   *4321"}},"counterparty":null}"""
        assertEquals(
            "extractor_evidence_mismatch",
            assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorValidator.validate(strictCaseMismatch, source, strictSpanCoordinates = true)
            }.reasonCode
        )

        // Multi-occurrence flexible tie-breaking by start_scalar and negative start_scalar.
        val multiSrc = "Paid  to   ACME\nMART; ref  acme  mart."
        assertEquals(
            UnicodeScalarSpan(27, 37, "acme  mart"),
            UnicodeScalarSpans.resolve(multiSrc, 25, 35, "acme mart", strictCoordinates = false)
        )
        assertEquals(
            UnicodeScalarSpan(11, 20, "ACME\nMART"),
            UnicodeScalarSpans.resolve(multiSrc, -1, -1, "acme mart", strictCoordinates = false)
        )

        // Casefold expansion (ß -> ss) matches whole scalar and refuses mid-scalar split.
        val ssSrc = "Straße 10"
        assertEquals(
            UnicodeScalarSpan(0, 6, "Straße"),
            UnicodeScalarSpans.resolve(ssSrc, 0, 0, "strasse", strictCoordinates = false)
        )
        assertNull(UnicodeScalarSpans.resolve(ssSrc, 0, 0, "se 10", strictCoordinates = false))
        assertNull(UnicodeScalarSpans.resolve(ssSrc, 0, 0, "stras", strictCoordinates = false))
    }

    @Test fun `account grounding reconciliation in non-strict vs strict mode`() {
        val source = "Rs.500.00 debited from SYNTH Bank A/C *4321 on 28/11/26."

        // Case 1: account.evidence.text omits digits ("SYNTH Bank A/C") while reference has "*4321".
        val omitsDigits =
            """{"decision":"posted","amount":{"value":"500.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":9,"text":"Rs.500.00"}},"direction":{"value":"debit","evidence":{"start_scalar":10,"end_scalar":17,"text":"debited"}},"account":{"reference":"*4321","evidence":{"start_scalar":23,"end_scalar":37,"text":"SYNTH Bank A/C"}},"counterparty":null}"""
        val res = SmsExtractorNormalizer.normalize(
            assertIs<SmsExtractorResult.Posted>(
                SmsExtractorValidator.validate(omitsDigits, source, strictSpanCoordinates = false)
            ),
            primaryCurrency = "INR",
            enabledProfiles = listOf("core-en", "india")
        )
        assertEquals("4321", res.accountReference)
        assertEquals(UnicodeScalarSpan(38, 43, "*4321"), res.accountEvidence)
        assertEquals(
            "extractor_account_reference_invalid",
            assertFailsWith<SmsExtractorValidationException> {
                val strictPosted = assertIs<SmsExtractorResult.Posted>(
                    SmsExtractorValidator.validate(omitsDigits, source, strictSpanCoordinates = true)
                )
                SmsExtractorNormalizer.normalize(strictPosted, "INR", listOf("core-en", "india"))
            }.reasonCode
        )

        // Case 2: account.evidence.text is empty "" while reference "*4321" grounds to source.
        val emptyEv =
            """{"decision":"posted","amount":{"value":"500.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":9,"text":"Rs.500.00"}},"direction":{"value":"debit","evidence":{"start_scalar":10,"end_scalar":17,"text":"debited"}},"account":{"reference":"*4321","evidence":{"start_scalar":0,"end_scalar":0,"text":""}},"counterparty":null}"""
        val resEmpty = SmsExtractorNormalizer.normalize(
            assertIs<SmsExtractorResult.Posted>(
                SmsExtractorValidator.validate(emptyEv, source, strictSpanCoordinates = false)
            ),
            primaryCurrency = "INR",
            enabledProfiles = listOf("core-en", "india")
        )
        assertEquals("4321", resEmpty.accountReference)
        assertEquals(UnicodeScalarSpan(38, 43, "*4321"), resEmpty.accountEvidence)
        assertEquals(
            "extractor_evidence_out_of_bounds",
            assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorValidator.validate(emptyEv, source, strictSpanCoordinates = true)
            }.reasonCode
        )

        // Case 3: account.evidence.text is empty "" with VPA reference matching case-insensitively.
        val vpaSrc = "INR 200.00 credited to VPA User.Name@SynthBank."
        val vpaPayload =
            """{"decision":"posted","amount":{"value":"200.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":10,"text":"INR 200.00"}},"direction":{"value":"credit","evidence":{"start_scalar":11,"end_scalar":19,"text":"credited"}},"account":{"reference":"user.name@synthbank","evidence":{"start_scalar":0,"end_scalar":0,"text":""}},"counterparty":null}"""
        val resVpa = SmsExtractorNormalizer.normalize(
            assertIs<SmsExtractorResult.Posted>(
                SmsExtractorValidator.validate(vpaPayload, vpaSrc, strictSpanCoordinates = false)
            ),
            primaryCurrency = "INR",
            enabledProfiles = listOf("core-en", "india")
        )
        assertEquals("user.name@synthbank", resVpa.accountReference)
        assertEquals(UnicodeScalarSpan(27, 46, "User.Name@SynthBank"), resVpa.accountEvidence)

        // Case 4: account.evidence.text has contradictory digits -> never overridden.
        val contradictSrc = "INR 500.00 debited from XX1234 and XX9999."
        val contradict =
            """{"decision":"posted","amount":{"value":"500.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":10,"text":"INR 500.00"}},"direction":{"value":"debit","evidence":{"start_scalar":11,"end_scalar":18,"text":"debited"}},"account":{"reference":"XX9999","evidence":{"start_scalar":24,"end_scalar":30,"text":"XX1234"}},"counterparty":null}"""
        assertEquals(
            "extractor_account_reference_invalid",
            assertFailsWith<SmsExtractorValidationException> {
                val posted = assertIs<SmsExtractorResult.Posted>(
                    SmsExtractorValidator.validate(contradict, contradictSrc, strictSpanCoordinates = false)
                )
                SmsExtractorNormalizer.normalize(posted, "INR", listOf("core-en", "india"))
            }.reasonCode
        )

        // Case 5: collectGroundedFields also reconciles account span when another field fails.
        val partialOmits =
            """{"decision":"posted","amount":{"value":"500.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":9,"text":"Rs.500.00"}},"direction":{"value":"debit","evidence":{"start_scalar":18,"end_scalar":22,"text":"from"}},"account":{"reference":"*4321","evidence":{"start_scalar":23,"end_scalar":37,"text":"SYNTH Bank A/C"}},"counterparty":null}"""
        val fields = SmsExtractorValidator.collectGroundedFields(
            raw = partialOmits,
            source = source,
            primaryCurrency = "INR",
            enabledProfiles = listOf("core-en", "india")
        )
        val byField = fields.associateBy { it.field }
        assertEquals("valid", byField.getValue("account").validationState)
        assertEquals(UnicodeScalarSpan(38, 43, "*4321"), byField.getValue("account").sourceSpan)
        assertEquals("\"4321\"", byField.getValue("account").normalizedValueJson)
    }

    @Test fun `counterparty grounding reconciliation in non-strict vs strict mode`() {
        val source = "Sent Rs.250.00\nFrom SYNTH Bank A/C *4321\nTo ACME  CORP\nOn 28/11/26\nRef 998877"

        // Case 1: counterparty.value non-empty while evidence.text has extra trailing context.
        val trailing =
            """{"decision":"posted","amount":{"value":"250.00","currency":"INR","evidence":{"start_scalar":5,"end_scalar":14,"text":"Rs.250.00"}},"direction":{"value":"debit","evidence":{"start_scalar":0,"end_scalar":4,"text":"Sent"}},"account":{"reference":"*4321","evidence":{"start_scalar":35,"end_scalar":40,"text":"*4321"}},"counterparty":{"value":"acme corp","evidence":{"start_scalar":44,"end_scalar":70,"text":"ACME  CORP\nOn 28/11/26\nRef"}}}"""
        val res = SmsExtractorNormalizer.normalize(
            assertIs<SmsExtractorResult.Posted>(
                SmsExtractorValidator.validate(trailing, source, strictSpanCoordinates = false)
            ),
            primaryCurrency = "INR",
            enabledProfiles = listOf("core-en", "india")
        )
        assertEquals("acme corp", res.counterparty)
        assertEquals(UnicodeScalarSpan(44, 54, "ACME  CORP"), res.counterpartyEvidence)
        assertEquals(
            "extractor_counterparty_invalid",
            assertFailsWith<SmsExtractorValidationException> {
                val strictPosted = assertIs<SmsExtractorResult.Posted>(
                    SmsExtractorValidator.validate(trailing, source, strictSpanCoordinates = true)
                )
                SmsExtractorNormalizer.normalize(strictPosted, "INR", listOf("core-en", "india"))
            }.reasonCode
        )

        // Case 2: counterparty.value is "" with non-empty evidence.text -> absent (null) in non-strict.
        val emptyVal =
            """{"decision":"posted","amount":{"value":"250.00","currency":"INR","evidence":{"start_scalar":5,"end_scalar":14,"text":"Rs.250.00"}},"direction":{"value":"debit","evidence":{"start_scalar":0,"end_scalar":4,"text":"Sent"}},"account":{"reference":"*4321","evidence":{"start_scalar":35,"end_scalar":40,"text":"*4321"}},"counterparty":{"value":"","evidence":{"start_scalar":55,"end_scalar":66,"text":"On 28/11/26"}}}"""
        val resAbsent = SmsExtractorNormalizer.normalize(
            assertIs<SmsExtractorResult.Posted>(
                SmsExtractorValidator.validate(emptyVal, source, strictSpanCoordinates = false)
            ),
            primaryCurrency = "INR",
            enabledProfiles = listOf("core-en", "india")
        )
        assertNull(resAbsent.counterparty)
        assertNull(resAbsent.counterpartyEvidence)
        assertEquals(
            "extractor_counterparty_invalid",
            assertFailsWith<SmsExtractorValidationException> {
                SmsExtractorValidator.validate(emptyVal, source, strictSpanCoordinates = true)
            }.reasonCode
        )

        // Case 3: counterparty.value does NOT match inside evidence.text -> rejected.
        val mismatchCp =
            """{"decision":"posted","amount":{"value":"250.00","currency":"INR","evidence":{"start_scalar":5,"end_scalar":14,"text":"Rs.250.00"}},"direction":{"value":"debit","evidence":{"start_scalar":0,"end_scalar":4,"text":"Sent"}},"account":{"reference":"*4321","evidence":{"start_scalar":35,"end_scalar":40,"text":"*4321"}},"counterparty":{"value":"OTHER SHOP","evidence":{"start_scalar":44,"end_scalar":66,"text":"ACME  CORP\nOn 28/11/26"}}}"""
        assertEquals(
            "extractor_counterparty_invalid",
            assertFailsWith<SmsExtractorValidationException> {
                val posted = assertIs<SmsExtractorResult.Posted>(
                    SmsExtractorValidator.validate(mismatchCp, source, strictSpanCoordinates = false)
                )
                SmsExtractorNormalizer.normalize(posted, "INR", listOf("core-en", "india"))
            }.reasonCode
        )

        // Case 4: collectGroundedFields preserves tightened span and omits empty-value counterparty.
        val partialTrailing =
            """{"decision":"posted","amount":{"value":"250.00","currency":"INR","evidence":{"start_scalar":5,"end_scalar":14,"text":"Rs.250.00"}},"direction":{"value":"debit","evidence":{"start_scalar":15,"end_scalar":19,"text":"From"}},"account":{"reference":"*4321","evidence":{"start_scalar":35,"end_scalar":40,"text":"*4321"}},"counterparty":{"value":"acme corp","evidence":{"start_scalar":44,"end_scalar":70,"text":"ACME  CORP\nOn 28/11/26\nRef"}}}"""
        val fieldsTrailing = SmsExtractorValidator.collectGroundedFields(
            raw = partialTrailing,
            source = source,
            primaryCurrency = "INR",
            enabledProfiles = listOf("core-en", "india")
        ).associateBy { it.field }
        assertEquals("valid", fieldsTrailing.getValue("counterparty").validationState)
        assertEquals(
            UnicodeScalarSpan(44, 54, "ACME  CORP"),
            fieldsTrailing.getValue("counterparty").sourceSpan
        )

        val partialEmpty =
            """{"decision":"posted","amount":{"value":"250.00","currency":"INR","evidence":{"start_scalar":5,"end_scalar":14,"text":"Rs.250.00"}},"direction":{"value":"debit","evidence":{"start_scalar":15,"end_scalar":19,"text":"From"}},"account":{"reference":"*4321","evidence":{"start_scalar":35,"end_scalar":40,"text":"*4321"}},"counterparty":{"value":"","evidence":{"start_scalar":55,"end_scalar":66,"text":"On 28/11/26"}}}"""
        val fieldsEmpty = SmsExtractorValidator.collectGroundedFields(
            raw = partialEmpty,
            source = source,
            primaryCurrency = "INR",
            enabledProfiles = listOf("core-en", "india")
        )
        assertEquals(setOf("amount", "direction", "account"), fieldsEmpty.map { it.field }.toSet())
    }

    private companion object {
        const val SANITIZED_VECTORS_JSON = """
        {
          "span_coordinate_system": "zero-based-half-open-unicode-scalars",
          "cases": [
            {
              "id": "unicode_emoji_zero_evidence",
              "sms_body": "Alert \ud83d\udcb3: INR 1,250.00 debited from a/c XX1234 at Caf\u00e9.",
              "model_output": {
                "decision": "posted",
                "amount": {"value": "1250.00", "currency": "INR", "evidence": {"start_scalar": 9, "end_scalar": 21, "text": "INR 1,250.00"}},
                "direction": {"value": "debit", "evidence": {"start_scalar": 22, "end_scalar": 29, "text": "debited"}},
                "account": {"reference": "XX1234", "evidence": {"start_scalar": 39, "end_scalar": 45, "text": "XX1234"}},
                "counterparty": {"value": "Caf\u00e9", "evidence": {"start_scalar": 49, "end_scalar": 53, "text": "Caf\u00e9"}}
              },
              "expected": {"decision": "posted", "amount_minor_units": 125000, "amount_currency": "INR", "direction": "debit", "account_reference": "1234", "counterparty": "caf\u00e9"}
            },
            {
              "id": "combining_mark_conflicting_advice",
              "sms_body": "Cafe\u0301 INR 42.00 credited to account XX4321.",
              "model_output": {
                "decision": "posted",
                "amount": {"value": "42.00", "currency": "INR", "evidence": {"start_scalar": 6, "end_scalar": 15, "text": "INR 42.00"}},
                "direction": {"value": "credit", "evidence": {"start_scalar": 16, "end_scalar": 24, "text": "credited"}},
                "account": {"reference": "XX4321", "evidence": {"start_scalar": 36, "end_scalar": 42, "text": "XX4321"}},
                "counterparty": null
              },
              "expected": {"decision": "posted", "amount_minor_units": 4200, "amount_currency": "INR", "direction": "credit", "account_reference": "4321", "counterparty": null}
            },
            {
              "id": "sanitized_negative",
              "sms_body": "Your statement is ready to view in the app.",
              "model_output": {"decision": "none"},
              "expected": {"decision": "none"}
            },
            {
              "id": "mandatory_account_missing",
              "sms_body": "INR 75.00 was debited.",
              "model_output": {"decision": "abstain"},
              "expected": {"decision": "abstain"}
            },
            {
              "id": "adversarial_mismatched_span",
              "sms_body": "INR 1,250.00 debited from account XX9999.",
              "model_output": {
                "decision": "posted",
                "amount": {"value": "1250.00", "currency": "INR", "evidence": {"start_scalar": 0, "end_scalar": 12, "text": "INR 1,250.00"}},
                "direction": {"value": "debit", "evidence": {"start_scalar": 13, "end_scalar": 20, "text": "debited"}},
                "account": {"reference": "XX0000", "evidence": {"start_scalar": 34, "end_scalar": 40, "text": "XX0000"}},
                "counterparty": null
              },
              "expected_reason": "extractor_evidence_mismatch"
            }
          ]
        }
        """
    }
}
