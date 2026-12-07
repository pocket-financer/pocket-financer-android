package com.pocketfinancer.pipeline

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

object SmsNotificationHelper {

    const val CHANNEL_ID = "sms_parsing_channel"
    const val DAILY_PROMPT_CHANNEL_ID = "sms_daily_prompt_channel"
    const val DAILY_PROMPT_NOTIFICATION_ID = 20003
    const val EXTRA_START_DAILY_SYNC = "com.pocketfinancer.EXTRA_START_DAILY_SYNC"
    private const val SUMMARY_NOTIFICATION_ID = 99999

    /**
     * Idempotently ensures all notification channels exist, including
     * [CHANNEL_ID] and [DAILY_PROMPT_CHANNEL_ID].
     */
    fun ensureChannels(context: Context) {
        createNotificationChannel(context)
    }

    internal data class ChannelSpec(
        val id: String,
        val name: String,
        val description: String,
        val importance: Int
    )

    internal val requiredChannels: List<ChannelSpec> = listOf(
        ChannelSpec(
            id = CHANNEL_ID,
            name = "SMS Transaction Sync",
            description = "Displays stages of local transaction SMS parsing and sync alerts.",
            importance = NotificationManager.IMPORTANCE_LOW
        ),
        ChannelSpec(
            id = DAILY_PROMPT_CHANNEL_ID,
            name = "Daily Transaction Sync",
            description = "Daily reminder when recent SMS alerts are ready to review locally.",
            importance = NotificationManager.IMPORTANCE_DEFAULT
        )
    )

    /**
     * Create the notification channels required for posting notifications on API 26+.
     */
    fun createNotificationChannel(context: Context) {
        val spec = requiredChannels[0]
        val channel = NotificationChannel(spec.id, spec.name, spec.importance).apply {
            description = spec.description
        }
        val notificationManager: NotificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.createNotificationChannel(channel)
        createDailyPromptChannel(context)
    }

    /**
     * Create the notification channel for scheduled daily transaction sync prompts.
     */
    fun createDailyPromptChannel(context: Context) {
        val spec = requiredChannels[1]
        val channel = NotificationChannel(spec.id, spec.name, spec.importance).apply {
            description = spec.description
        }
        val notificationManager: NotificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.createNotificationChannel(channel)
    }

    /**
     * Get a stable notification ID for one durable ingestion candidate.
     *
     * The opaque key includes connector provenance and the authoritative
     * provider message ID when available. Sender + timestamp is not sufficient:
     * legitimate provider rows may share both values.
     */
    fun getNotificationId(candidateKey: String): Int = candidateKey.hashCode()

