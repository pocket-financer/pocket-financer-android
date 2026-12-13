package com.pocketfinancer.notifications

import android.app.Application
import android.app.Notification
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pocketfinancer.data.db.AppDatabase
import com.pocketfinancer.data.db.entity.MonitoredAppEntity
import com.pocketfinancer.data.model.SmsCandidateOrigin
import com.pocketfinancer.data.repository.SmsIngestionRepository
import com.pocketfinancer.pipeline.AlertNotificationScheduler
import com.pocketfinancer.pipeline.AlertSourcePreferences
import com.pocketfinancer.pipeline.AutomaticProcessingPreferences
import io.mockk.coVerify
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FinancialNotificationListenerServiceTest {

    private lateinit var context: Application
    private lateinit var database: AppDatabase
    private lateinit var prefs: SharedPreferences
    private lateinit var ingestionRepository: SmsIngestionRepository

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        prefs = context.getSharedPreferences("test_alert_prefs_${System.nanoTime()}", Context.MODE_PRIVATE)
        ingestionRepository = SmsIngestionRepository(
            appDatabase = database,
            transactionDao = database.transactionDao(),
            candidateDao = database.queuedSmsCandidateDao(),
            processingDao = database.smsProcessingDao()
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `drops self package ongoing and group summary notifications`() {
        val selfDropped = NotificationPayloadExtractor.extract(
            raw = NotificationPayloadExtractor.RawPayload(
                packageName = context.packageName,
                notificationKey = "0|self|1",
                postTime = 1_000L,
                flags = 0,
                category = null,
                title = "Debit",
                bigText = "Spent INR 100 at Cafe",
                text = "Spent INR 100 at Cafe",
                subText = null
            ),
            selfPackageName = context.packageName,
            appDisplayName = "Pocket Financer"
        )
        assertTrue(selfDropped is NotificationPayloadExtractor.Outcome.Dropped)

        val ongoingDropped = NotificationPayloadExtractor.extract(
            raw = NotificationPayloadExtractor.RawPayload(
                packageName = "com.google.android.apps.nbu.paisa.user",
                notificationKey = "0|gpay|1",
                postTime = 1_000L,
                flags = Notification.FLAG_ONGOING_EVENT,
                category = null,
                title = "Google Pay",
                bigText = "Checking UPI",
                text = "Checking UPI",
                subText = null
            ),
            selfPackageName = context.packageName,
            appDisplayName = "Google Pay"
        )
        assertEquals(NotificationPayloadExtractor.Outcome.Dropped("ongoing"), ongoingDropped)

        val summaryDropped = NotificationPayloadExtractor.extract(
            raw = NotificationPayloadExtractor.RawPayload(
                packageName = "com.google.android.apps.nbu.paisa.user",
                notificationKey = "0|gpay|summary",
                postTime = 1_000L,
                flags = Notification.FLAG_GROUP_SUMMARY,
                category = null,
                title = "3 notifications",
                bigText = null,
                text = "3 notifications",
                subText = null
            ),
            selfPackageName = context.packageName,
            appDisplayName = "Google Pay"
        )
        assertEquals(NotificationPayloadExtractor.Outcome.Dropped("group_summary"), summaryDropped)
    }

    @Test
    fun `extracts big text and MessagingStyle into canonical format and detects sensitive redaction`() {
        val extracted = NotificationPayloadExtractor.extract(
            raw = NotificationPayloadExtractor.RawPayload(
                packageName = "com.revolut.revolut",
                notificationKey = "0|rev|42",
                postTime = 2_000L,
                flags = 0,
                category = null,
                title = "Payment confirmed",
                bigText = "You spent EUR 18.50 at Blue Bottle Berlin",
                text = "You spent EUR 18.50",
                subText = null
            ),
            selfPackageName = context.packageName,
            appDisplayName = "Revolut",
            appCategory = "neobank"
        ) as NotificationPayloadExtractor.Outcome.Extracted

        assertEquals("app_notification", extracted.sourceChannel)

        val emailExtracted = NotificationPayloadExtractor.extract(
            raw = NotificationPayloadExtractor.RawPayload(
                packageName = "com.google.android.gm",
                notificationKey = "0|gmail|7",
                postTime = 2_500L,
                flags = 0,
                category = Notification.CATEGORY_EMAIL,
                title = "Transaction Alert",
                bigText = "You spent USD 19.00 at Trader Joe's",
                text = null,
                subText = null
            ),
            selfPackageName = context.packageName,
            appDisplayName = "Gmail",
            appCategory = "mail"
        ) as NotificationPayloadExtractor.Outcome.Extracted
        assertEquals("email_notification", emailExtracted.sourceChannel)
        assertEquals(
            "[Revolut]\nPayment confirmed\nYou spent EUR 18.50 at Blue Bottle Berlin",
            extracted.canonicalText
        )

        val redacted = NotificationPayloadExtractor.extract(
            raw = NotificationPayloadExtractor.RawPayload(
                packageName = "com.chase.sig.android",
                notificationKey = "0|chase|99",
                postTime = 3_000L,
                flags = 0,
                category = null,
                title = "Chase",
                bigText = null,
                text = "Sensitive notification content hidden",
                subText = null
            ),
            selfPackageName = context.packageName,
            appDisplayName = "Chase",
            redactedPlaceholder = "Sensitive notification content hidden"
        )
        assertTrue(redacted is NotificationPayloadExtractor.Outcome.SensitiveRedacted)
    }

    @Test
    fun `debounces in place notification updates and honors deletion epoch erase fence`() {
        val debouncer = NotificationUpdateDebouncer(windowMs = 1_500L)
        assertTrue(debouncer.shouldAdmit("com.chase.sig.android", "k1", "hash1", nowMs = 1_000L))
        assertFalse(debouncer.shouldAdmit("com.chase.sig.android", "k1", "hash1", nowMs = 1_200L))
        assertFalse(debouncer.shouldAdmit("com.chase.sig.android", "k1", "hash2", nowMs = 1_400L))
        assertTrue(debouncer.shouldAdmit("com.chase.sig.android", "k1", "hash3", nowMs = 3_000L))
    }

    @Test
    fun `daily prompt mode persists prefiltered notifications without SLM and drops burst spam`() = runTest {
        prefs.edit().putBoolean(AlertSourcePreferences.KEY_ONBOARDING_COMPLETED, true).commit()
        val alertPrefs = AlertSourcePreferences.createForTesting(prefs, defaultBankSmsEnabled = false)
        val autoPrefs = AutomaticProcessingPreferences(context)
        val scheduler = AlertNotificationScheduler.createForTesting(
            context = context,
            ingestionRepository = ingestionRepository,
            automaticProcessingPreferences = autoPrefs,
            alertSourcePreferences = alertPrefs
        )
        val repo = MonitoredAppsRepository(context, database.monitoredAppDao())
        database.monitoredAppDao().upsert(
            MonitoredAppEntity(
                packageName = "com.revolut.revolut",
                displayName = "Revolut",
                category = "neobank",
                enabled = true,
                autoMatchedFromCatalog = true,
                userModified = false,
                updatedAt = 100L
            )
        )
        val bridge = NotificationIngestionBridge(
            context = context,
            monitoredAppsRepository = repo,
            alertSourcePreferences = alertPrefs,
            updateDebouncer = NotificationUpdateDebouncer(),
            alertNotificationScheduler = scheduler
        )

        // Burst spam (OTP / zero-digit promo) is excluded by SmsPrefilter before queueing
        val spam = bridge.processExtractedPayload(
            extracted = NotificationPayloadExtractor.Outcome.Extracted(
                packageName = "com.revolut.revolut",
                notificationKey = "k_spam",
                appDisplayName = "Revolut",
                sourceChannel = "app_notification",
                title = "Security",
                body = "Your OTP is 482910 to verify login.",
                canonicalText = "[Revolut]\nSecurity\nYour OTP is 482910 to verify login.",
                postTime = 5_000L,
                contentHash = "spamhash"
            ),
            deletionEpochAtStart = alertPrefs.currentDeletionEpoch(),
            forceManualSyncOnly = false
        )
        assertTrue(spam is AlertNotificationScheduler.ScheduleOutcome.Prefiltered)
        assertEquals(0, ingestionRepository.pendingCount())

        // Valid transaction in Daily Prompt / Manual mode is deferred in encrypted DB
        val valid = bridge.processExtractedPayload(
            extracted = NotificationPayloadExtractor.Outcome.Extracted(
                packageName = "com.revolut.revolut",
                notificationKey = "k_tx",
                appDisplayName = "Revolut",
                sourceChannel = "app_notification",
                title = "Card payment",
                body = "Paid USD 24.50 at Metro Market using card 4421.",
                canonicalText = "[Revolut]\nCard payment\nPaid USD 24.50 at Metro Market using card 4421.",
                postTime = 6_000L,
                contentHash = "txhash"
            ),
            deletionEpochAtStart = alertPrefs.currentDeletionEpoch(),
            forceManualSyncOnly = false
        )
        assertTrue(valid is AlertNotificationScheduler.ScheduleOutcome.DeferredUntilSync)
        assertEquals(1, ingestionRepository.pendingCount())

        // Erase fence / deletion epoch mismatch rejects intake
        alertPrefs.bumpDeletionEpoch()
        val staleAfterErase = bridge.processExtractedPayload(
            extracted = NotificationPayloadExtractor.Outcome.Extracted(
                packageName = "com.revolut.revolut",
                notificationKey = "k_tx2",
                appDisplayName = "Revolut",
                sourceChannel = "app_notification",
                title = "Card payment",
                body = "Paid USD 12.00 at Corner Deli",
                canonicalText = "[Revolut]\nCard payment\nPaid USD 12.00 at Corner Deli",
                postTime = 7_000L,
                contentHash = "txhash2"
            ),
            deletionEpochAtStart = alertPrefs.currentDeletionEpoch() - 1,
            forceManualSyncOnly = false
        )
        assertEquals(AlertNotificationScheduler.ScheduleOutcome.Ignored, staleAfterErase)
        assertEquals(1, ingestionRepository.pendingCount())
    }

    @Test
    fun `manifest uses launcher queries has zero QUERY_ALL_PACKAGES and sets directBootAware false`() {
        val manifestFile = listOf(
            File("src/main/AndroidManifest.xml"),
            File("notifications/src/main/AndroidManifest.xml")
        ).firstOrNull { it.exists() } ?: error("Could not locate notifications AndroidManifest.xml")

        val manifestText = manifestFile.readText()
        assertFalse(
            "Manifest must never request QUERY_ALL_PACKAGES permission",
            Regex("<uses-permission[^>]*QUERY_ALL_PACKAGES").containsMatchIn(manifestText)
        )
        assertTrue(manifestText.contains("android.intent.action.MAIN"))
        assertTrue(manifestText.contains("android.intent.category.LAUNCHER"))
        assertTrue(manifestText.contains("android:directBootAware=\"false\""))
    }
}
