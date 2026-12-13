package com.pocketfinancer.pipeline

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.pocketfinancer.data.model.SmsSourceIdentity
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import org.junit.Test

class SmsNotificationHelperTest {

    @Test
    fun `distinct provider candidates sharing sender and timestamp keep distinct notifications`() {
        val firstProviderCandidate = SmsSourceIdentity.androidSms(
            providerMessageId = "101",
            sender = "AX-BANK",
            body = "Rs 100 debited",
            sourceTimestamp = 1_000L,
            messageType = 1
        )
        val secondProviderCandidate = SmsSourceIdentity.androidSms(
            providerMessageId = "102",
            sender = "AX-BANK",
            body = "Rs 100 debited",
            sourceTimestamp = 1_000L,
            messageType = 1
        )

        assertNotEquals(
            SmsNotificationHelper.getNotificationId(
                firstProviderCandidate.opaqueCandidateKey
            ),
            SmsNotificationHelper.getNotificationId(
                secondProviderCandidate.opaqueCandidateKey
            )
        )
    }

    @Test
    fun `daily sync content intent attaches EXTRA_START_DAILY_SYNC extra`() {
        val launchIntent = mockk<Intent>(relaxed = true)
        val packageManager = mockk<PackageManager>()
        val context = mockk<Context>()
        every { context.packageName } returns "com.pocketfinancer"
        every { context.packageManager } returns packageManager
        every { packageManager.getLaunchIntentForPackage("com.pocketfinancer") } returns launchIntent

        val intent = SmsNotificationHelper.createDailySyncContentIntent(context)

        assertEquals(launchIntent, intent)
        assertEquals("com.pocketfinancer.EXTRA_START_DAILY_SYNC", SmsNotificationHelper.EXTRA_START_DAILY_SYNC)
        verify(exactly = 1) {
            launchIntent.putExtra(SmsNotificationHelper.EXTRA_START_DAILY_SYNC, true)
        }
    }

    @Test
    fun `required channels include parsing and daily prompt channels`() {
        val ids = SmsNotificationHelper.requiredChannels.map { it.id }
        assertEquals(
            listOf(
                SmsNotificationHelper.CHANNEL_ID,
                SmsNotificationHelper.DAILY_PROMPT_CHANNEL_ID,
                SmsNotificationHelper.MODEL_DOWNLOAD_CHANNEL_ID
            ),
            ids
        )
        assertEquals(
            NotificationManager.IMPORTANCE_DEFAULT,
            SmsNotificationHelper.requiredChannels.first {
                it.id == SmsNotificationHelper.DAILY_PROMPT_CHANNEL_ID
            }.importance
        )
    }
}
