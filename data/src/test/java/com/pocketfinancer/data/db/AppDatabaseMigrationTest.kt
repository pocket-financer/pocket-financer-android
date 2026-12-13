package com.pocketfinancer.data.db

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.pocketfinancer.data.model.SmsCandidateOrigin
import com.pocketfinancer.data.model.SmsSourceIdentity
import com.pocketfinancer.data.repository.SmsIngestionRepository
import java.util.UUID
import kotlinx.coroutines.runBlocking
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AppDatabaseMigrationTest {
    @get:Rule
    val migrationHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory()
    )

    @Test
    fun `v1 through v8 consecutive migration preserves accounts and transactions`() {
        migrationHelper.createDatabase(V1_DATABASE_NAME, 1).apply {
            execSQL(
                """
                INSERT INTO accounts (id, name, bank, type, createdAt, updatedAt)
                VALUES ('v1-acct', 'A/c XX1234', 'Synthetic Bank', 'auto-extracted', 100, 100)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO transactions (
                    id, amount, merchant, date, type, accountId, rawMessage, sender,
                    createdAt, updatedAt
                ) VALUES (
                    'v1-tx', 450.5, 'Synthetic Mart', $RECEIVED_AT, 'debit', 'v1-acct',
                    '$DUPLICATE_BODY', '$TEST_SENDER', 100, 100
                )
                """.trimIndent()
            )
            close()
        }

        val migrated = migrationHelper.runMigrationsAndValidate(
            V1_DATABASE_NAME,
            9,
            true,
            AppDatabase.MIGRATION_1_2,
            AppDatabase.MIGRATION_2_3,
            AppDatabase.MIGRATION_3_4,
            AppDatabase.MIGRATION_4_5,
            AppDatabase.MIGRATION_5_6,
            AppDatabase.MIGRATION_6_7,
            AppDatabase.MIGRATION_7_8,
            AppDatabase.MIGRATION_8_9
        )

        migrated.query(
            """
            SELECT id, amount, merchant, isEdited, projectionState, legacyPrecisionStatus,
                   currentRevisionId, slmModelName
            FROM transactions
            WHERE id = 'v1-tx'
            """.trimIndent()
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("v1-tx", cursor.getString(0))
            assertEquals(450.5, cursor.getDouble(1))
            assertEquals("Synthetic Mart", cursor.getString(2))
            assertEquals(0, cursor.getInt(3))
            assertEquals("legacy", cursor.getString(4))
            assertEquals("legacy_double_original_precision_unknown", cursor.getString(5))
            assertEquals("v1-tx:legacy", cursor.getString(6))
            assertTrue(cursor.isNull(7))
        }
        migrated.query("SELECT COUNT(*) FROM accounts WHERE id = 'v1-acct'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.getInt(0))
        }
        migrated.query("SELECT COUNT(*) FROM legacy_transaction_snapshots WHERE transactionId = 'v1-tx'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.getInt(0))
        }
        migrated.close()
    }

    @Test
    fun `v3 to v7 preserves exact duplicates with stable unique identities`() {
        migrationHelper.createDatabase(V3_DATABASE_NAME, 3).apply {
            insertV3Transaction(
                id = "tx-a",
                rawMessage = "Rs 500 debited at Merchant",
                createdAt = 10L
            )
            insertV3Transaction(
                id = "tx-b",
                rawMessage = "Rs 500 debited at Merchant",
                createdAt = 20L
            )
            insertV3Transaction(
                id = "tx-c",
                rawMessage = "Rs 700 debited at Another Merchant",
                createdAt = 30L
            )
            close()
        }

        val migrated = migrationHelper.runMigrationsAndValidate(
            V3_DATABASE_NAME,
            7,
            true,
            AppDatabase.MIGRATION_3_4,
            AppDatabase.MIGRATION_4_5,
            AppDatabase.MIGRATION_5_6,
            AppDatabase.MIGRATION_6_7
        )

        migrated.query(
            """
            SELECT id, rawMessage, sourceMessageId, sourceFingerprint
            FROM transactions
            ORDER BY id
            """.trimIndent()
        ).use { cursor ->
            assertEquals(3, cursor.count)
            val identities = mutableSetOf<String>()
            val bodies = mutableListOf<String>()
            var legacyDuplicates = 0
            while (cursor.moveToNext()) {
                bodies += cursor.getString(1)
                identities += cursor.getString(2)
                if (cursor.getString(2).startsWith("legacy_duplicate:")) {
                    legacyDuplicates += 1
                }
            }
            assertEquals(3, identities.size)
            assertEquals(1, legacyDuplicates)
            assertEquals(
                2,
                bodies.count { it == "Rs 500 debited at Merchant" }
            )
        }
        assertIndexUnique(
            database = migrated,
            table = "transactions",
            index = "index_transactions_sourceConnector_sourceMessageId_sourceEventId",
            expectedUnique = true
        )
        assertIndexUnique(
            database = migrated,
            table = "transactions",
            index = "index_transactions_sourceConnector_sourceFingerprint",
            expectedUnique = false
        )
        migrated.query(
            """
            SELECT COUNT(*)
            FROM sqlite_master
            WHERE type = 'table' AND name = 'queued_sms_candidates'
            """.trimIndent()
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(1, cursor.getInt(0))
        }
        migrated.close()

        // V3 only had the provider's received date. A new provider row uses
        // DATE_SENT canonically but must still resolve this migrated row through
        // its received-date compatibility fingerprint.
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = Room.databaseBuilder(
            context,
            AppDatabase::class.java,
            V3_DATABASE_NAME
        )
            .allowMainThreadQueries()
            .addMigrations(
                AppDatabase.MIGRATION_6_7,
                AppDatabase.MIGRATION_7_8,
                AppDatabase.MIGRATION_8_9,
                AppDatabase.MIGRATION_9_10
            )
            .build()
        try {
            runBlocking {
                val providerIdentity = SmsSourceIdentity.androidSms(
                    providerMessageId = "provider-991",
                    sender = TEST_SENDER,
                    body = DUPLICATE_BODY,
                    sourceTimestamp = SENT_AT,
                    messageType = 1,
                    receivedTimestamp = RECEIVED_AT
                )
                val ingestionRepository = SmsIngestionRepository(
                    database,
                    database.transactionDao(),
                    database.queuedSmsCandidateDao(),
                    database.smsProcessingDao()
                )

                val admission = ingestionRepository.admit(
                    SmsIngestionRepository.NewCandidate(
                        sourceIdentity = providerIdentity,
                        sender = TEST_SENDER,
                        rawMessage = DUPLICATE_BODY,
                        date = RECEIVED_AT,
                        sourceTimestamp = SENT_AT,
                        messageType = 1,
                        origin = SmsCandidateOrigin.MANUAL
                    )
                )

                assertEquals(
                    "tx-a",
                    assertIs<SmsIngestionRepository.AdmissionResult.AlreadySaved>(
                        admission
                    ).transactionId
                )
                assertEquals(3, database.transactionDao().count())
                assertEquals(0, database.queuedSmsCandidateDao().count())
                val canonical = assertNotNull(
                    database.transactionDao().getById("tx-a")
                )
                assertEquals(
                    providerIdentity.fallbackFingerprint,
                    canonical.sourceAlternateFingerprint
                )
                assertEquals(
                    "provider-991",
                    canonical.sourceProviderMessageId
                )
                assertEquals(providerIdentity.messageId, canonical.sourceMessageId)
            }
        } finally {
            database.close()
        }
    }

    @Test
    fun `v4 to v7 preserves provenance and promotes queues to durable operations`() {
        migrationHelper.createDatabase(V4_DATABASE_NAME, 4).apply {
            insertV4Transaction(
                id = "legacy-provider-a",
                sourceProviderMessageId = "same-provider-id",
                sourceMessageId = "fallback:legacy-a",
                sourceFingerprint = "legacy-fingerprint-a"
            )
            insertV4Transaction(
                id = "legacy-provider-b",
                sourceProviderMessageId = "same-provider-id",
                sourceMessageId = "fallback:legacy-b",
                sourceFingerprint = "legacy-fingerprint-b"
            )
            insertV4Candidate(
                candidateKey = "sms_existing_workmanager_key",
                sourceProviderMessageId = "queued-provider-id",
                sourceMessageId = "fallback:queued-v4",
                sourceFingerprint = "queued-v4-fingerprint"
            )
            close()
        }

        val migrated = migrationHelper.runMigrationsAndValidate(
            V4_DATABASE_NAME,
            7,
            true,
            AppDatabase.MIGRATION_4_5,
            AppDatabase.MIGRATION_5_6,
            AppDatabase.MIGRATION_6_7
        )

        migrated.query(
            """
            SELECT COUNT(*), COUNT(DISTINCT id)
            FROM transactions
            WHERE sourceProviderMessageId = 'same-provider-id'
            """.trimIndent()
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(2, cursor.getInt(0))
            assertEquals(2, cursor.getInt(1))
        }
        migrated.query(
            """
            SELECT sourceMessageId, sourceFingerprint
            FROM queued_sms_candidates
            WHERE candidateKey = 'sms_existing_workmanager_key'
            """.trimIndent()
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("fallback:queued-v4", cursor.getString(0))
            assertEquals("queued-v4-fingerprint", cursor.getString(1))
        }
        assertIndexUnique(
            database = migrated,
            table = "transactions",
            index = "index_transactions_sourceConnector_sourceFingerprint",
            expectedUnique = false
        )

        migrated.query(
            """
            SELECT id, sourceId, stableEventId, state, configurationHash
            FROM sms_processing_operations
            WHERE sourceId = 'sms_existing_workmanager_key'
            """.trimIndent()
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertNotNull(UUID.fromString(cursor.getString(0)))
            assertEquals("sms_existing_workmanager_key", cursor.getString(1))
            assertNotNull(UUID.fromString(cursor.getString(2)))
            assertEquals("awaiting_configuration", cursor.getString(3))
            assertEquals("legacy-unconfigured", cursor.getString(4))
        }
        migrated.query(
            """
            SELECT exactMinorUnits, projectionState, legacyPrecisionStatus, currentRevisionId
            FROM transactions
            WHERE id = 'legacy-provider-a'
            """.trimIndent()
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertTrue(cursor.isNull(0))
            assertEquals("legacy", cursor.getString(1))
            assertEquals(
                "legacy_double_original_precision_unknown",
                cursor.getString(2)
            )
            assertEquals("legacy-provider-a:legacy", cursor.getString(3))
        }

        // V5 permits exact-identical evidence when authoritative ids differ.
        migrated.insertV4Transaction(
            id = "provider-exact-a",
            sourceProviderMessageId = "provider-a",
            sourceMessageId = "provider:provider-a",
            sourceFingerprint = "exact-shared-fingerprint"
        )
        migrated.insertV4Transaction(
            id = "provider-exact-b",
            sourceProviderMessageId = "provider-b",
            sourceMessageId = "provider:provider-b",
            sourceFingerprint = "exact-shared-fingerprint"
        )
        migrated.query(
            """
            SELECT COUNT(*)
            FROM transactions
            WHERE sourceFingerprint = 'exact-shared-fingerprint'
            """.trimIndent()
        ).use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals(2, cursor.getInt(0))
        }
        migrated.close()
    }

    @Test
    fun `v6 to v7 adds nullable indexed transaction fingerprints`() {
        migrationHelper.createDatabase(V6_DATABASE_NAME, 6).close()
        val migrated = migrationHelper.runMigrationsAndValidate(
            V6_DATABASE_NAME,
            7,
            true,
            AppDatabase.MIGRATION_6_7
        )
        migrated.query("PRAGMA table_info(`sms_reconstructed_results`)").use { cursor ->
            var found = false
            while (cursor.moveToNext()) {
                if (cursor.getString(1) == "transactionFingerprint") {
                    found = true
                    assertEquals(0, cursor.getInt(3))
                }
            }
            assertTrue(found)
        }
        assertIndexUnique(
            migrated,
            "sms_reconstructed_results",
            "index_sms_reconstructed_results_transactionFingerprint",
            expectedUnique = false
        )
        assertIndexUnique(
            migrated,
            "account_aliases",
            "index_account_aliases_normalizedAliasHash_matchingScope",
            expectedUnique = false
        )
        migrated.close()
    }

    @Test
    fun `v7 to v8 adds review v2 evidence without changing review v1`() {
        migrationHelper.createDatabase(V7_DATABASE_NAME, 7).close()

        val migrated = migrationHelper.runMigrationsAndValidate(
            V7_DATABASE_NAME,
            8,
            true,
            AppDatabase.MIGRATION_7_8
        )

        migrated.query("PRAGMA table_info(`sms_review_case_v2_extensions`)").use { cursor ->
            val names = buildSet {
                while (cursor.moveToNext()) add(cursor.getString(1))
            }
            assertEquals(
                setOf(
                    "reviewCaseId",
                    "operationId",
                    "contractVersion",
                    "furthestStage",
                    "analyzerSuggestionsJson",
                    "fieldEvidenceJson",
                    "createdAt"
                ),
                names
            )
        }
        assertIndexUnique(
            migrated,
            "sms_review_case_v2_extensions",
            "index_sms_review_case_v2_extensions_operationId",
            expectedUnique = true
        )
        migrated.query("PRAGMA table_info(`sms_review_cases`)").use { cursor ->
            val names = buildSet {
                while (cursor.moveToNext()) add(cursor.getString(1))
            }
            assertEquals(
                setOf(
                    "id", "sourceId", "currentOperationId", "state", "revision",
                    "reasonCodesJson", "draftJson", "stableEventIdsJson", "createdAt",
                    "updatedAt"
                ),
                names
            )
        }
        migrated.close()
    }

    @Test
    fun `v8 to v9 migrates tombstone metadata cleans unstarted v1 rows and backfills null sourceEventId`() {
        val dbV8 = migrationHelper.createDatabase(V8_DATABASE_NAME, 8)
        dbV8.execSQL(
            """
            INSERT INTO accounts (id, name, bank, type, createdAt, updatedAt)
            VALUES ('acct-8', 'A/c XX1234', 'Bank', 'manual', 100, 100)
            """.trimIndent()
        )
        dbV8.execSQL(
            """
            INSERT INTO transactions (
                id, amount, merchant, date, type, accountId, rawMessage, sender,
                isEdited, createdAt, updatedAt, sourceConnector, sourceMessageId, sourceFingerprint
            ) VALUES (
                'tx-null-event', 100.0, 'Shop', 1000, 'debit', 'acct-8', 'Rs 100 debited', 'AX',
                0, 100, 100, 'android_sms', 'provider:m1', 'fp-1'
            )
            """.trimIndent()
        )
        val tombstoneJson = """{"body_sha256":"${"a".repeat(64)}","reason":"prefilter_otp","tombstoned_at_epoch_ms":100}"""
        dbV8.execSQL(
            """
            INSERT INTO sms_admitted_sources (
                id, sourceConnector, sourceMessageId, sourceProviderMessageId,
                sourceFingerprint, sourceAlternateFingerprint, sender, rawMessage,
                sourceTimestamp, messageType, origin, admissionReceiptId, admittedAt,
                retentionState, deletionEpoch
            ) VALUES (
                'src-tomb', 'android_sms', 'provider:t1', 't1',
                'fp-t1', ?, '', '', 1000, 1, 'realtime', 'rec-1', 100,
                'tombstoned_excluded', 0
            )
            """.trimIndent(),
            arrayOf(tombstoneJson)
        )
        dbV8.execSQL(
            """
            INSERT INTO sms_admitted_sources (
                id, sourceConnector, sourceMessageId, sourceProviderMessageId,
                sourceFingerprint, sourceAlternateFingerprint, sender, rawMessage,
                sourceTimestamp, messageType, origin, admissionReceiptId, admittedAt,
                retentionState, deletionEpoch
            ) VALUES (
                'src-v1', 'android_sms', 'provider:v1', 'v1',
                'fp-v1', 'alt-v1', 'AX', 'Rs 50 debited', 1000, 1, 'realtime', 'rec-2', 100,
                'admitted', 0
            )
            """.trimIndent()
        )
        dbV8.execSQL(
            """
            INSERT INTO sms_processing_operations (
                id, sourceId, parentOperationId, stableEventId, trigger, configurationJson,
                configurationHash, contractReleaseId, state, transitionSequence, ownerToken,
                ownerGeneration, claimExpiresAt, createdAt, updatedAt, settledAt,
                settlementReceiptJson, deletionEpoch
            ) VALUES (
                'op-v1', 'src-v1', NULL, 'ev-v1', 'realtime', '{}', '${"b".repeat(64)}',
                'native-integration-v1', 'awaiting_configuration', 0, NULL, 0, NULL,
                100, 100, NULL, NULL, 0
            )
            """.trimIndent()
        )
        dbV8.close()

        val migrated = migrationHelper.runMigrationsAndValidate(
            V8_DATABASE_NAME,
            9,
            true,
            AppDatabase.MIGRATION_8_9
        )
        migrated.query("SELECT sourceEventId FROM transactions WHERE id = 'tx-null-event'").use {
            assertTrue(it.moveToFirst())
            assertEquals("legacy", it.getString(0))
        }
        migrated.query(
            "SELECT sourceAlternateFingerprint, tombstoneMetadataJson FROM sms_admitted_sources WHERE id = 'src-tomb'"
        ).use {
            assertTrue(it.moveToFirst())
            assertTrue(it.isNull(0))
            assertEquals(tombstoneJson, it.getString(1))
        }
        migrated.query("SELECT COUNT(*) FROM sms_processing_operations WHERE id = 'op-v1'").use {
            assertTrue(it.moveToFirst())
            assertEquals(0, it.getInt(0))
        }
        migrated.query("SELECT retentionState FROM sms_admitted_sources WHERE id = 'src-v1'").use {
            assertTrue(it.moveToFirst())
            assertEquals("admitted", it.getString(0))
        }
        migrated.close()
    }

    private fun androidx.sqlite.db.SupportSQLiteDatabase.insertV3Transaction(
        id: String,
        rawMessage: String,
        createdAt: Long
    ) {
        execSQL(
            """
            INSERT INTO transactions (
                id, amount, merchant, date, type, accountId, rawMessage, sender,
                isEdited, createdAt, updatedAt, slmPromptEvalMs, slmEvalMs,
                slmNumTokens, slmModelName
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            arrayOf<Any?>(
                id,
                500.0,
                "Merchant",
                RECEIVED_AT,
                "debit",
                "account-id",
                rawMessage,
                "AX-HDFCBK",
                0,
                createdAt,
                createdAt,
                null,
                null,
                null,
                null
            )
        )
    }

    private fun assertIndexUnique(
        database: androidx.sqlite.db.SupportSQLiteDatabase,
        table: String,
        index: String,
        expectedUnique: Boolean
    ) {
        database.query("PRAGMA index_list(`$table`)").use { cursor ->
            val nameIndex = cursor.getColumnIndexOrThrow("name")
            val uniqueIndex = cursor.getColumnIndexOrThrow("unique")
            var actual: Boolean? = null
            while (cursor.moveToNext()) {
                if (cursor.getString(nameIndex) == index) {
                    actual = cursor.getInt(uniqueIndex) == 1
                    break
                }
            }
            assertNotNull(actual, "Missing index $index")
            assertEquals(expectedUnique, actual)
        }
    }

    private fun androidx.sqlite.db.SupportSQLiteDatabase.insertV4Transaction(
        id: String,
        sourceProviderMessageId: String?,
        sourceMessageId: String,
        sourceFingerprint: String
    ) {
        execSQL(
            """
            INSERT INTO transactions (
                id, amount, merchant, date, type, accountId, rawMessage, sender,
                isEdited, createdAt, updatedAt, slmPromptEvalMs, slmEvalMs,
                slmNumTokens, slmModelName, sourceConnector,
                sourceProviderMessageId, sourceMessageId, sourceFingerprint,
                sourceAlternateFingerprint
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            arrayOf<Any?>(
                id,
                500.0,
                "Merchant",
                RECEIVED_AT,
                "debit",
                "account-id",
                DUPLICATE_BODY,
                TEST_SENDER,
                0,
                10L,
                10L,
                null,
                null,
                null,
                null,
                SmsSourceIdentity.ANDROID_SMS_CONNECTOR,
                sourceProviderMessageId,
                sourceMessageId,
                sourceFingerprint,
                null
            )
        )
    }

    private fun androidx.sqlite.db.SupportSQLiteDatabase.insertV4Candidate(
        candidateKey: String,
        sourceProviderMessageId: String?,
        sourceMessageId: String,
        sourceFingerprint: String
    ) {
        execSQL(
            """
            INSERT INTO queued_sms_candidates (
                candidateKey, sourceConnector, sourceMessageId,
                sourceFingerprint, sourceAlternateFingerprint,
                sourceProviderMessageId, sender, rawMessage, date,
                sourceTimestamp, messageType, origin, state, claimToken,
                claimedAt, attemptCount, lastError, createdAt, updatedAt
            ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
            """.trimIndent(),
            arrayOf<Any?>(
                candidateKey,
                SmsSourceIdentity.ANDROID_SMS_CONNECTOR,
                sourceMessageId,
                sourceFingerprint,
                null,
                sourceProviderMessageId,
                TEST_SENDER,
                DUPLICATE_BODY,
                RECEIVED_AT,
                SENT_AT,
                1,
                SmsCandidateOrigin.AUTOMATIC.persistedValue,
                "pending",
                null,
                null,
                0,
                null,
                10L,
                10L
            )
        )
    }

    private companion object {
        const val V1_DATABASE_NAME = "migration-v1-v9"
        const val V3_DATABASE_NAME = "migration-v3-v6"
        const val V4_DATABASE_NAME = "migration-v4-v6"
        const val V6_DATABASE_NAME = "migration-v6-v7"
        const val V7_DATABASE_NAME = "migration-v7-v8"
        const val V8_DATABASE_NAME = "migration-v8-v9"
        const val TEST_SENDER = "AX-HDFCBK"
        const val DUPLICATE_BODY = "Rs 500 debited at Merchant"
        const val SENT_AT = 1_200_000L
        const val RECEIVED_AT = 1_234_567L
    }
}
