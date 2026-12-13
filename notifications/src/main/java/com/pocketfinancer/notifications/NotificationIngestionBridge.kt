package com.pocketfinancer.notifications

import android.content.Context
import android.service.notification.StatusBarNotification
import com.pocketfinancer.data.model.SmsCandidateOrigin
import com.pocketfinancer.data.model.SmsSourceIdentity
import com.pocketfinancer.data.repository.SmsIngestionRepository
import com.pocketfinancer.pipeline.AlertNotificationScheduler
import com.pocketfinancer.pipeline.AlertSourcePreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import java.lang.ref.WeakReference
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Receives extracted status-bar notifications from [FinancialNotificationListenerService],
 * enforces the [AlertSourcePreferences] local erase fence, allowlist checks, in-place
 * update debounce, and Android 15/16 sensitive redaction counters, and hands valid
 * candidates off to [AlertNotificationScheduler].
 *
 * Also supports on-demand harvesting of currently active status-bar notifications
 * when the listener first connects and whenever the user runs manual Sync while
 * Bank SMS is off.
 */
@Singleton
class NotificationIngestionBridge @Inject constructor(
    @ApplicationContext private val context: Context,
    private val monitoredAppsRepository: MonitoredAppsRepository,
    private val alertSourcePreferences: AlertSourcePreferences,
    private val updateDebouncer: NotificationUpdateDebouncer,
    private val alertNotificationScheduler: AlertNotificationScheduler
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var activeNotificationsProvider: WeakReference<(() -> Array<StatusBarNotification>?)>? = null

    fun attachActiveNotificationsProvider(provider: (() -> Array<StatusBarNotification>?)?) {
        activeNotificationsProvider = provider?.let(::WeakReference)
    }

    fun onNotificationPostedAsync(sbn: StatusBarNotification) {
        val packageName = sbn.packageName.orEmpty()
        if (packageName.isBlank() || packageName == context.packageName) return
        if (!alertSourcePreferences.appNotificationsEnabled.value) return
        if (alertSourcePreferences.isEraseInProgress()) return

        val deletionEpochAtStart = alertSourcePreferences.currentDeletionEpoch()
        scope.launch {
            runCatching {
                processStatusBarNotification(
                    sbn = sbn,
                    deletionEpochAtStart = deletionEpochAtStart,
                    forceManualSyncOnly = false
                )
            }.onFailure { error ->
                if (error is CancellationException) throw error
            }
        }
    }

    suspend fun harvestActiveNotifications(forceManualSyncOnly: Boolean = true): Int {
        if (!alertSourcePreferences.appNotificationsEnabled.value ||
            alertSourcePreferences.isEraseInProgress()
        ) {
            return 0
        }
        val provider = activeNotificationsProvider?.get() ?: return 0
        val active = runCatching { provider.invoke() }.getOrNull() ?: return 0
        val deletionEpochAtStart = alertSourcePreferences.currentDeletionEpoch()
        var ingestedCount = 0
        for (sbn in active) {
            if (alertSourcePreferences.isEraseInProgress() ||
                alertSourcePreferences.currentDeletionEpoch() != deletionEpochAtStart
            ) {
                break
            }
            val outcome = processStatusBarNotification(
                sbn = sbn,
                deletionEpochAtStart = deletionEpochAtStart,
                forceManualSyncOnly = forceManualSyncOnly
            )
            if (outcome is AlertNotificationScheduler.ScheduleOutcome.DeferredUntilSync ||
                outcome is AlertNotificationScheduler.ScheduleOutcome.ScheduledInstant
            ) {
                ingestedCount += 1
            }
        }
        return ingestedCount
    }

    internal suspend fun processStatusBarNotification(
        sbn: StatusBarNotification,
        deletionEpochAtStart: Long,
        forceManualSyncOnly: Boolean
    ): AlertNotificationScheduler.ScheduleOutcome {
        val packageName = sbn.packageName.orEmpty()
        if (packageName.isBlank() || packageName == context.packageName) {
            return AlertNotificationScheduler.ScheduleOutcome.Ignored
        }
        if (!alertSourcePreferences.appNotificationsEnabled.value ||
            alertSourcePreferences.isEraseInProgress() ||
            alertSourcePreferences.currentDeletionEpoch() != deletionEpochAtStart
        ) {
            return AlertNotificationScheduler.ScheduleOutcome.Ignored
        }

        val monitoredEntry = monitoredAppsRepository.getEntry(packageName)
        if (monitoredEntry == null || !monitoredEntry.enabled) {
            return AlertNotificationScheduler.ScheduleOutcome.Ignored
        }

        return when (
            val extracted = NotificationPayloadExtractor.extractFromStatusBarNotification(
                sbn = sbn,
                selfPackageName = context.packageName,
                appDisplayName = monitoredEntry.displayName,
                appCategory = monitoredEntry.category
            )
        ) {
            is NotificationPayloadExtractor.Outcome.Dropped ->
                AlertNotificationScheduler.ScheduleOutcome.Ignored

            is NotificationPayloadExtractor.Outcome.SensitiveRedacted -> {
                alertSourcePreferences.incrementSensitiveRedactionCount()
                AlertNotificationScheduler.ScheduleOutcome.Ignored
            }

            is NotificationPayloadExtractor.Outcome.Extracted ->
                processExtractedPayload(
                    extracted = extracted,
                    deletionEpochAtStart = deletionEpochAtStart,
                    forceManualSyncOnly = forceManualSyncOnly
                )
        }
    }

    internal suspend fun processExtractedPayload(
        extracted: NotificationPayloadExtractor.Outcome.Extracted,
        deletionEpochAtStart: Long,
        forceManualSyncOnly: Boolean
    ): AlertNotificationScheduler.ScheduleOutcome {
        if (!updateDebouncer.shouldAdmit(
                packageName = extracted.packageName,
                notificationKey = extracted.notificationKey,
                contentHash = extracted.contentHash
            )
        ) {
            return AlertNotificationScheduler.ScheduleOutcome.Ignored
        }

        val sourceIdentity = SmsSourceIdentity.androidNotification(
            packageName = extracted.packageName,
            notificationKey = extracted.notificationKey,
            canonicalBody = extracted.canonicalText,
            sourceTimestamp = extracted.postTime,
            channel = extracted.sourceChannel
        )

        val candidate = SmsIngestionRepository.NewCandidate(
            sourceIdentity = sourceIdentity,
            sender = extracted.appDisplayName,
            rawMessage = extracted.canonicalText,
            date = extracted.postTime,
            sourceTimestamp = extracted.postTime,
            messageType = 1,
            origin = SmsCandidateOrigin.MANUAL,
            sourceChannel = extracted.sourceChannel,
            sourceAppPackage = extracted.packageName,
            sourceAppDisplayName = extracted.appDisplayName,
            sourceTitle = extracted.title
        )

        return alertNotificationScheduler.ingestNotificationCandidate(
            candidate = candidate,
            deletionEpochAtStart = deletionEpochAtStart,
            forceManualSyncOnly = forceManualSyncOnly
        )
    }
}
