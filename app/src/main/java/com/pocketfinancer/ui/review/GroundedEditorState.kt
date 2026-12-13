package com.pocketfinancer.ui.review

import com.pocketfinancer.data.model.Account
import com.pocketfinancer.data.model.Transaction
import com.pocketfinancer.data.model.TransactionType
import com.pocketfinancer.data.repository.CurrencyScaleRegistry
import com.pocketfinancer.data.repository.SmsFieldCorrection
import com.pocketfinancer.data.repository.SmsFieldGroundingClassification
import com.pocketfinancer.data.repository.SmsReviewDetails
import com.pocketfinancer.data.repository.SmsReviewGrounding
import com.pocketfinancer.data.repository.SmsReviewSourceSpan
import com.pocketfinancer.ui.transactions.TimelineLedgerMath
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.json.JSONObject

enum class GroundedEditorMode {
    REVIEW,
    EDIT
}

enum class GroundedField(val label: String) {
    MERCHANT("Counterparty"),
    AMOUNT("Amount"),
    DIRECTION("Direction"),
    ACCOUNT("Account")
}

data class GroundedSourceToken(
    val index: Int,
    val text: String,
    val startUtf16: Int,
    val endUtf16: Int,
    val span: SmsReviewSourceSpan
)

data class GroundedEditorDraft(
    val mode: GroundedEditorMode,
    val sourceText: String,
    val sender: String,
    val receivedAtLabel: String,
    val reasonSummary: String? = null,
    val currencyCode: String = "INR",
    val tokens: List<GroundedSourceToken> = emptyList(),
    val activeField: GroundedField = GroundedField.MERCHANT,
    val merchantTokenIndices: List<Int> = emptyList(),
    val amountTokenIndices: List<Int> = emptyList(),
    val directionTokenIndices: List<Int> = emptyList(),
    val accountTokenIndices: List<Int> = emptyList(),
    val direction: TransactionType? = null,
    val manualMerchant: String = "",
    val manualAmount: String = "",
    val selectedAccountId: String? = null,
    val manualAccountReference: String = "",
    val manualFallbackExpanded: Boolean = false
) {
    fun tokenOwner(index: Int): GroundedField? = when {
        index in merchantTokenIndices -> GroundedField.MERCHANT
        index in amountTokenIndices -> GroundedField.AMOUNT
        index in directionTokenIndices -> GroundedField.DIRECTION
        index in accountTokenIndices -> GroundedField.ACCOUNT
        else -> null
    }

    fun resolvedMerchant(): String {
        val tapped = merchantTokenIndices
            .mapNotNull { tokens.getOrNull(it)?.text }
            .joinToString(" ")
            .trim()
        return manualMerchant.trim().ifEmpty { tapped }
    }

    fun resolvedAmountText(): String {
        val manual = GroundedEditorEngine.extractNumericAmountText(manualAmount)
        if (manual != null) return manual
        val tapped = amountTokenIndices
            .mapNotNull { tokens.getOrNull(it)?.text }
            .joinToString(" ")
        return GroundedEditorEngine.extractNumericAmountText(tapped).orEmpty()
    }

    fun resolvedAmountMinorUnits(): Long? {
        val tappedSpan = spanFor(GroundedField.AMOUNT)
        if (manualAmount.isBlank() && tappedSpan != null) {
            runCatching { SmsReviewGrounding.minorUnits(tappedSpan.text, currencyCode) }
                .getOrNull()
                ?.takeIf { it > 0L }
                ?.let { return it }
        }
        val normalized = resolvedAmountText().ifBlank { return null }
        val scale = CurrencyScaleRegistry.scale(currencyCode) ?: return null
        return runCatching {
            BigDecimal(normalized)
                .setScale(scale, RoundingMode.HALF_UP)
                .movePointRight(scale)
                .longValueExact()
        }.getOrNull()?.takeIf { it > 0L }
    }

    fun resolvedAccountReference(accounts: List<Account> = emptyList()): String {
        val tapped = accountTokenIndices
            .mapNotNull { tokens.getOrNull(it)?.text }
            .joinToString(" ")
            .trim()
        if (manualAccountReference.isNotBlank()) return manualAccountReference.trim()
        if (tapped.isNotBlank()) {
            if (tapped.startsWith("[") && tapped.endsWith("]") && tapped.length > 2) {
                val unwrapped = tapped.substring(1, tapped.length - 1).trim()
                if (unwrapped.isNotEmpty()) {
                    return "app:${unwrapped.lowercase()}"
                }
            }
            return tapped
        }
        val picked = accounts.firstOrNull { it.id == selectedAccountId }
        return picked?.let(TimelineLedgerMath::formatAccountChipLabel).orEmpty()
    }

    fun spanFor(field: GroundedField): SmsReviewSourceSpan? {
        val indices = when (field) {
            GroundedField.MERCHANT -> merchantTokenIndices
            GroundedField.AMOUNT -> amountTokenIndices
            GroundedField.DIRECTION -> directionTokenIndices
            GroundedField.ACCOUNT -> accountTokenIndices
        }.sorted()
        if (indices.isEmpty()) return null
        val first = tokens.getOrNull(indices.first()) ?: return null
        val last = tokens.getOrNull(indices.last()) ?: return null
        return runCatching {
            SmsReviewGrounding.span(
                sourceText,
                first.span.startScalar,
                last.span.endScalar
            )
        }.getOrNull()
    }

    fun fieldSummary(field: GroundedField, accounts: List<Account> = emptyList()): String = when (field) {
        GroundedField.MERCHANT -> resolvedMerchant().ifBlank { "Tap words" }
        GroundedField.AMOUNT -> {
            val tapped = amountTokenIndices.mapNotNull { tokens.getOrNull(it)?.text }.joinToString(" ").trim()
            manualAmount.trim().ifEmpty { tapped }.ifBlank { "Tap words" }
        }
        GroundedField.DIRECTION -> {
            val dirLabel = when (direction) {
                TransactionType.CREDIT -> "Credit (In)"
                TransactionType.DEBIT -> "Debit (Out)"
                null -> "Unassigned"
            }
            val word = directionTokenIndices.mapNotNull { tokens.getOrNull(it)?.text }.joinToString(" ").trim()
            if (word.isNotEmpty()) "$dirLabel · “$word”" else dirLabel
        }
        GroundedField.ACCOUNT -> resolvedAccountReference(accounts).ifBlank { "Tap words" }
    }

    fun canSubmitReview(): Boolean {
        val hasAmount = resolvedAmountMinorUnits() != null && spanFor(GroundedField.AMOUNT) != null
        val hasDirection = direction != null
        val hasAccount = spanFor(GroundedField.ACCOUNT) != null &&
            SmsReviewGrounding.normalizeAccount(spanFor(GroundedField.ACCOUNT)!!.text).isNotBlank()
        return hasAmount && hasDirection && hasAccount
    }

    fun canSubmitEdit(accounts: List<Account>): Boolean {
        val hasMerchant = resolvedMerchant().isNotBlank()
        val hasAmount = resolvedAmountMinorUnits() != null
        val hasDirection = direction != null
        val hasAccount = !selectedAccountId.isNullOrBlank() ||
            resolvedAccountReference(accounts).isNotBlank()
        return hasMerchant && hasAmount && hasDirection && hasAccount
    }
}

