package com.pocketfinancer.notifications

import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class NotificationListenerStatus(
    val permissionGranted: Boolean,
    val connected: Boolean,
    val reboundRequested: Boolean = false
)

/**
 * Tracks live connection state of [FinancialNotificationListenerService], checks
 * [Settings.Secure] `enabled_notification_listeners`, and triggers OEM-safe
 * [NotificationListenerService.requestRebind] when permission is granted but Android
 * unbound the listener after an update, reboot, or aggressive background kill.
 */
@Singleton
class NotificationListenerHealth @Inject constructor(
    @ApplicationContext private val context: Context
) {
    private val _connected = MutableStateFlow(false)
    val connected: StateFlow<Boolean> = _connected.asStateFlow()

    fun onConnected() {
        _connected.value = true
    }

    fun onDisconnected() {
        _connected.value = false
    }

    fun isPermissionGranted(): Boolean = isPermissionGranted(context)

    fun currentStatus(): NotificationListenerStatus {
        val granted = isPermissionGranted(context)
        val isBound = _connected.value
        return NotificationListenerStatus(
            permissionGranted = granted,
            connected = isBound
        )
    }

    fun ensureBoundIfPermitted(): NotificationListenerStatus {
        val granted = isPermissionGranted(context)
        if (!granted) {
            _connected.value = false
            return NotificationListenerStatus(permissionGranted = false, connected = false)
        }
        val isBound = _connected.value
        val reboundRequested = if (!isBound) {
            requestRebind(context)
        } else {
            false
        }
        return NotificationListenerStatus(
            permissionGranted = true,
            connected = isBound,
            reboundRequested = reboundRequested
        )
    }

    companion object {
        private const val TAG = "NotificationHealth"

        fun componentName(context: Context): ComponentName =
            ComponentName(context.applicationContext, FinancialNotificationListenerService::class.java)

        fun isPermissionGranted(context: Context): Boolean {
            val enabledListeners = runCatching {
                Settings.Secure.getString(
                    context.contentResolver,
                    "enabled_notification_listeners"
                )
            }.getOrNull().orEmpty()
            if (enabledListeners.isBlank()) return false
            val target = componentName(context)
            val flattenedFull = target.flattenToString()
            val flattenedShort = target.flattenToShortString()
            return enabledListeners.split(':').any { entry ->
                val trimmed = entry.trim()
                trimmed == flattenedFull || trimmed == flattenedShort
            }
        }

        fun requestRebindIfGranted(context: Context): Boolean {
            if (!isPermissionGranted(context)) return false
            return requestRebind(context)
        }

        internal fun requestRebind(context: Context): Boolean = runCatching {
            NotificationListenerService.requestRebind(componentName(context))
            true
        }.onFailure { error ->
            Log.w(TAG, "requestRebind failed", error)
        }.getOrDefault(false)
    }
}
