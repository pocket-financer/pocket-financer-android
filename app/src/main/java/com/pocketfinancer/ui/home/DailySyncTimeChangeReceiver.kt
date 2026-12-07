package com.pocketfinancer.ui.home

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent

/**
 * Reconciles the scheduled daily sync prompt whenever the system clock or
 * timezone changes so the next fire delay stays accurate.
 */
class DailySyncTimeChangeReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface DailySyncTimeChangeReceiverEntryPoint {
        fun dailySyncPromptScheduler(): DailySyncPromptScheduler
    }

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_TIME_CHANGED && action != Intent.ACTION_TIMEZONE_CHANGED) {
            return
        }
        try {
            val entryPoint = EntryPointAccessors.fromApplication(
                context.applicationContext,
                DailySyncTimeChangeReceiverEntryPoint::class.java
            )
            entryPoint.dailySyncPromptScheduler().reconcileSchedule(forceReplace = true)
        } catch (error: Exception) {
            Log.e(TAG, "Could not reconcile daily sync schedule after clock/timezone change", error)
        }
    }

    private companion object {
        const val TAG = "DailySyncTimeChangeReceiver"
    }
}