    private fun getAppPendingIntent(context: Context): PendingIntent {
        val intent = context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        } ?: Intent()
        
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    internal fun createDailySyncContentIntent(context: Context): Intent =
        (context.packageManager.getLaunchIntentForPackage(context.packageName)?.apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        } ?: Intent()).apply {
            putExtra(EXTRA_START_DAILY_SYNC, true)
        }

    private fun getDailySyncContentPendingIntent(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context,
            DAILY_PROMPT_NOTIFICATION_ID,
            createDailySyncContentIntent(context),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    @SuppressLint("MissingPermission")
    private fun notifyIfPermitted(
        context: Context,
        notificationId: Int,
        notification: android.app.Notification
    ) {
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val notificationManager = NotificationManagerCompat.from(context)
        if (!notificationManager.areNotificationsEnabled()) {
            return
        }

        try {
            notificationManager.notify(notificationId, notification)
        } catch (_: SecurityException) {
            // Permission may have been revoked between the check and notify call.
        }
    }

    /**
     * Post a notification indicating that an SMS has been skipped because it is non-transactional.
     */
    fun showSkippedNotification(context: Context, candidateKey: String) {
        createNotificationChannel(context)
        val notificationId = getNotificationId(candidateKey)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_warning) // fallback built-in icon
            .setContentTitle("SMS Skipped")
            .setContentText("This alert was not a supported transaction.")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .setContentIntent(getAppPendingIntent(context))

        notifyIfPermitted(context, notificationId, builder.build())
    }

    /**
     * Post/update an ongoing notification representing a stage of processing.
     */
    fun showProcessingNotification(
        context: Context,
        candidateKey: String,
        stageText: String
    ) {
        createNotificationChannel(context)
        val notificationId = getNotificationId(candidateKey)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Processing Transaction SMS")
            .setContentText(stageText)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true) // Cannot be swiped away
            .setAutoCancel(false)
            .setContentIntent(getAppPendingIntent(context))

        notifyIfPermitted(context, notificationId, builder.build())
    }

    /**
     * Replace an in-progress notification with a truthful prerequisite state.
     */
    fun showWaitingForModelNotification(
        context: Context,
        candidateKey: String
    ) {
        createNotificationChannel(context)
        val notificationId = getNotificationId(candidateKey)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle("Transaction alert saved securely")
            .setContentText(
                "Prepare the on-device model to process it. The alert will remain queued."
            )
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(false)
            .setAutoCancel(true)
            .setContentIntent(getAppPendingIntent(context))

        notifyIfPermitted(context, notificationId, builder.build())
    }

    /**
     * Replace an in-progress notification when a recoverable local error occurs.
     */
    fun showRetryNotification(
        context: Context,
        candidateKey: String
    ) {
        createNotificationChannel(context)
        val notificationId = getNotificationId(candidateKey)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle("Transaction alert queued")
            .setContentText("Local processing paused. Pocket Financer will retry.")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(false)
            .setAutoCancel(true)
            .setContentIntent(getAppPendingIntent(context))

        notifyIfPermitted(context, notificationId, builder.build())
    }

    /** Replace the in-progress notification after coordinator-owned persistence. */
    fun showSuccessNotification(
        context: Context,
        candidateKey: String,
        newlyInserted: Boolean
    ) {
        createNotificationChannel(context)
        val notificationId = getNotificationId(candidateKey)
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(
                if (newlyInserted) "Transaction saved locally" else "Transaction already saved"
            )
            .setContentText(
                if (newlyInserted) {
                    "Saved a transaction from this SMS."
                } else {
                    "This SMS was already committed; no duplicate was created."
                }
            )
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setOngoing(false)
            .setAutoCancel(true)
            .setContentIntent(getAppPendingIntent(context))

        notifyIfPermitted(context, notificationId, builder.build())
    }

    /**
     * Post a notification indicating processing failed.
     */
    fun showFailureNotification(
        context: Context,
        candidateKey: String,
        reason: String
    ) {
        createNotificationChannel(context)
        val notificationId = getNotificationId(candidateKey)

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("SMS Sync Failed")
            .setContentText(reason)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setOngoing(false) // Can be swiped away
            .setAutoCancel(true)
            .setContentIntent(getAppPendingIntent(context))

        notifyIfPermitted(context, notificationId, builder.build())
    }

    /**
     * Clear a processing notification when this worker no longer owns work.
     */
    fun cancelCandidateNotification(
        context: Context,
        candidateKey: String
    ) {
        try {
            NotificationManagerCompat.from(context).cancel(
                getNotificationId(candidateKey)
            )
        } catch (_: Exception) {
            // Notification cleanup must not change durable work settlement.
        }
    }

    /**
     * Post a privacy-safe, count-only daily sync prompt notification with a
     * "Sync Now" action button. Stays silent and clears any stale prompt when
     * [eligibleCount] is zero or negative.
     */
    fun showDailySyncPromptNotification(
        context: Context,
        eligibleCount: Int,
        syncNowPendingIntent: PendingIntent
    ) {
        if (eligibleCount <= 0) {
            cancelDailySyncPromptNotification(context)
            return
        }
        createDailyPromptChannel(context)
        val bodyText =
            "$eligibleCount recent message${if (eligibleCount == 1) "" else "s"} ready to review locally."
        val builder = NotificationCompat.Builder(context, DAILY_PROMPT_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle("Daily transaction sync")
            .setContentText(bodyText)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setOngoing(false)
            .setAutoCancel(true)
            .setContentIntent(getDailySyncContentPendingIntent(context))
            .addAction(
                android.R.drawable.stat_notify_sync,
                "Sync Now",
                syncNowPendingIntent
            )

        notifyIfPermitted(context, DAILY_PROMPT_NOTIFICATION_ID, builder.build())
    }

    /**
     * Cancel any active daily sync prompt notification.
     */
    fun cancelDailySyncPromptNotification(context: Context) {
        try {
            NotificationManagerCompat.from(context).cancel(DAILY_PROMPT_NOTIFICATION_ID)
        } catch (_: Exception) {
            // Notification cleanup must not throw into callers.
        }
    }

    /**
     * Removes the legacy heuristic backlog summary. Current automatic work
     * reports only the candidate it actually processed.
     */
    fun cancelLegacyUnsyncedSummaryNotification(context: Context) {
        try {
            val notificationManager = NotificationManagerCompat.from(context)
            notificationManager.cancel(SUMMARY_NOTIFICATION_ID)
        } catch (e: Exception) {
            // Silently fail
        }
    }
}