object GroundedEditorEngine {
    private val TIMESTAMP_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd · HH:mm", Locale.US)

    private val CREDIT_KEYWORDS = setOf(
        "credited", "credit", "received", "refund", "refunded", "deposited", "cashback", "reversed"
    )
    private val DEBIT_KEYWORDS = setOf(
        "debited", "debit", "spent", "sent", "paid", "withdrawn", "purchase", "deducted", "charged"
    )

    fun tokenize(source: String): List<GroundedSourceToken> {
        if (source.isBlank()) return emptyList()
        val result = mutableListOf<GroundedSourceToken>()
        val matcher = Regex("\\S+").findAll(source)
        matcher.forEachIndexed { idx, match ->
            val startUtf16 = match.range.first
            val endUtf16Exclusive = match.range.last + 1
            val scalarRange = SmsReviewGrounding.scalarRange(source, startUtf16, endUtf16Exclusive)
                ?: return@forEachIndexed
            val span = runCatching {
                SmsReviewGrounding.span(source, scalarRange.first, scalarRange.last + 1)
            }.getOrNull() ?: return@forEachIndexed
            result.add(
                GroundedSourceToken(
                    index = idx,
                    text = match.value,
                    startUtf16 = startUtf16,
                    endUtf16 = endUtf16Exclusive,
                    span = span
                )
            )
        }
        return result
    }

