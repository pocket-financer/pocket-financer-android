package com.pocketfinancer.pipeline

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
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
import java.util.Locale

/**
 * Generalized notification helper for multi-channel alert processing (App Notifications
 * & Bank SMS), Daily Sync prompts, and foreground Model Downloads.
 *
 * Enforces lock-screen financial privacy (`VISIBILITY_PRIVATE` + generic public
 * placeholder) and never displays currency amounts, counterparty names, or account
 * digits on system or lock-screen notifications.
 */
object AlertNotificationHelper {

    const val CHANNEL_ID = "sms_parsing_channel"
    const val DAILY_PROMPT_CHANNEL_ID = "sms_daily_prompt_channel"
    const val MODEL_DOWNLOAD_CHANNEL_ID = "slm_model_download_channel"
    const val DAILY_PROMPT_NOTIFICATION_ID = 20003
    const val MODEL_DOWNLOAD_NOTIFICATION_ID = 30001
    const val MODEL_DOWNLOAD_TERMINAL_NOTIFICATION_ID = 30002
    const val EXTRA_START_DAILY_SYNC = "com.pocketfinancer.EXTRA_START_DAILY_SYNC"
    private const val SUMMARY_NOTIFICATION_ID = 99999

    internal data class ChannelSpec(
        val id: String,
        val name: String,
        val description: String,
        val importance: Int
    )

    internal val requiredChannels: List<ChannelSpec> = listOf(
        ChannelSpec(
            id = CHANNEL_ID,
            name = "Alert Transaction Sync",
            description = "Displays stages of local transaction alert parsing and sync progress.",
            importance = NotificationManager.IMPORTANCE_LOW
        ),
        ChannelSpec(
            id = DAILY_PROMPT_CHANNEL_ID,
            name = "Daily Transaction Sync",
            description = "Daily reminder when recent financial alerts are ready to review locally.",
            importance = NotificationManager.IMPORTANCE_DEFAULT
        ),
        ChannelSpec(
            id = MODEL_DOWNLOAD_CHANNEL_ID,
            name = "On-Device AI Model Downloads",
            description = "Displays download progress, speed, and controls for local AI models.",
            importance = NotificationManager.IMPORTANCE_LOW
        )
    )

    /**
     * Idempotently ensures all notification channels exist, including
     * [CHANNEL_ID], [DAILY_PROMPT_CHANNEL_ID], and [MODEL_DOWNLOAD_CHANNEL_ID].
     */
    fun ensureChannels(context: Context) {
        val notificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        requiredChannels.forEach { spec ->
            val channel = NotificationChannel(spec.id, spec.name, spec.importance).apply {
                description = spec.description
                lockscreenVisibility = Notification.VISIBILITY_PRIVATE
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    fun createNotificationChannel(context: Context) = ensureChannels(context)

    fun createDailyPromptChannel(context: Context) {
        val spec = requiredChannels[1]
        val channel = NotificationChannel(spec.id, spec.name, spec.importance).apply {
            description = spec.description
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        val notificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.createNotificationChannel(channel)
    }

    fun createModelDownloadChannel(context: Context) {
        val spec = requiredChannels[2]
        val channel = NotificationChannel(spec.id, spec.name, spec.importance).apply {
            description = spec.description
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        }
        val notificationManager =
            context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        notificationManager.createNotificationChannel(channel)
    }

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

    private fun buildPublicLockScreenPlaceholder(
        context: Context,
        channelId: String,
        iconRes: Int,
        title: String = "Pocket Financer",
        text: String = "Local processing active"
    ): Notification = NotificationCompat.Builder(context, channelId)
        .setSmallIcon(iconRes)
        .setContentTitle(title)
        .setContentText(text)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .build()

    @SuppressLint("MissingPermission")
    private fun notifyIfPermitted(
        context: Context,
        notificationId: Int,
        notification: Notification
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
            // Permission may have been revoked between check and notify call.
        }
    }

    fun showSkippedNotification(context: Context, candidateKey: String) {
        ensureChannels(context)
        val notificationId = getNotificationId(candidateKey)
        val icon = android.R.drawable.stat_sys_warning
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(icon)
            .setContentTitle("Alert Skipped")
            .setContentText("This alert was not a supported transaction.")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                buildPublicLockScreenPlaceholder(context, CHANNEL_ID, icon, text = "Local alert processed")
            )
            .setContentIntent(getAppPendingIntent(context))

        notifyIfPermitted(context, notificationId, builder.build())
    }

    fun showProcessingNotification(
        context: Context,
        candidateKey: String,
        stageText: String
    ) {
        ensureChannels(context)
        val notificationId = getNotificationId(candidateKey)
        val icon = android.R.drawable.stat_notify_sync
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(icon)
            .setContentTitle("Processing Transaction Alert")
            .setContentText(stageText)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setAutoCancel(false)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                buildPublicLockScreenPlaceholder(context, CHANNEL_ID, icon, text = "Processing alert locally")
            )
            .setContentIntent(getAppPendingIntent(context))

        notifyIfPermitted(context, notificationId, builder.build())
    }

    fun showWaitingForModelNotification(
        context: Context,
        candidateKey: String
    ) {
        ensureChannels(context)
        val notificationId = getNotificationId(candidateKey)
        val icon = android.R.drawable.stat_notify_sync_noanim
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(icon)
            .setContentTitle("Transaction alert saved securely")
            .setContentText("Prepare the on-device model to process it. The alert will remain queued.")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(false)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                buildPublicLockScreenPlaceholder(context, CHANNEL_ID, icon, text = "Alert queued locally")
            )
            .setContentIntent(getAppPendingIntent(context))

        notifyIfPermitted(context, notificationId, builder.build())
    }

