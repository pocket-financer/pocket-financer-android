package com.stillcent.sms

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SmsRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val smsReader: SmsReader
) {
    fun hasPermissions(): Boolean {
        val readGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.READ_SMS
        ) == PackageManager.PERMISSION_GRANTED

        val receiveGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.RECEIVE_SMS
        ) == PackageManager.PERMISSION_GRANTED

        return readGranted && receiveGranted
    }

    /**
     * Fetch SMS history from the last N days.
     */
    fun fetchHistory(
        daysBack: Int,
        limit: Int = 500,
        maxDate: Long = System.currentTimeMillis()
    ): List<SmsReader.SmsMessage> {
        require(daysBack > 0) { "History window must be positive" }
        require(limit > 0) { "History query limit must be positive" }
        val minDate = (
            maxDate - TimeUnit.DAYS.toMillis(daysBack.toLong())
        ).coerceAtLeast(0L)
        return smsReader.fetchInbox(
            SmsReader.SmsFilter(
                minDate = minDate,
                maxDate = maxDate,
                limit = limit
            )
        )
    }

    fun hasAnyInboxMessage(maxDate: Long = System.currentTimeMillis()): Boolean =
        smsReader.hasAnyInboxMessage(maxDate)

    /**
     * Poll inbox periodically for new SMS (fallback when RECEIVE_SMS is denied).
     * Emits any SMS newer than the last seen timestamp.
     */
    fun pollInbox(intervalMs: Long = 30_000): Flow<List<SmsReader.SmsMessage>> = flow {
        var lastSeen = System.currentTimeMillis()
        while (true) {
            val messages = smsReader.fetchInbox(
                SmsReader.SmsFilter(minDate = lastSeen + 1, limit = 50)
            )
            if (messages.isNotEmpty()) {
                lastSeen = messages.maxOf { it.date }
                emit(messages)
            }
            kotlinx.coroutines.delay(intervalMs)
        }
    }
}

/**
 * Interface to schedule processing of a transaction SMS.
 * Decoupled from the worker implementation to avoid circular module dependencies.
 */
interface SmsWorkScheduler {
    suspend fun scheduleSmsParsing(message: SmsReader.SmsMessage): SmsScheduleResult

    /**
     * Restores the encrypted candidate -> WorkManager handoff after process
     * death. Implementations must enqueue by opaque key only.
     */
    suspend fun reconcilePendingAutomaticWork()

    suspend fun scheduleSmsParsing(
        address: String,
        body: String,
        date: Long
    ): SmsScheduleResult = scheduleSmsParsing(
        SmsReader.SmsMessage(
            address = address,
            body = body,
            date = date,
            type = 1
        )
    )
}

enum class SmsScheduleResult {
    SCHEDULED,
    ALREADY_SAVED,
    AUTOMATIC_DISABLED,
    ADMISSION_PAUSED
}