    fun inferDirectionFromWord(word: String): TransactionType? {
        SmsReviewGrounding.directionFrom(word)?.let { parsed ->
            return if (parsed == "credit") TransactionType.CREDIT else TransactionType.DEBIT
        }
        val cleaned = word.lowercase(Locale.ROOT).replace(Regex("[^a-z]"), "")
        return when {
            cleaned in CREDIT_KEYWORDS -> TransactionType.CREDIT
            cleaned in DEBIT_KEYWORDS -> TransactionType.DEBIT
            else -> null
        }
    }

    fun extractNumericAmountText(raw: String): String? {
        val cleaned = raw.trim().replace(",", "")
        val match = Regex("\\d+(?:\\.\\d{1,4})?").find(cleaned) ?: return null
        return match.value.takeIf { it.toBigDecimalOrNull()?.let { d -> d > BigDecimal.ZERO } == true }
    }

    fun formatEditableAmount(amount: Double, currencyCode: String): String {
        val scale = CurrencyScaleRegistry.scale(currencyCode) ?: 2
        return BigDecimal.valueOf(amount)
            .setScale(scale, RoundingMode.HALF_UP)
            .toPlainString()
    }

    fun formatAmountForProjection(amountText: String, currencyCode: String): String? {
        val numeric = extractNumericAmountText(amountText) ?: return null
        val scale = CurrencyScaleRegistry.scale(currencyCode) ?: return null
        return runCatching {
            BigDecimal(numeric)
                .setScale(scale, RoundingMode.HALF_UP)
                .toPlainString()
        }.getOrNull()
    }

    /**
     * Toggles [tokenIndex] for the active field, unassigning it from any other field first.
     * - Merchant (Counterparty), Amount, and Account: multi-word toggleable (sorted ascending)
     * - Direction: single-word toggleable, inferring DEBIT/CREDIT automatically when recognizable
     */
    fun tapToken(
        draft: GroundedEditorDraft,
        tokenIndex: Int,
        accounts: List<Account> = emptyList()
    ): GroundedEditorDraft {
        val token = draft.tokens.getOrNull(tokenIndex) ?: return draft
        val field = draft.activeField

        var merchant = if (field == GroundedField.MERCHANT) draft.merchantTokenIndices else draft.merchantTokenIndices.filterNot { it == tokenIndex }
        var amount = if (field == GroundedField.AMOUNT) draft.amountTokenIndices else draft.amountTokenIndices.filterNot { it == tokenIndex }
        var directionTokens = if (field == GroundedField.DIRECTION) draft.directionTokenIndices else draft.directionTokenIndices.filterNot { it == tokenIndex }
        var account = if (field == GroundedField.ACCOUNT) draft.accountTokenIndices else draft.accountTokenIndices.filterNot { it == tokenIndex }

        var direction = draft.direction
        var manualMerchant = draft.manualMerchant
        var manualAmount = draft.manualAmount
        var selectedAccountId = draft.selectedAccountId
        var manualAccountReference = draft.manualAccountReference

        when (field) {
            GroundedField.MERCHANT -> {
                merchant = if (tokenIndex in merchant) {
                    merchant.filterNot { it == tokenIndex }
                } else {
                    (merchant + tokenIndex).sorted()
                }
                manualMerchant = ""
            }

            GroundedField.AMOUNT -> {
                amount = if (tokenIndex in amount) {
                    amount.filterNot { it == tokenIndex }
                } else {
                    (amount + tokenIndex).sorted()
                }
                manualAmount = ""
            }

            GroundedField.DIRECTION -> {
                val already = tokenIndex in directionTokens
                directionTokens = if (already) emptyList() else listOf(tokenIndex)
                if (!already) {
                    inferDirectionFromWord(token.text)?.let { inferred ->
                        direction = inferred
                    }
                }
            }

            GroundedField.ACCOUNT -> {
                account = if (tokenIndex in account) {
                    account.filterNot { it == tokenIndex }
                } else {
                    (account + tokenIndex).sorted()
                }
                manualAccountReference = ""
                val joinedAccountText = account
                    .mapNotNull { draft.tokens.getOrNull(it)?.text }
                    .joinToString(" ")
                    .trim()
                selectedAccountId = if (joinedAccountText.isNotEmpty()) {
                    matchAccount(joinedAccountText, accounts)?.id
                } else {
                    null
                }
            }
        }

        return draft.copy(
            merchantTokenIndices = merchant,
            amountTokenIndices = amount,
            directionTokenIndices = directionTokens,
            accountTokenIndices = account,
            direction = direction,
            manualMerchant = manualMerchant,
            manualAmount = manualAmount,
            selectedAccountId = selectedAccountId,
            manualAccountReference = manualAccountReference
        )
    }