    fun showRetryNotification(
        context: Context,
        candidateKey: String
    ) {
        ensureChannels(context)
        val notificationId = getNotificationId(candidateKey)
        val icon = android.R.drawable.stat_notify_sync_noanim
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(icon)
            .setContentTitle("Transaction alert queued")
            .setContentText("Local processing paused. Pocket Financer will retry.")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(false)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                buildPublicLockScreenPlaceholder(context, CHANNEL_ID, icon, text = "Alert queued locally")
            )
            .setContentIntent(getAppPendingIntent(context))

        notifyIfPermitted(context, notificationId, builder.build())
    }

    fun showSuccessNotification(
        context: Context,
        candidateKey: String,
        newlyInserted: Boolean
    ) {
        ensureChannels(context)
        val notificationId = getNotificationId(candidateKey)
        val icon = android.R.drawable.stat_sys_download_done
        val title = if (newlyInserted) "Transaction saved locally" else "Transaction already saved"
        val text = if (newlyInserted) {
            "Saved a transaction locally."
        } else {
            "This alert was already committed; no duplicate was created."
        }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(icon)
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setOngoing(false)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                buildPublicLockScreenPlaceholder(context, CHANNEL_ID, icon, text = "Transaction saved locally")
            )
            .setContentIntent(getAppPendingIntent(context))

        notifyIfPermitted(context, notificationId, builder.build())
    }

    fun showFailureNotification(
        context: Context,
        candidateKey: String,
        reason: String
    ) {
        ensureChannels(context)
        val notificationId = getNotificationId(candidateKey)
        val icon = android.R.drawable.stat_notify_error
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(icon)
            .setContentTitle("Alert Sync Attention")
            .setContentText(reason)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setOngoing(false)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                buildPublicLockScreenPlaceholder(context, CHANNEL_ID, icon, text = "Open Pocket Financer to review")
            )
            .setContentIntent(getAppPendingIntent(context))

        notifyIfPermitted(context, notificationId, builder.build())
    }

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
        val icon = android.R.drawable.stat_notify_sync
        val bodyText =
            "$eligibleCount recent alert${if (eligibleCount == 1) "" else "s"} ready to review locally."
        val builder = NotificationCompat.Builder(context, DAILY_PROMPT_CHANNEL_ID)
            .setSmallIcon(icon)
            .setContentTitle("Daily transaction sync")
            .setContentText(bodyText)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setOngoing(false)
            .setAutoCancel(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                buildPublicLockScreenPlaceholder(
                    context,
                    DAILY_PROMPT_CHANNEL_ID,
                    icon,
                    title = "Daily transaction sync",
                    text = "Alerts ready to review locally"
                )
            )
            .setContentIntent(getDailySyncContentPendingIntent(context))
            .addAction(
                android.R.drawable.stat_notify_sync,
                "Sync Now",
                syncNowPendingIntent
            )

        notifyIfPermitted(context, DAILY_PROMPT_NOTIFICATION_ID, builder.build())
    }

    fun cancelDailySyncPromptNotification(context: Context) {
        try {
            NotificationManagerCompat.from(context).cancel(DAILY_PROMPT_NOTIFICATION_ID)
        } catch (_: Exception) {
            // Notification cleanup must not throw into callers.
        }
    }

    fun cancelLegacyUnsyncedSummaryNotification(context: Context) {
        try {
            NotificationManagerCompat.from(context).cancel(SUMMARY_NOTIFICATION_ID)
        } catch (_: Exception) {
            // Silently fail
        }
    }

    fun buildModelDownloadProgressNotification(
        context: Context,
        modelName: String,
        progressPercent: Int,
        downloadedMb: Float,
        totalMb: Float,
        speedMbps: Float,
        etaSeconds: Long,
        cancelPendingIntent: PendingIntent?
    ): Notification {
        createModelDownloadChannel(context)
        val detail = if (totalMb > 0f) {
            val etaPart = if (etaSeconds > 0L) " · ${formatEta(etaSeconds)} left" else ""
            val speedPart = if (speedMbps > 0f) {
                " · %s MB/s".format(Locale.US, String.format(Locale.US, "%.1f", speedMbps))
            } else {
                ""
            }
            "%d%% (%.0f / %.0f MB)%s%s".format(
                Locale.US,
                progressPercent,
                downloadedMb,
                totalMb,
                speedPart,
                etaPart
            )
        } else {
            "Preparing download…"
        }
        val icon = android.R.drawable.stat_sys_download
        val builder = NotificationCompat.Builder(context, MODEL_DOWNLOAD_CHANNEL_ID)
            .setSmallIcon(icon)
            .setContentTitle("Downloading $modelName")
            .setContentText(detail)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setAutoCancel(false)
            .setOnlyAlertOnce(true)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setPublicVersion(
                buildPublicLockScreenPlaceholder(
                    context = context,
                    channelId = MODEL_DOWNLOAD_CHANNEL_ID,
                    iconRes = icon,
                    title = "Pocket Financer",
                    text = "Downloading local language model"
                )
            )
            .setProgress(100, progressPercent.coerceIn(0, 100), totalMb <= 0f)
            .setContentIntent(getAppPendingIntent(context))

        if (cancelPendingIntent != null) {
            builder.addAction(
                android.R.drawable.ic_menu_close_clear_cancel,
                "Cancel",
                cancelPendingIntent
            )
        }
        return builder.build()
    }

    fun showModelDownloadTerminalNotification(
        context: Context,
        title: String,
        text: String,
        isError: Boolean = false
    ) {
        createModelDownloadChannel(context)
        val notification = NotificationCompat.Builder(context, MODEL_DOWNLOAD_CHANNEL_ID)
            .setSmallIcon(
                if (isError) android.R.drawable.stat_notify_error
                else android.R.drawable.stat_sys_download_done
            )
            .setContentTitle(title)
            .setContentText(text)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(false)
            .setAutoCancel(true)
            .setContentIntent(getAppPendingIntent(context))
            .build()
        notifyIfPermitted(context, MODEL_DOWNLOAD_TERMINAL_NOTIFICATION_ID, notification)
    }

    private fun formatEta(seconds: Long): String = when {
        seconds < 60L -> "${seconds}s"
        seconds < 3600L -> "${seconds / 60}m ${seconds % 60}s"
        else -> "${seconds / 3600}h ${(seconds % 3600) / 60}m"
    }
}
