package com.pocketfinancer.notifications

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Requests OS rebind of [FinancialNotificationListenerService] after an APK update
 * so users do not need to toggle Notification Access off and back on.
 */
class NotificationListenerPackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            NotificationListenerHealth.requestRebindIfGranted(context)
        }
    }
}
