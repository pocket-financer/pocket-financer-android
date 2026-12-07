package com.pocketfinancer.pipeline

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Mutually exclusive processing modes for newly received SMS alerts.
 *
 * - [MANUAL]: alerts wait quietly until the user triggers Sync on Home.
 * - [DAILY_PROMPT]: alerts wait for a single scheduled daily prompt notification
 *   with a "Sync Now" action when eligible recent messages exist.
 * - [INSTANT]: each incoming alert is admitted immediately for background processing.
 */
enum class SmsProcessingMode(
    val storageValue: String,
    val label: String
) {
    MANUAL(storageValue = "manual", label = "Manual"),
    DAILY_PROMPT(storageValue = "daily_prompt", label = "Daily"),
    INSTANT(storageValue = "instant", label = "Instant");

    companion object {
        fun fromStorageValue(value: String?): SmsProcessingMode? =
            entries.firstOrNull { it.storageValue == value }
    }
}

/**
 * Local wall-clock time for [SmsProcessingMode.DAILY_PROMPT].
 */
data class DailySyncSchedule(
    val hour: Int = DEFAULT_HOUR,
    val minute: Int = DEFAULT_MINUTE
) {
    init {
        require(hour in 0..23) { "Daily sync hour must be in 0..23, was $hour" }
        require(minute in 0..59) { "Daily sync minute must be in 0..59, was $minute" }
    }

    companion object {
        const val DEFAULT_HOUR = 21
        const val DEFAULT_MINUTE = 0
    }
}

/**
 * The single persisted owner of how newly received SMS alerts are processed.
 *
 * This class owns preference persistence, observation, and the process-wide
 * consistency boundary shared by intake and WorkManager claims.
 * [AutomaticSmsOperationGate] ensures only one automatic candidate can reach
 * this claim boundary at a time. Leaving [SmsProcessingMode.INSTANT] therefore
 * prevents new instant admission, discards pending automatic work, and lets a
 * claimed operation finish; manual scans remain available.
 */
