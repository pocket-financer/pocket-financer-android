package com.pocketfinancer.notifications

import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.pocketfinancer.pipeline.AlertSourcePreferences
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * Android [NotificationListenerService] that ingests financial alerts from monitored
 * payment, wallet, bank, neobank, and mail apps.
 *
 * Declared with `directBootAware="false"` so notifications are never delivered while
 * SQLCipher / Keystore credentials remain locked before first unlock. Drops
 * notifications matching [getPackageName] immediately to prevent self-feedback loops.
 */
class FinancialNotificationListenerService : NotificationListenerService() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface ListenerEntryPoint {
        fun monitoredAppsRepository(): MonitoredAppsRepository
        fun notificationIngestionBridge(): NotificationIngestionBridge
        fun notificationListenerHealth(): NotificationListenerHealth
        fun alertSourcePreferences(): AlertSourcePreferences
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onListenerConnected() {
        super.onListenerConnected()
        val entryPoint = resolveEntryPointOrNull() ?: return
        entryPoint.notificationListenerHealth().onConnected()
        entryPoint.notificationIngestionBridge().attachActiveNotificationsProvider {
            runCatching { activeNotifications }.getOrNull()
        }

        scope.launch {
            runCatching {
                entryPoint.monitoredAppsRepository().discoverAndSyncInstalledApps()
                val prefs = entryPoint.alertSourcePreferences()
                if (!prefs.hasRunInitialActiveNotificationHarvest()) {
                    entryPoint.notificationIngestionBridge().harvestActiveNotifications(
                        forceManualSyncOnly = false
                    )
                    prefs.markInitialActiveNotificationHarvestDone()
                }
            }.onFailure { error ->
                if (error is CancellationException) throw error
                Log.w(TAG, "Initial listener discovery/harvest failed", error)
            }
        }
    }

    override fun onListenerDisconnected() {
        resolveEntryPointOrNull()?.let { entryPoint ->
            entryPoint.notificationListenerHealth().onDisconnected()
            entryPoint.notificationIngestionBridge().attachActiveNotificationsProvider(null)
            entryPoint.notificationListenerHealth().ensureBoundIfPermitted()
        }
        super.onListenerDisconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (sbn.packageName == packageName) return
        val entryPoint = resolveEntryPointOrNull() ?: return
        entryPoint.notificationIngestionBridge().onNotificationPostedAsync(sbn)
    }

    private fun resolveEntryPointOrNull(): ListenerEntryPoint? = runCatching {
        EntryPointAccessors.fromApplication(applicationContext, ListenerEntryPoint::class.java)
    }.onFailure { error ->
        Log.w(TAG, "Unable to resolve NotificationListener EntryPoint", error)
    }.getOrNull()

    private companion object {
        const val TAG = "FinancialNotifListener"
    }
}