    fun selectField(draft: GroundedEditorDraft, field: GroundedField): GroundedEditorDraft =
        draft.copy(activeField = field)

    fun setExplicitDirection(
        draft: GroundedEditorDraft,
        direction: TransactionType
    ): GroundedEditorDraft {
        val dirWire = if (direction == TransactionType.CREDIT) "credit" else "debit"
        val currentSpan = draft.spanFor(GroundedField.DIRECTION)
        val keepTokens = currentSpan != null &&
            SmsReviewGrounding.directionGrounded(dirWire, currentSpan.text)
        return draft.copy(
            direction = direction,
            directionTokenIndices = if (keepTokens) draft.directionTokenIndices else emptyList()
        )
    }

    fun seedForEdit(
        transaction: Transaction,
        accounts: List<Account>,
        primaryCurrency: String,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): GroundedEditorDraft {
        val currency = transaction.currencyCode?.trim()?.uppercase(Locale.ROOT)?.takeIf(String::isNotBlank)
            ?: primaryCurrency.trim().uppercase(Locale.ROOT).ifBlank { "INR" }
        val source = transaction.rawMessage.trim()
        val tokens = tokenize(source)

        val merchantIndices = mutableListOf<Int>()
        var amountIndex: Int? = null
        var directionIndex: Int? = null
        var accountIndex: Int? = null

        val merchantWords = transaction.merchant
            .lowercase(Locale.ROOT)
            .split(Regex("\\s+"))
            .map { it.replace(Regex("[^a-z0-9]"), "") }
            .filter { it.length >= 2 }

        val targetMinor = transaction.exactMinorUnits ?: runCatching {
            val scale = CurrencyScaleRegistry.scale(currency) ?: 2
            BigDecimal.valueOf(transaction.amount)
                .setScale(scale, RoundingMode.HALF_UP)
                .movePointRight(scale)
                .longValueExact()
        }.getOrNull()
        val wholeAmountStr = transaction.amount.toLong().toString()

        val matchedAcc = accounts.firstOrNull { it.id == transaction.accountId }
        val accountDigits = TimelineLedgerMath.extractLast4Digits(
            matchedAcc?.name ?: transaction.accountLabel.orEmpty()
        )

        tokens.forEach { tok ->
            val clean = tok.text.lowercase(Locale.ROOT).replace(Regex("[^a-z0-9.]"), "")
            val parsedMinor = runCatching {
                SmsReviewGrounding.minorUnits(tok.text, currency)
            }.getOrNull()
            val matchesAmount = (targetMinor != null && parsedMinor == targetMinor) ||
                (extractNumericAmountText(tok.text)?.let {
                    it == wholeAmountStr || it.startsWith("$wholeAmountStr.")
                } == true)

            if (amountIndex == null && matchesAmount) {
                amountIndex = tok.index
            } else if (directionIndex == null && inferDirectionFromWord(tok.text) == transaction.type) {
                directionIndex = tok.index
            } else if (accountIndex == null && accountDigits.isNotEmpty() && tok.text.contains(accountDigits)) {
                accountIndex = tok.index
            } else if (
                merchantWords.any { mw ->
                    clean.isNotEmpty() && (clean == mw || (mw.length >= 3 && clean.contains(mw)))
                }
            ) {
                merchantIndices.add(tok.index)
            }
        }

        val receivedLabel = Instant.ofEpochMilli(transaction.date)
            .atZone(zoneId)
            .format(TIMESTAMP_FORMATTER)

        return GroundedEditorDraft(
            mode = GroundedEditorMode.EDIT,
            sourceText = source,
            sender = transaction.sender.ifBlank { "SMS" },
            receivedAtLabel = receivedLabel,
            currencyCode = currency,
            tokens = tokens,
            activeField = GroundedField.MERCHANT,
            merchantTokenIndices = merchantIndices,
            amountTokenIndices = listOfNotNull(amountIndex),
            directionTokenIndices = listOfNotNull(directionIndex),
            accountTokenIndices = listOfNotNull(accountIndex),
            direction = transaction.type,
            manualMerchant = if (merchantIndices.isEmpty()) transaction.merchant else "",
            manualAmount = if (amountIndex == null) formatEditableAmount(transaction.amount, currency) else "",
            selectedAccountId = transaction.accountId.takeIf { it.isNotBlank() && it != "__UNKNOWN__" },
            manualFallbackExpanded = tokens.isEmpty()
        )
    }

