package com.pocketfinancer.data.repository

import com.pocketfinancer.data.db.dao.AccountDao
import com.pocketfinancer.data.db.dao.TransactionRevisionDao
import com.pocketfinancer.data.db.entity.AccountAliasEntity
import com.pocketfinancer.data.db.entity.AccountEntity
import java.text.Normalizer
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

sealed interface GroundedAccountResolution {
    data object Missing : GroundedAccountResolution
    data object Unresolved : GroundedAccountResolution
    data class Ambiguous(val accountIds: List<String>) : GroundedAccountResolution
    data class UniquelyResolved(
        val accountId: String,
        val matchedAliasHash: String,
        val provenance: String,
        val accountKind: String = "bank_account",
        val autoCreated: Boolean = false
    ) : GroundedAccountResolution
}

@Singleton
class GroundedAccountResolver @Inject constructor(
    private val accountDao: AccountDao,
    private val revisionDao: TransactionRevisionDao
) {
    suspend fun resolve(sourceGroundedAlias: String?): GroundedAccountResolution {
        if (sourceGroundedAlias == null) return GroundedAccountResolution.Missing
        val normalized = normalize(sourceGroundedAlias)
        if (normalized.isEmpty()) return GroundedAccountResolution.Unresolved
        val aliasHash = SmsProcessingStore.sha256(normalized)
        val aliases = revisionDao.findConfirmedAliases(aliasHash, MATCHING_SCOPE)
        val accounts = aliases.mapNotNull { alias -> accountDao.getById(alias.accountId) }
            .distinctBy { it.id }
        return when (accounts.size) {
            0 -> GroundedAccountResolution.Unresolved
            1 -> {
                val matched = accounts.single()
                GroundedAccountResolution.UniquelyResolved(
                    accountId = matched.id,
                    matchedAliasHash = aliasHash,
                    provenance = "confirmed_owned_account_alias_v1",
                    accountKind = matched.accountKind
                )
            }
            else -> GroundedAccountResolution.Ambiguous(accounts.map { it.id }.sorted())
        }
    }

    /**
     * Resolves an owned account or automatically creates one on first sight (`alert-pipeline/2`),
     * supporting specific instruments (`bank_account`, `card`, `vpa`, `wallet_pass`) and
     * digit-less `payment_app` fallback (`"Google Pay"`, `"Monzo"`, etc.).
     */
    suspend fun resolveOrCreate(
        sourceGroundedAlias: String?,
        senderOrAppHint: String? = null,
        sourceChannel: String = "sms",
        sourceAppPackage: String? = null,
        sourceAppDisplayName: String? = null,
        now: Long = System.currentTimeMillis()
    ): GroundedAccountResolution {
        if (sourceGroundedAlias != null) {
            val normalized = normalizeWithAppFallback(
                value = sourceGroundedAlias,
                sourceAppPackage = sourceAppPackage,
                sourceAppDisplayName = sourceAppDisplayName
            )
            if (normalized.isEmpty()) {
                return resolvePaymentAppFallback(
                    sourceChannel = sourceChannel,
                    sourceAppPackage = sourceAppPackage,
                    sourceAppDisplayName = sourceAppDisplayName,
                    now = now
                )
            }
            val aliasHash = SmsProcessingStore.sha256(normalized)
            val aliases = revisionDao.findConfirmedAliases(aliasHash, MATCHING_SCOPE)
            val aliasAccounts = aliases.mapNotNull { accountDao.getById(it.accountId) }
                .distinctBy { it.id }
            when (aliasAccounts.size) {
                1 -> {
                    val existing = aliasAccounts.single()
                    return GroundedAccountResolution.UniquelyResolved(
                        accountId = existing.id,
                        matchedAliasHash = aliasHash,
                        provenance = "confirmed_owned_account_alias_v2",
                        accountKind = existing.accountKind
                    )
                }
                in 2..Int.MAX_VALUE -> {
                    return GroundedAccountResolution.Ambiguous(aliasAccounts.map { it.id }.sorted())
                }
            }

            // Check existing accounts by normalized suffix/VPA/app name before creating
            val existingByName = findExistingAccountByNormalized(normalized, sourceGroundedAlias, senderOrAppHint)
            if (existingByName != null) {
                ensureConfirmedAlias(existingByName.id, aliasHash, aliasKindForNormalized(normalized), now)
                return GroundedAccountResolution.UniquelyResolved(
                    accountId = existingByName.id,
                    matchedAliasHash = aliasHash,
                    provenance = "matched_existing_account_v2",
                    accountKind = existingByName.accountKind
                )
            }

            val accountKind = inferAccountKind(normalized, sourceGroundedAlias)
            val bankName = inferBankName(sourceGroundedAlias, senderOrAppHint, sourceAppDisplayName)
            val displayName = buildDisplayName(
                normalized = normalized,
                accountKind = accountKind,
                bankName = bankName,
                sourceGroundedAlias = sourceGroundedAlias,
                sourceAppDisplayName = sourceAppDisplayName
            )
            val created = AccountEntity(
                id = UUID.randomUUID().toString(),
                name = displayName,
                bank = bankName,
                type = "auto-extracted",
                createdAt = now,
                updatedAt = now,
                accountKind = accountKind
            )
            accountDao.insert(created)
            ensureConfirmedAlias(created.id, aliasHash, aliasKindForNormalized(normalized), now)
            return GroundedAccountResolution.UniquelyResolved(
                accountId = created.id,
                matchedAliasHash = aliasHash,
                provenance = "auto_created_account_v2",
                accountKind = created.accountKind,
                autoCreated = true
            )
        }

        return resolvePaymentAppFallback(
            sourceChannel = sourceChannel,
            sourceAppPackage = sourceAppPackage,
            sourceAppDisplayName = sourceAppDisplayName,
            now = now
        )
    }

    private suspend fun resolvePaymentAppFallback(
        sourceChannel: String,
        sourceAppPackage: String?,
        sourceAppDisplayName: String?,
        now: Long
    ): GroundedAccountResolution {
        val isNotification = sourceChannel in setOf("app_notification", "email_notification")
        val displayName = sourceAppDisplayName?.trim()?.takeIf { it.isNotEmpty() }
            ?: return GroundedAccountResolution.Missing
        if (!isNotification) return GroundedAccountResolution.Missing

        val appKeyToken = (sourceAppPackage?.trim()?.takeIf { it.isNotEmpty() } ?: displayName)
            .lowercase(Locale.ROOT)
        val normalized = "app:$appKeyToken"
        val aliasHash = SmsProcessingStore.sha256(normalized)
        val aliases = revisionDao.findConfirmedAliases(aliasHash, MATCHING_SCOPE)
        val accounts = aliases.mapNotNull { accountDao.getById(it.accountId) }.distinctBy { it.id }
        when (accounts.size) {
            1 -> {
                val matched = accounts.single()
                return GroundedAccountResolution.UniquelyResolved(
                    accountId = matched.id,
                    matchedAliasHash = aliasHash,
                    provenance = "payment_app_alias_v2",
                    accountKind = matched.accountKind
                )
            }
            in 2..Int.MAX_VALUE -> {
                return GroundedAccountResolution.Ambiguous(accounts.map { it.id }.sorted())
            }
        }

        val existingByName = accountDao.getAllOnce().firstOrNull {
            it.name.equals(displayName, ignoreCase = true)
        }
        if (existingByName != null) {
            ensureConfirmedAlias(existingByName.id, aliasHash, "payment_app", now)
            return GroundedAccountResolution.UniquelyResolved(
                accountId = existingByName.id,
                matchedAliasHash = aliasHash,
                provenance = "payment_app_matched_v2",
                accountKind = existingByName.accountKind
            )
        }

        val created = AccountEntity(
            id = UUID.randomUUID().toString(),
            name = displayName,
            bank = displayName,
            type = "auto-extracted",
            createdAt = now,
            updatedAt = now,
            accountKind = ACCOUNT_KIND_PAYMENT_APP
        )
        accountDao.insert(created)
        ensureConfirmedAlias(created.id, aliasHash, "payment_app", now)
        return GroundedAccountResolution.UniquelyResolved(
            accountId = created.id,
            matchedAliasHash = aliasHash,
            provenance = "auto_created_payment_app_v2",
            accountKind = ACCOUNT_KIND_PAYMENT_APP,
            autoCreated = true
        )
    }

    private suspend fun findExistingAccountByNormalized(
        normalized: String,
        sourceGroundedAlias: String,
        senderOrAppHint: String?
    ): AccountEntity? {
        val all = accountDao.getAllOnce()
        if (normalized.startsWith("app:")) {
            val cleaned = sourceGroundedAlias.trim().removePrefix("[").removeSuffix("]").trim()
            return all.firstOrNull { it.name.equals(cleaned, ignoreCase = true) }
        }
        val inferredBank = inferBankName(sourceGroundedAlias, senderOrAppHint, null)
        val kind = inferAccountKind(normalized, sourceGroundedAlias)
        val candidates = all.filter { acc ->
            normalize(acc.name) == normalized &&
                (kind != ACCOUNT_KIND_CARD || acc.accountKind == ACCOUNT_KIND_CARD || acc.name.contains("card", ignoreCase = true))
        }
        if (candidates.isEmpty()) return null
        if (inferredBank == "Unknown Account") {
            return candidates.singleOrNull()
        }
        return candidates.firstOrNull { acc ->
            acc.bank.equals(inferredBank, ignoreCase = true) ||
                acc.name.contains(inferredBank, ignoreCase = true)
        } ?: candidates.firstOrNull { acc ->
            acc.bank.equals("Unknown Account", ignoreCase = true) ||
                acc.bank.equals("Unknown Bank", ignoreCase = true)
        }
    }

    private suspend fun ensureConfirmedAlias(
        accountId: String,
        aliasHash: String,
        aliasKind: String,
        now: Long
    ) {
        if (!revisionDao.hasConfirmedAlias(accountId, aliasHash, MATCHING_SCOPE)) {
            revisionDao.insertAccountAlias(
                AccountAliasEntity(
                    id = UUID.randomUUID().toString(),
                    accountId = accountId,
                    normalizedAliasHash = aliasHash,
                    aliasKind = aliasKind,
                    matchingScope = MATCHING_SCOPE,
                    confirmedByUser = true,
                    createdAt = now
                )
            )
        }
    }

    private fun normalizeWithAppFallback(
        value: String,
        sourceAppPackage: String?,
        sourceAppDisplayName: String?
    ): String {
        val standard = normalize(value)
        if (standard.isNotEmpty()) return standard
        val trimmed = Normalizer.normalize(value, Normalizer.Form.NFKC)
            .trim()
            .removePrefix("[")
            .removeSuffix("]")
            .trim()
        if (trimmed.isEmpty()) return ""
        if (!sourceAppDisplayName.isNullOrBlank() && trimmed.equals(sourceAppDisplayName.trim(), ignoreCase = true)) {
            val appKey = (sourceAppPackage?.trim()?.takeIf { it.isNotEmpty() } ?: sourceAppDisplayName.trim())
                .lowercase(Locale.ROOT)
            return "app:$appKey"
        }
        if (trimmed.startsWith("app:", ignoreCase = true)) {
            return "app:${trimmed.substring(4).trim().lowercase(Locale.ROOT)}"
        }
        return ""
    }

    private fun normalize(value: String): String {
        val normalized = Normalizer.normalize(value, Normalizer.Form.NFKC)
            .trim()
            .lowercase(Locale.ROOT)
        val vpa = Regex("[a-z0-9][a-z0-9._-]{1,}@[a-z0-9][a-z0-9.-]+")
            .find(normalized)?.value
        if (vpa != null) return "vpa:$vpa"
        val suffixes = Regex("(?:[xX*•-]{2,}\\s*)?[0-9]{3,8}")
            .findAll(normalized).map { it.value }.toList()
        if (suffixes.size != 1) return ""
        val digits = suffixes.single().filter { it.isDigit() }
        return digits.takeIf { it.length in 3..8 }?.let { "suffix:$it" }.orEmpty()
    }

    private fun aliasKindForNormalized(normalized: String): String = when {
        normalized.startsWith("vpa:") -> "vpa"
        normalized.startsWith("app:") -> "payment_app"
        else -> "suffix"
    }

    private fun inferAccountKind(normalized: String, raw: String): String = when {
        normalized.startsWith("vpa:") -> ACCOUNT_KIND_VPA
        normalized.startsWith("app:") -> ACCOUNT_KIND_PAYMENT_APP
        CARD_HINT_REGEX.containsMatchIn(raw) -> ACCOUNT_KIND_CARD
        else -> ACCOUNT_KIND_BANK_ACCOUNT
    }

    private fun buildDisplayName(
        normalized: String,
        accountKind: String,
        bankName: String,
        sourceGroundedAlias: String,
        sourceAppDisplayName: String?
    ): String = when (accountKind) {
        ACCOUNT_KIND_VPA -> "UPI · ${normalized.removePrefix("vpa:")}"
        ACCOUNT_KIND_PAYMENT_APP -> sourceAppDisplayName?.trim()?.takeIf { it.isNotEmpty() }
            ?: sourceGroundedAlias.trim().removePrefix("[").removeSuffix("]").trim()
        ACCOUNT_KIND_CARD -> {
            val digits = normalized.removePrefix("suffix:").takeLast(4)
            if (bankName == "Unknown Account") "Card ··$digits" else "$bankName Card ··$digits"
        }
        else -> {
            val digits = normalized.removePrefix("suffix:").takeLast(4)
            if (bankName == "Unknown Account") "Account ··$digits" else "$bankName ··$digits"
        }
    }

    companion object {
        const val MATCHING_SCOPE = "owned_account_v1"
        const val ACCOUNT_KIND_BANK_ACCOUNT = "bank_account"
        const val ACCOUNT_KIND_CARD = "card"
        const val ACCOUNT_KIND_VPA = "vpa"
        const val ACCOUNT_KIND_WALLET_PASS = "wallet_pass"
        const val ACCOUNT_KIND_PAYMENT_APP = "payment_app"

        private val CARD_HINT_REGEX = Regex(
            """\b(?:card|credit|debit\s*card|visa|mastercard|amex|rupay|discover|diners)\b""",
            RegexOption.IGNORE_CASE
        )

        private val BANK_PREFIX_RULES: List<Pair<Regex, String>> = listOf(
            Regex("""hdfc""", RegexOption.IGNORE_CASE) to "HDFC",
            Regex("""icici""", RegexOption.IGNORE_CASE) to "ICICI",
            Regex("""(?:sbi|state\s+bank\s+of\s+india)""", RegexOption.IGNORE_CASE) to "SBI",
            Regex("""axis""", RegexOption.IGNORE_CASE) to "Axis",
            Regex("""kotak""", RegexOption.IGNORE_CASE) to "Kotak",
            Regex("""idfc""", RegexOption.IGNORE_CASE) to "IDFC",
            Regex("""indusind""", RegexOption.IGNORE_CASE) to "IndusInd",
            Regex("""yes\s*bank""", RegexOption.IGNORE_CASE) to "Yes Bank",
            Regex("""rbl""", RegexOption.IGNORE_CASE) to "RBL",
            Regex("""federal""", RegexOption.IGNORE_CASE) to "Federal Bank",
            Regex("""chase""", RegexOption.IGNORE_CASE) to "Chase",
            Regex("""bank\s+of\s+america|bofa""", RegexOption.IGNORE_CASE) to "Bank of America",
            Regex("""wells\s+fargo""", RegexOption.IGNORE_CASE) to "Wells Fargo",
            Regex("""capital\s+one""", RegexOption.IGNORE_CASE) to "Capital One",
            Regex("""amex|american\s+express""", RegexOption.IGNORE_CASE) to "Amex",
            Regex("""citi""", RegexOption.IGNORE_CASE) to "Citi",
            Regex("""hsbc""", RegexOption.IGNORE_CASE) to "HSBC",
            Regex("""barclays""", RegexOption.IGNORE_CASE) to "Barclays",
            Regex("""monzo""", RegexOption.IGNORE_CASE) to "Monzo",
            Regex("""revolut""", RegexOption.IGNORE_CASE) to "Revolut",
            Regex("""wise""", RegexOption.IGNORE_CASE) to "Wise",
            Regex("""starling""", RegexOption.IGNORE_CASE) to "Starling",
            Regex("""dbs""", RegexOption.IGNORE_CASE) to "DBS",
            Regex("""ocbc""", RegexOption.IGNORE_CASE) to "OCBC",
            Regex("""uob""", RegexOption.IGNORE_CASE) to "UOB",
            Regex("""visa""", RegexOption.IGNORE_CASE) to "Visa",
            Regex("""mastercard""", RegexOption.IGNORE_CASE) to "Mastercard"
        )

        fun inferBankName(
            aliasText: String?,
            senderHint: String?,
            appDisplayName: String?
        ): String {
            val combined = listOfNotNull(aliasText, senderHint, appDisplayName).joinToString(" ")
            BANK_PREFIX_RULES.firstOrNull { (regex, _) ->
                regex.containsMatchIn(combined)
            }?.let { return it.second }
            return "Unknown Account"
        }

        fun accountKindRank(kind: String): Int = when (kind) {
            ACCOUNT_KIND_BANK_ACCOUNT, ACCOUNT_KIND_CARD, ACCOUNT_KIND_VPA -> 3
            ACCOUNT_KIND_WALLET_PASS -> 2
            ACCOUNT_KIND_PAYMENT_APP -> 1
            else -> 0
        }
    }
}
