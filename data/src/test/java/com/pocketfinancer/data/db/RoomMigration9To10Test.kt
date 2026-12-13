package com.pocketfinancer.data.db

import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.platform.app.InstrumentationRegistry
import com.pocketfinancer.data.db.entity.MonitoredAppEntity
import com.pocketfinancer.data.db.entity.TransactionLinkedSourceEntity
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.runBlocking
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RoomMigration9To10Test {
    @get:Rule
    val migrationHelper = MigrationTestHelper(
        InstrumentationRegistry.getInstrumentation(),
        AppDatabase::class.java,
        emptyList(),
        FrameworkSQLiteOpenHelperFactory()
    )

    @Test
    fun `v9 to v10 adds multi-channel source columns, accountKind, transaction_linked_sources, and monitored_apps`() {
        migrationHelper.createDatabase(DB_NAME, 9).apply {
            execSQL(
                """
                INSERT INTO accounts (id, name, bank, type, createdAt, updatedAt)
                VALUES ('acct-1', 'HDFC Bank A/c XX4821', 'HDFC Bank', 'auto-extracted', 1000, 1000)
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO sms_admitted_sources (
                    id, sourceConnector, sourceMessageId, sourceProviderMessageId,
                    sourceFingerprint, sourceAlternateFingerprint, sender, rawMessage,
                    sourceTimestamp, messageType, origin, admissionReceiptId,
                    admittedAt, retentionState, deletionEpoch, tombstoneMetadataJson
                ) VALUES (
                    'src-1', 'android_sms', 'provider:42', '42', 'fp-1', NULL,
                    'AX-HDFCBK', 'Rs 500 debited', 1000, 1, 'realtime', 'rec-1',
                    1000, 'retained', 0, NULL
                )
                """.trimIndent()
            )
            execSQL(
                """
                INSERT INTO queued_sms_candidates (
                    candidateKey, sourceConnector, sourceMessageId, sourceFingerprint,
                    sourceAlternateFingerprint, sourceProviderMessageId, sender, rawMessage,
                    date, sourceTimestamp, messageType, origin, state, claimToken,
                    claimedAt, attemptCount, lastError, createdAt, updatedAt
                ) VALUES (
                    'cand-1', 'android_sms', 'provider:43', 'fp-2', NULL, '43',
                    'AX-HDFCBK', 'Rs 100 debited', 1000, 1000, 1, 'automatic',
                    'pending', NULL, NULL, 0, NULL, 1000, 1000
                )
                """.trimIndent()
            )
            close()
        }

        val migrated = migrationHelper.runMigrationsAndValidate(
            DB_NAME,
            10,
            true,
            AppDatabase.MIGRATION_9_10
        )

        migrated.query("SELECT accountKind FROM accounts WHERE id = 'acct-1'").use {
            assertTrue(it.moveToFirst())
            assertEquals("bank_account", it.getString(0))
        }
        migrated.query(
            "SELECT sourceChannel, sourceAppPackage, sourceAppDisplayName, sourceTitle FROM sms_admitted_sources WHERE id = 'src-1'"
        ).use {
            assertTrue(it.moveToFirst())
            assertEquals("sms", it.getString(0))
            assertTrue(it.isNull(1))
            assertTrue(it.isNull(2))
            assertTrue(it.isNull(3))
        }
        migrated.query(
            "SELECT sourceChannel, sourceAppPackage FROM queued_sms_candidates WHERE candidateKey = 'cand-1'"
        ).use {
            assertTrue(it.moveToFirst())
            assertEquals("sms", it.getString(0))
            assertTrue(it.isNull(1))
        }
        migrated.close()

        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.databaseBuilder(context, AppDatabase::class.java, DB_NAME)
            .allowMainThreadQueries()
            .addMigrations(AppDatabase.MIGRATION_9_10)
            .build()
        try {
            runBlocking {
                db.monitoredAppDao().upsert(
                    MonitoredAppEntity(
                        packageName = "com.google.android.apps.nbu.paisa.user",
                        displayName = "Google Pay",
                        category = "upi",
                        enabled = true,
                        autoMatchedFromCatalog = true,
                        userModified = false,
                        updatedAt = 2000L
                    )
                )
                assertTrue(db.monitoredAppDao().isPackageEnabled("com.google.android.apps.nbu.paisa.user"))

                val linkId = UUID.randomUUID().toString()
                db.transactionLinkedSourceDao().insertIgnore(
                    TransactionLinkedSourceEntity(
                        id = linkId,
                        transactionId = "tx-1",
                        sourceId = "src-1",
                        operationId = null,
                        stableEventId = "ev-1",
                        sourceChannel = "sms",
                        sourceConnector = "android_sms",
                        sourceMessageId = "provider:42",
                        sourceProviderMessageId = "42",
                        sourceFingerprint = "fp-1",
                        sender = "AX-HDFCBK",
                        rawMessage = "Rs 500 debited",
                        occurredAt = 1000L,
                        linkedAt = 2000L,
                        linkReason = "primary"
                    )
                )
                assertEquals(1, db.transactionLinkedSourceDao().getForTransaction("tx-1").size)
                assertNotNull(db.transactionLinkedSourceDao().findBySourceId("src-1"))
                assertNull(db.transactionLinkedSourceDao().findBySourceId("missing"))
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun `v1 through v10 full consecutive migration succeeds cleanly`() {
        migrationHelper.createDatabase(DB_FULL_NAME, 1).apply {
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
                    'v1-tx', 450.5, 'Synthetic Mart', 1234567, 'debit', 'v1-acct',
                    'Rs 450.50 debited', 'AX-SYNTH', 100, 100
                )
                """.trimIndent()
            )
            close()
        }

        val migrated = migrationHelper.runMigrationsAndValidate(
            DB_FULL_NAME,
            10,
            true,
            AppDatabase.MIGRATION_1_2,
            AppDatabase.MIGRATION_2_3,
            AppDatabase.MIGRATION_3_4,
            AppDatabase.MIGRATION_4_5,
            AppDatabase.MIGRATION_5_6,
            AppDatabase.MIGRATION_6_7,
            AppDatabase.MIGRATION_7_8,
            AppDatabase.MIGRATION_8_9,
            AppDatabase.MIGRATION_9_10
        )
        migrated.query("SELECT accountKind FROM accounts WHERE id = 'v1-acct'").use {
            assertTrue(it.moveToFirst())
            assertEquals("bank_account", it.getString(0))
        }
        migrated.close()
    }

    private companion object {
        const val DB_NAME = "migration-v9-v10"
        const val DB_FULL_NAME = "migration-v1-v10"
    }
}