    fun seedForReview(
        details: SmsReviewDetails,
        reasonSummary: String,
        zoneId: ZoneId = ZoneId.systemDefault()
    ): GroundedEditorDraft {
        val source = details.source.rawMessage
        val tokens = tokenize(source)
        val proposal = details.groundedProposal
        val retained = details.retainedEvidence
        var currency = proposal?.currency
            ?: retained?.primaryCurrency
            ?: "INR"

        var amountSpan: SmsReviewSourceSpan? = proposal?.amountSpan
        var directionSpan: SmsReviewSourceSpan? = proposal?.directionSpan
        var accountSpan: SmsReviewSourceSpan? = proposal?.accountSpan
        var merchantSpan: SmsReviewSourceSpan? = proposal?.counterpartySpan
        var direction: TransactionType? = proposal?.direction?.let {
            if (it.equals("credit", ignoreCase = true)) TransactionType.CREDIT else TransactionType.DEBIT
        }

        retained?.slmFields?.forEach { (field, evidence) ->
            if (evidence.validationState == "valid") {
                when (field) {
                    "amount" -> {
                        amountSpan = evidence.sourceSpan
                        evidence.normalizedValueJson?.let { json ->
                            runCatching {
                                JSONObject(json).optString("currency").trim().uppercase(Locale.ROOT)
                            }.getOrNull()?.takeIf(String::isNotBlank)?.let { currency = it }
                        }
                    }
                    "direction" -> {
                        directionSpan = evidence.sourceSpan
                        evidence.normalizedValueJson?.trim('"')?.let { dir ->
                            if (dir.equals("credit", true)) direction = TransactionType.CREDIT
                            if (dir.equals("debit", true)) direction = TransactionType.DEBIT
                        }
                    }
                    "account" -> accountSpan = evidence.sourceSpan
                    "counterparty" -> merchantSpan = evidence.sourceSpan
                }
            }
        }

        // Apply any saved draft corrections
        var draftAccountId: String? = null
        var hasDraftAccountId = false
        details.draftCorrections.forEach { corr ->
            val span = corr.evidenceJson?.let { json ->
                runCatching {
                    val obj = JSONObject(json)
                    SmsReviewGrounding.span(
                        source,
                        obj.getInt("start_scalar"),
                        obj.getInt("end_scalar")
                    )
                }.getOrNull()
            }
            when (corr.field) {
                "amount" -> {
                    amountSpan = span
                    if (corr.newValueJson != "null") {
                        runCatching {
                            JSONObject(corr.newValueJson).optString("currency").trim().uppercase(Locale.ROOT)
                        }.getOrNull()?.takeIf(String::isNotBlank)?.let { currency = it }
                    }
                }
                "direction" -> {
                    directionSpan = span
                    val v = corr.newValueJson.trim('"')
                    direction = when (v.lowercase(Locale.ROOT)) {
                        "credit" -> TransactionType.CREDIT
                        "debit" -> TransactionType.DEBIT
                        else -> null
                    }
                }
                "account" -> accountSpan = span
                "account_id" -> {
                    hasDraftAccountId = true
                    val candidate = if (corr.newValueJson == "null") {
                        null
                    } else {
                        runCatching {
                            JSONObject("{\"value\":${corr.newValueJson}}").getString("value")
                        }.getOrNull()
                    }
                    draftAccountId = candidate?.takeIf { id -> details.accounts.any { it.id == id } }
                }
                "counterparty" -> merchantSpan = span
            }
        }

        val amountIdx = matchingTokenIndices(tokens, amountSpan)
        val rawDirIdx = matchingTokenIndices(tokens, directionSpan)
            .filterNot { it in amountIdx }
        val dirWireSeed = when (direction) {
            TransactionType.CREDIT -> "credit"
            TransactionType.DEBIT -> "debit"
            null -> null
        }
        val dirIdx = if (rawDirIdx.isNotEmpty() && dirWireSeed != null) {
            val firstTok = tokens.getOrNull(rawDirIdx.first())
            val lastTok = tokens.getOrNull(rawDirIdx.last())
            val candidateSpan = if (firstTok != null && lastTok != null) {
                runCatching {
                    SmsReviewGrounding.span(source, firstTok.span.startScalar, lastTok.span.endScalar)
                }.getOrNull()
            } else {
                null
            }
            if (candidateSpan != null && SmsReviewGrounding.directionGrounded(dirWireSeed, candidateSpan.text)) {
                rawDirIdx
            } else {
                emptyList()
            }
        } else {
            rawDirIdx
        }
        val accIdx = matchingTokenIndices(tokens, accountSpan)
            .filterNot { it in amountIdx || it in dirIdx }
        val merchIdx = matchingTokenIndices(tokens, merchantSpan)
            .filterNot { it in amountIdx || it in dirIdx || it in accIdx }

        val timestampMs = retained?.receiptTimestampEpochMs
            ?: proposal?.receiptTimestampEpochMs
            ?: details.reviewCase.createdAt
        val receivedLabel = Instant.ofEpochMilli(timestampMs)
            .atZone(zoneId)
            .format(TIMESTAMP_FORMATTER)

        val domainAccounts = details.accounts.map { entity ->
            Account(id = entity.id, name = entity.name, bank = entity.bank, type = entity.type)
        }
        val reasonCodes = parseReviewReasonCodes(details.reviewCase.reasonCodesJson)
        val accountAmbiguous = proposal?.accountStatus == "ambiguous" ||
            reasonCodes.contains("account_ambiguous")
        val matchedAccount = if (accountAmbiguous) {
            null
        } else {
            accountSpan?.text?.let { matchAccount(it, domainAccounts) }
        }
        val initialAccountId = when {
            hasDraftAccountId -> draftAccountId
            accountAmbiguous -> null
            else -> matchedAccount?.id ?: proposal?.resolvedAccountId
        }

        return GroundedEditorDraft(
            mode = GroundedEditorMode.REVIEW,
            sourceText = source,
            sender = details.source.sender.ifBlank { "SMS" },
            receivedAtLabel = receivedLabel,
            reasonSummary = reasonSummary,
            currencyCode = currency.uppercase(Locale.ROOT),
            tokens = tokens,
            activeField = when {
                amountIdx.isEmpty() -> GroundedField.AMOUNT
                direction == null -> GroundedField.DIRECTION
                accIdx.isEmpty() -> GroundedField.ACCOUNT
                else -> GroundedField.MERCHANT
            },
            merchantTokenIndices = merchIdx,
            amountTokenIndices = amountIdx,
            directionTokenIndices = dirIdx,
            accountTokenIndices = accIdx,
            direction = direction,
            selectedAccountId = initialAccountId,
            manualFallbackExpanded = tokens.isEmpty()
        )
    }

