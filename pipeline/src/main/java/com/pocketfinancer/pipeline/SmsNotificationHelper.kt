package com.pocketfinancer.pipeline

import android.app.PendingIntent
import android.content.Context
import android.content.Intent

/**
 * Compatibility facade delegating to [AlertNotificationHelper].
 */
object SmsNotificationHelper {
    const val CHANNEL_ID = AlertNotificationHelper.CHANNEL_ID
    const val DAILY_PROMPT_CHANNEL_ID = AlertNotificationHelper.DAILY_PROMPT_CHANNEL_ID
    const val MODEL_DOWNLOAD_CHANNEL_ID = AlertNotificationHelper.MODEL_DOWNLOAD_CHANNEL_ID
    const val DAILY_PROMPT_NOTIFICATION_ID = AlertNotificationHelper.DAILY_PROMPT_NOTIFICATION_ID
    const val EXTRA_START_DAILY_SYNC = AlertNotificationHelper.EXTRA_START_DAILY_SYNC

    internal val requiredChannels get() = AlertNotificationHelper.requiredChannels

    fun ensureChannels(context: Context) = AlertNotificationHelper.ensureChannels(context)

    fun createNotificationChannel(context: Context) =
        AlertNotificationHelper.createNotificationChannel(context)

    fun createDailyPromptChannel(context: Context) =
        AlertNotificationHelper.createDailyPromptChannel(context)

    fun getNotificationId(candidateKey: String): Int =
        AlertNotificationHelper.getNotificationId(candidateKey)

    internal fun createDailySyncContentIntent(context: Context): Intent =
        AlertNotificationHelper.createDailySyncContentIntent(context)

    fun showSkippedNotification(context: Context, candidateKey: String) =
        AlertNotificationHelper.showSkippedNotification(context, candidateKey)

    fun showProcessingNotification(context: Context, candidateKey: String, stageText: String) =
        AlertNotificationHelper.showProcessingNotification(context, candidateKey, stageText)

    fun showWaitingForModelNotification(context: Context, candidateKey: String) =
        AlertNotificationHelper.showWaitingForModelNotification(context, candidateKey)

    fun showRetryNotification(context: Context, candidateKey: String) =
        AlertNotificationHelper.showRetryNotification(context, candidateKey)

    fun showSuccessNotification(context: Context, candidateKey: String, newlyInserted: Boolean) =
        AlertNotificationHelper.showSuccessNotification(context, candidateKey, newlyInserted)

    fun showFailureNotification(context: Context, candidateKey: String, reason: String) =
        AlertNotificationHelper.showFailureNotification(context, candidateKey, reason)

    fun cancelCandidateNotification(context: Context, candidateKey: String) =
        AlertNotificationHelper.cancelCandidateNotification(context, candidateKey)

    fun showDailySyncPromptNotification(
        context: Context,
        eligibleCount: Int,
        syncNowPendingIntent: PendingIntent
    ) = AlertNotificationHelper.showDailySyncPromptNotification(
        context,
        eligibleCount,
        syncNowPendingIntent
    )

    fun cancelDailySyncPromptNotification(context: Context) =
        AlertNotificationHelper.cancelDailySyncPromptNotification(context)

    fun cancelLegacyUnsyncedSummaryNotification(context: Context) =
        AlertNotificationHelper.cancelLegacyUnsyncedSummaryNotification(context)
}
