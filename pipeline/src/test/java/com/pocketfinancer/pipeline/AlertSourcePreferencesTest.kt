package com.pocketfinancer.pipeline

import android.app.Application
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AlertSourcePreferencesTest {

    private val context: Application = ApplicationProvider.getApplicationContext()

    @Test
    fun `deletion epoch and erase fence reset channel flags cleanly`() {
        val prefs = context.getSharedPreferences("alert_src_${System.nanoTime()}", Context.MODE_PRIVATE)
        val alertPrefs = AlertSourcePreferences(prefs, defaultBankSmsEnabled = false)

        assertFalse(alertPrefs.bankSmsEnabled.value)
        assertTrue(alertPrefs.appNotificationsEnabled.value)

        alertPrefs.setBankSmsEnabled(true)
        assertTrue(alertPrefs.bankSmsEnabled.value)

        alertPrefs.incrementSensitiveRedactionCount()
        assertEquals(1, alertPrefs.sensitiveRedactionCount.value)

        val epoch1 = alertPrefs.bumpDeletionEpoch()
        assertEquals(1L, epoch1)

        alertPrefs.resetForLocalErase()
        assertFalse(alertPrefs.bankSmsEnabled.value)
        assertTrue(alertPrefs.appNotificationsEnabled.value)
        assertEquals(0, alertPrefs.sensitiveRedactionCount.value)
    }

    @Test
    fun `model download and alert notifications preserve lockscreen privacy`() {
        val notification = AlertNotificationHelper.buildModelDownloadProgressNotification(
            context = context,
            modelName = "Qwen3-0.6B-Q4_K_M",
            progressPercent = 45,
            downloadedMb = 173f,
            totalMb = 385f,
            speedMbps = 4.2f,
            etaSeconds = 50,
            cancelPendingIntent = null
        )

        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, notification.visibility)
        assertNotNull(notification.publicVersion)
        val title = notification.extras.getString(NotificationCompat.EXTRA_TITLE).orEmpty()
        val text = notification.extras.getString(NotificationCompat.EXTRA_TEXT).orEmpty()
        assertTrue(title.contains("Downloading"))
        assertTrue(text.contains("45%"))
        assertFalse(text.contains("₹"))
        assertFalse(text.contains("$"))
    }
}