    fun toReviewFieldCorrections(draft: GroundedEditorDraft): List<SmsFieldCorrection> = buildList {
        fun addCorrection(
            field: String,
            span: SmsReviewSourceSpan?,
            value: String,
            classification: SmsFieldGroundingClassification =
                if (span != null) {
                    SmsFieldGroundingClassification.SUPPLIED_SOURCE_SUPPORTED_CANDIDATE_MISS
                } else {
                    SmsFieldGroundingClassification.SUPPLIED_MANUAL_UNGROUNDED_VALUE
                }
        ) {
            add(
                SmsFieldCorrection(
                    field = field,
                    classification = classification,
                    previousRevisionId = null,
                    candidateId = null,
                    evidenceJson = span?.let(::spanToJson),
                    newValueJson = value
                )
            )
        }

        val amountSpan = draft.spanFor(GroundedField.AMOUNT)
        val minorUnits = draft.resolvedAmountMinorUnits()
        addCorrection(
            field = "amount",
            span = amountSpan,
            value = if (minorUnits != null && amountSpan != null) {
                JSONObject()
                    .put("minor_units", minorUnits)
                    .put("currency", draft.currencyCode.uppercase(Locale.ROOT))
                    .toString()
            } else {
                "null"
            }
        )

        val dirWire = when (draft.direction) {
            TransactionType.CREDIT -> "credit"
            TransactionType.DEBIT -> "debit"
            null -> null
        }
        val rawDirSpan = draft.spanFor(GroundedField.DIRECTION)
        val dirSpan = if (
            rawDirSpan != null &&
            dirWire != null &&
            SmsReviewGrounding.directionGrounded(dirWire, rawDirSpan.text)
        ) {
            rawDirSpan
        } else {
            null
        }
        addCorrection(
            field = "direction",
            span = dirSpan,
            value = dirWire?.let(JSONObject::quote) ?: "null"
        )

        val accountSpan = draft.spanFor(GroundedField.ACCOUNT)
        val normalizedAccount = accountSpan?.text?.let(SmsReviewGrounding::normalizeAccount)
            ?.takeIf(String::isNotBlank)
        if (accountSpan != null && normalizedAccount != null) {
            addCorrection(
                field = "account",
                span = accountSpan,
                value = JSONObject().put("reference", normalizedAccount).toString()
            )
        }
        addCorrection(
            field = "account_id",
            span = null,
            value = draft.selectedAccountId?.takeIf(String::isNotBlank)?.let(JSONObject::quote) ?: "null",
            classification = SmsFieldGroundingClassification.SUPPLIED_MANUAL_UNGROUNDED_VALUE
        )

        val merchantSpan = draft.spanFor(GroundedField.MERCHANT)
        val merchantText = draft.resolvedMerchant().takeIf(String::isNotBlank)
        addCorrection(
            field = "counterparty",
            span = merchantSpan,
            value = merchantText?.let(JSONObject::quote) ?: "null"
        )
    }