@Singleton
class AutomaticProcessingPreferences @Inject constructor(
    @ApplicationContext context: Context
) {
    private val preferences =
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    private val _mode = MutableStateFlow(loadInitialMode())
    val mode: StateFlow<SmsProcessingMode> = _mode.asStateFlow()

    private val _dailySchedule = MutableStateFlow(loadInitialSchedule())
    val dailySchedule: StateFlow<DailySyncSchedule> = _dailySchedule.asStateFlow()

    private val _enabled = MutableStateFlow(_mode.value == SmsProcessingMode.INSTANT)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val consistencyBoundary = Mutex()

    /**
     * Serializes automatic admission/claim against preference changes.
     *
     * Callers must keep the complete durable admission or claim inside [block].
     * Once a claim returns from this boundary it owns an ON snapshot and later
     * disabling cannot cancel that operation.
     */
    suspend fun <T> withConsistencyBoundary(
        block: suspend (enabled: Boolean) -> T
    ): T = consistencyBoundary.withLock {
        block(_enabled.value)
    }

    /**
     * Atomically transitions between mutually exclusive [SmsProcessingMode] values
     * under [consistencyBoundary].
     *
     * - Leaving [SmsProcessingMode.INSTANT] persists [target] first (closing
     *   instant intake immediately) and then runs [cleanupPendingAutomatic].
     * - Entering [SmsProcessingMode.INSTANT] runs [cleanupPendingAutomatic]
     *   first and then persists [SmsProcessingMode.INSTANT].
     */
    suspend fun setMode(
        target: SmsProcessingMode,
        cleanupPendingAutomatic: suspend () -> Int
    ): Int = withContext(NonCancellable) {
        consistencyBoundary.withLock {
            when (target) {
                SmsProcessingMode.INSTANT -> {
                    val removed = cleanupPendingAutomatic()
                    persistModeLocked(SmsProcessingMode.INSTANT)
                    removed
                }
                SmsProcessingMode.MANUAL,
                SmsProcessingMode.DAILY_PROMPT -> {
                    val leavingInstant = _mode.value == SmsProcessingMode.INSTANT
                    persistModeLocked(target)
                    if (leavingInstant) {
                        cleanupPendingAutomatic()
                    } else {
                        0
                    }
                }
            }
        }
    }

    /**
     * Persists the local time used by [SmsProcessingMode.DAILY_PROMPT].
     */
    suspend fun setDailySchedule(schedule: DailySyncSchedule) =
        withContext(NonCancellable) {
            consistencyBoundary.withLock {
                check(
                    preferences.edit()
                        .putInt(KEY_DAILY_PROMPT_HOUR, schedule.hour)
                        .putInt(KEY_DAILY_PROMPT_MINUTE, schedule.minute)
                        .commit()
                ) {
                    "Could not persist the daily sync schedule preference."
                }
                _dailySchedule.value = schedule
            }
        }

    /**
     * Persists OFF ([SmsProcessingMode.MANUAL]) and removes pending evidence
     * while holding the same boundary used by scheduler admission and worker claim.
     *
     * The cleanup is non-cancellable once requested. If it fails, OFF remains
     * durable and callers may retry cleanup before enabling again.
     */
    suspend fun disableAndCleanupPending(
        cleanup: suspend () -> Int
    ): Int = withContext(NonCancellable) {
        consistencyBoundary.withLock {
            persistModeLocked(SmsProcessingMode.MANUAL)
            cleanup()
        }
    }

    /**
     * Retries pending cleanup while still OFF, then reopens instant intake atomically.
     */
    suspend fun enableAfterCleanupPending(
        cleanup: suspend () -> Int
    ): Int = setMode(
        target = SmsProcessingMode.INSTANT,
        cleanupPendingAutomatic = cleanup
    )

    /**
     * Resets SMS processing mode and daily prompt schedule back to defaults
     * ([DEFAULT_MODE] and [DEFAULT_DAILY_SCHEDULE]) under [consistencyBoundary],
     * clearing the persisted preference keys.
     */
    suspend fun resetToDefaults() = withContext(NonCancellable) {
        consistencyBoundary.withLock {
            check(
                preferences.edit()
                    .remove(KEY_PROCESSING_MODE)
                    .remove(KEY_ENABLED)
                    .remove(KEY_DAILY_PROMPT_HOUR)
                    .remove(KEY_DAILY_PROMPT_MINUTE)
                    .commit()
            ) {
                "Could not reset automatic-processing preferences."
            }
            _mode.value = DEFAULT_MODE
            _enabled.value = DEFAULT_MODE == SmsProcessingMode.INSTANT
            _dailySchedule.value = DEFAULT_DAILY_SCHEDULE
        }
    }

    private fun loadInitialMode(): SmsProcessingMode {
        val persistedMode = SmsProcessingMode.fromStorageValue(
            preferences.getString(KEY_PROCESSING_MODE, null)
        )
        if (persistedMode != null) {
            return persistedMode
        }
        return if (preferences.getBoolean(KEY_ENABLED, DEFAULT_ENABLED)) {
            SmsProcessingMode.INSTANT
        } else {
            DEFAULT_MODE
        }
    }

    private fun loadInitialSchedule(): DailySyncSchedule {
        val hour = preferences
            .getInt(KEY_DAILY_PROMPT_HOUR, DEFAULT_DAILY_SCHEDULE.hour)
            .coerceIn(0, 23)
        val minute = preferences
            .getInt(KEY_DAILY_PROMPT_MINUTE, DEFAULT_DAILY_SCHEDULE.minute)
            .coerceIn(0, 59)
        return DailySyncSchedule(hour = hour, minute = minute)
    }

    private fun persistModeLocked(mode: SmsProcessingMode) {
        val instantEnabled = mode == SmsProcessingMode.INSTANT
        check(
            preferences.edit()
                .putString(KEY_PROCESSING_MODE, mode.storageValue)
                .putBoolean(KEY_ENABLED, instantEnabled)
                .commit()
        ) {
            "Could not persist the automatic-processing preference."
        }
        _mode.value = mode
        _enabled.value = instantEnabled
    }

    companion object {
        const val PREFERENCES_NAME = ".app_settings"
        const val KEY_ENABLED = "process_incoming_sms"
        const val DEFAULT_ENABLED = false
        const val KEY_PROCESSING_MODE = "sms_processing_mode"
        const val KEY_DAILY_PROMPT_HOUR = "daily_sync_prompt_hour"
        const val KEY_DAILY_PROMPT_MINUTE = "daily_sync_prompt_minute"
        val DEFAULT_MODE = SmsProcessingMode.MANUAL
        val DEFAULT_DAILY_SCHEDULE = DailySyncSchedule(
            hour = DailySyncSchedule.DEFAULT_HOUR,
            minute = DailySyncSchedule.DEFAULT_MINUTE
        )
    }
}