    internal fun matchAccount(reference: String, accounts: List<Account>): Account? {
        val cleaned = reference.trim()
        if (cleaned.isEmpty()) return null
        val digits = TimelineLedgerMath.extractLast4Digits(cleaned)
        if (digits.isNotEmpty()) {
            val digitMatches = accounts.filter { acc ->
                TimelineLedgerMath.extractLast4Digits(acc.name) == digits
            }
            if (digitMatches.size == 1) return digitMatches.single()
            if (digitMatches.size > 1) {
                val bankFiltered = digitMatches.firstOrNull { acc ->
                    acc.bank.isNotBlank() &&
                        !acc.bank.equals("Unknown Bank", ignoreCase = true) &&
                        cleaned.contains(acc.bank, ignoreCase = true)
                }
                if (bankFiltered != null) return bankFiltered
                return null
            }
        }
        return accounts.firstOrNull { acc ->
            acc.name.contains(cleaned, ignoreCase = true) ||
                cleaned.contains(acc.name, ignoreCase = true) ||
                (acc.bank.isNotBlank() &&
                    !acc.bank.equals("Unknown Bank", ignoreCase = true) &&
                    cleaned.contains(acc.bank, ignoreCase = true))
        }
    }

    internal fun inferAccountBank(reference: String): String {
        val knownBanks = listOf(
            "HDFC", "ICICI", "SBI", "Axis", "Kotak", "IndusInd",
            "Yes Bank", "IDFC", "RBL", "HSBC", "Citi", "Standard Chartered",
            "Federal", "PNB", "BoB", "Canara", "Amex", "Paytm", "PhonePe"
        )
        knownBanks.firstOrNull { reference.contains(it, ignoreCase = true) }?.let { return it }
        if (reference.contains("State Bank", ignoreCase = true)) return "SBI"
        return "Unknown Bank"
    }

    internal fun inferAccountType(reference: String): String =
        if (reference.contains("card", ignoreCase = true)) "credit_card" else "bank"

    private fun matchingTokenIndices(
        tokens: List<GroundedSourceToken>,
        span: SmsReviewSourceSpan?
    ): List<Int> {
        span ?: return emptyList()
        return tokens.filter { tok ->
            tok.span.startScalar < span.endScalar && tok.span.endScalar > span.startScalar
        }.map { it.index }
    }

    private fun spanToJson(span: SmsReviewSourceSpan): String = JSONObject()
        .put("start_scalar", span.startScalar)
        .put("end_scalar", span.endScalar)
        .put("text", span.text)
        .toString()
}
