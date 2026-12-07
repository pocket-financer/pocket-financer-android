package com.pocketfinancer.pipeline

import android.content.Context
import android.content.SharedPreferences
import com.pocketfinancer.data.model.QueuedSmsCandidate
import com.pocketfinancer.data.model.SmsCandidateOrigin
import com.pocketfinancer.data.model.SmsSourceIdentity
import com.pocketfinancer.data.repository.SmsIngestionRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class AutomaticProcessingPreferencesTest {

    @Test
    fun `fresh and legacy-unset preferences default off and manual`() =
        runTest {
            val fixture = Fixture()

            assertFalse(fixture.preferences.enabled.value)
            assertEquals(SmsProcessingMode.MANUAL, fixture.preferences.mode.value)
            assertEquals(DailySyncSchedule(21, 0), fixture.preferences.dailySchedule.value)
            val recreated = fixture.recreate()
            assertFalse(recreated.enabled.value)
            assertEquals(SmsProcessingMode.MANUAL, recreated.mode.value)
            assertEquals(DailySyncSchedule(21, 0), recreated.dailySchedule.value)
        }

    @Test
    fun `legacy enabled preference migrates seamlessly to instant or manual`() =
        runTest {
            val enabledFixture = Fixture(storedValue = true)
            assertEquals(SmsProcessingMode.INSTANT, enabledFixture.preferences.mode.value)
            assertTrue(enabledFixture.preferences.enabled.value)

            val disabledFixture = Fixture(storedValue = false)
            assertEquals(SmsProcessingMode.MANUAL, disabledFixture.preferences.mode.value)
            assertFalse(disabledFixture.preferences.enabled.value)
        }

    @Test
    fun `three mode transitions persist across recreation and keep legacy flag synchronized`() =
        runTest {
            val fixture = Fixture()
            val preferences = fixture.preferences
            var cleanupCalls = 0

            preferences.setMode(SmsProcessingMode.DAILY_PROMPT) {
                cleanupCalls += 1
                0
            }
            assertEquals(SmsProcessingMode.DAILY_PROMPT, preferences.mode.value)
            assertFalse(preferences.enabled.value)
            assertEquals(0, cleanupCalls)
            assertEquals(SmsProcessingMode.DAILY_PROMPT, fixture.recreate().mode.value)
            assertFalse(fixture.recreate().enabled.value)

            preferences.setMode(SmsProcessingMode.INSTANT) {
                cleanupCalls += 1
                2
            }
            assertEquals(SmsProcessingMode.INSTANT, preferences.mode.value)
            assertTrue(preferences.enabled.value)
            assertEquals(1, cleanupCalls)
            assertEquals(SmsProcessingMode.INSTANT, fixture.recreate().mode.value)
            assertTrue(fixture.recreate().enabled.value)

            preferences.setMode(SmsProcessingMode.DAILY_PROMPT) {
                cleanupCalls += 1
                3
            }
            assertEquals(SmsProcessingMode.DAILY_PROMPT, preferences.mode.value)
            assertFalse(preferences.enabled.value)
            assertEquals(2, cleanupCalls)
            assertEquals(SmsProcessingMode.DAILY_PROMPT, fixture.recreate().mode.value)

            preferences.setMode(SmsProcessingMode.MANUAL) {
                cleanupCalls += 1
                0
            }
            assertEquals(SmsProcessingMode.MANUAL, preferences.mode.value)
            assertFalse(preferences.enabled.value)
            assertEquals(2, cleanupCalls)
            assertEquals(SmsProcessingMode.MANUAL, fixture.recreate().mode.value)
        }

    @Test
    fun `daily sync schedule validates bounds and survives recreation`() =
        runTest {
            val fixture = Fixture()
            val preferences = fixture.preferences

            preferences.setDailySchedule(DailySyncSchedule(hour = 8, minute = 45))
            assertEquals(DailySyncSchedule(hour = 8, minute = 45), preferences.dailySchedule.value)
            assertEquals(
                DailySyncSchedule(hour = 8, minute = 45),
                fixture.recreate().dailySchedule.value
            )

            assertTrue(runCatching { DailySyncSchedule(hour = 24, minute = 0) }.isFailure)
            assertTrue(runCatching { DailySyncSchedule(hour = -1, minute = 0) }.isFailure)
            assertTrue(runCatching { DailySyncSchedule(hour = 12, minute = 60) }.isFailure)
            assertTrue(runCatching { DailySyncSchedule(hour = 12, minute = -1) }.isFailure)
        }

    @Test
    fun `resetToDefaults clears persisted keys and restores manual mode and default schedule`() =
        runTest {
            val fixture = Fixture()
            val preferences = fixture.preferences

            preferences.setMode(SmsProcessingMode.DAILY_PROMPT) { 0 }
            preferences.setDailySchedule(DailySyncSchedule(hour = 7, minute = 30))
            assertEquals(SmsProcessingMode.DAILY_PROMPT, preferences.mode.value)
            assertEquals(DailySyncSchedule(hour = 7, minute = 30), preferences.dailySchedule.value)

            preferences.resetToDefaults()

            assertEquals(SmsProcessingMode.MANUAL, preferences.mode.value)
            assertFalse(preferences.enabled.value)
            assertEquals(DailySyncSchedule(hour = 21, minute = 0), preferences.dailySchedule.value)

            val recreated = fixture.recreate()
            assertEquals(SmsProcessingMode.MANUAL, recreated.mode.value)
            assertFalse(recreated.enabled.value)
            assertEquals(DailySyncSchedule(hour = 21, minute = 0), recreated.dailySchedule.value)
        }

    @Test
    fun `explicit on and off choices survive recreation`() =
        runTest {
            val fixture = Fixture()
            val preferences = fixture.preferences

            preferences.enableAfterCleanupPending { 0 }
            assertTrue(preferences.enabled.value)
            assertTrue(fixture.recreate().enabled.value)

            preferences.disableAndCleanupPending { 0 }
            assertFalse(preferences.enabled.value)
            assertFalse(fixture.recreate().enabled.value)
        }

    @Test
    fun `claim that wins boundary finishes before disable removes pending work`() =
        runTest {
            val fixture = Fixture(storedValue = true)
            val claimStarted = CompletableDeferred<Unit>()
            val allowClaimToFinish = CompletableDeferred<Unit>()
            var claimFinished = false
            var cleanupStarted = false

            val claim = launch {
                fixture.preferences.withConsistencyBoundary { enabled ->
                    assertTrue(enabled)
                    claimStarted.complete(Unit)
                    allowClaimToFinish.await()
                    claimFinished = true
                }
            }
            claimStarted.await()
            val disable = launch {
                fixture.preferences.disableAndCleanupPending {
                    cleanupStarted = true
                    1
                }
            }
            runCurrent()

            assertFalse(cleanupStarted)
            allowClaimToFinish.complete(Unit)
            claim.join()
            disable.join()

            assertTrue(claimFinished)
            assertTrue(cleanupStarted)
            assertFalse(fixture.preferences.enabled.value)
        }

    @Test
    fun `OFF after an exact claim leaves activity visible until claim finishes`() =
        runTest {
            val fixture = Fixture(storedValue = true)
            val store = AutomaticSmsProcessingActivityStore()
            val activityStarted = CompletableDeferred<Unit>()
            val allowClaimToFinish = CompletableDeferred<Unit>()

            val claimed = launch {
                withAutomaticSmsProcessingActivity(
                    candidate = automaticCandidate(),
                    claimToken = "work-id",
                    store = store
                ) { activity ->
                    assertNotNull(activity)
                    activityStarted.complete(Unit)
                    allowClaimToFinish.await()
                }
            }
            activityStarted.await()

            fixture.preferences.disableAndCleanupPending { 0 }

            assertFalse(fixture.preferences.enabled.value)
            assertEquals("work-id", store.activity.value?.owner?.claimToken)
            allowClaimToFinish.complete(Unit)
            claimed.join()
            assertNull(store.activity.value)
        }

    @Test
    fun `disable that wins boundary prevents a later automatic claim`() =
        runTest {
            val fixture = Fixture(storedValue = true)
            val cleanupStarted = CompletableDeferred<Unit>()
            val allowCleanupToFinish = CompletableDeferred<Unit>()
            var claimRan = false

            val disable = launch {
                fixture.preferences.disableAndCleanupPending {
                    cleanupStarted.complete(Unit)
                    allowCleanupToFinish.await()
                    1
                }
            }
            cleanupStarted.await()
            val claim = launch {
                fixture.preferences.withConsistencyBoundary { enabled ->
                    if (enabled) claimRan = true
                }
            }
            runCurrent()

            assertFalse(claimRan)
            allowCleanupToFinish.complete(Unit)
            disable.join()
            claim.join()

            assertFalse(fixture.preferences.enabled.value)
            assertFalse(claimRan)
        }

    @Test
    fun `retry release that wins boundary is visible to following OFF cleanup`() =
        runTest {
            val fixture = Fixture(storedValue = true)
            val ingestionRepository = mockk<SmsIngestionRepository>()
            val retryNotificationStarted = CompletableDeferred<Unit>()
            val allowRetryNotification = CompletableDeferred<Unit>()
            val cleanupStarted = CompletableDeferred<Unit>()
            var pendingAutomaticEvidence = false
            coEvery {
                ingestionRepository.releaseForRetry(
                    candidateKey = "opaque-key",
                    claimToken = "work-id",
                    error = "local failure"
                )
            } coAnswers {
                pendingAutomaticEvidence = true
                true
            }

            val settlement = async {
                settleClaimedCandidateForRetry(
                    candidate = automaticCandidate(),
                    claimToken = "work-id",
                    error = "local failure",
                    automaticProcessingPreferences = fixture.preferences,
                    ingestionRepository = ingestionRepository,
                    onReleasedForRetry = {
                        retryNotificationStarted.complete(Unit)
                        allowRetryNotification.await()
                    }
                )
            }
            retryNotificationStarted.await()
            val disable = launch {
                fixture.preferences.disableAndCleanupPending {
                    assertTrue(pendingAutomaticEvidence)
                    pendingAutomaticEvidence = false
                    cleanupStarted.complete(Unit)
                    1
                }
            }
            runCurrent()

            assertFalse(cleanupStarted.isCompleted)
            allowRetryNotification.complete(Unit)
            assertEquals(
                SmsCandidateRetrySettlement.RELEASED_FOR_RETRY,
                settlement.await()
            )
            disable.join()

            assertTrue(cleanupStarted.isCompleted)
            assertFalse(pendingAutomaticEvidence)
            assertFalse(fixture.preferences.enabled.value)
            coVerify(exactly = 0) {
                ingestionRepository.discardClaimed(any(), any())
            }
        }

    @Test
    fun `OFF that wins boundary deletes claimed automatic retry instead of releasing it`() =
        runTest {
            val fixture = Fixture(storedValue = true)
            val ingestionRepository = mockk<SmsIngestionRepository>()
            val cleanupStarted = CompletableDeferred<Unit>()
            val allowCleanup = CompletableDeferred<Unit>()
            coEvery {
                ingestionRepository.discardClaimed(
                    candidateKey = "opaque-key",
                    claimToken = "work-id"
                )
            } returns true

            val disable = launch {
                fixture.preferences.disableAndCleanupPending {
                    cleanupStarted.complete(Unit)
                    allowCleanup.await()
                    1
                }
            }
            cleanupStarted.await()
            val settlement = async {
                settleClaimedCandidateForRetry(
                    candidate = automaticCandidate(),
                    claimToken = "work-id",
                    error = "local failure",
                    automaticProcessingPreferences = fixture.preferences,
                    ingestionRepository = ingestionRepository
                )
            }
            runCurrent()

            coVerify(exactly = 0) {
                ingestionRepository.releaseForRetry(any(), any(), any())
            }
            allowCleanup.complete(Unit)
            disable.join()

            assertEquals(
                SmsCandidateRetrySettlement.FINISHED,
                settlement.await()
            )
            coVerify(exactly = 1) {
                ingestionRepository.discardClaimed(
                    candidateKey = "opaque-key",
                    claimToken = "work-id"
                )
            }
        }

    @Test
    fun `only running automatic candidate finishes while OFF removes the waiter`() =
        runTest {
            val fixture = Fixture(storedValue = true)
            val operationGate = AutomaticSmsOperationGate()
            val runningStarted = CompletableDeferred<Unit>()
            val allowRunningToFinish = CompletableDeferred<Unit>()
            var pendingWaiterEvidence = true
            var waiterClaimed = false

            val running = launch {
                operationGate.withCandidate(SmsCandidateOrigin.AUTOMATIC) {
                    runningStarted.complete(Unit)
                    allowRunningToFinish.await()
                }
            }
            runningStarted.await()
            val waiter = launch {
                operationGate.withCandidate(SmsCandidateOrigin.AUTOMATIC) {
                    fixture.preferences.withConsistencyBoundary { enabled ->
                        if (enabled && pendingWaiterEvidence) {
                            waiterClaimed = true
                        }
                    }
                }
            }
            runCurrent()
            assertFalse(waiterClaimed)

            fixture.preferences.disableAndCleanupPending {
                pendingWaiterEvidence = false
                1
            }
            assertFalse(fixture.preferences.enabled.value)

            allowRunningToFinish.complete(Unit)
            running.join()
            waiter.join()

            assertFalse(waiterClaimed)
            assertFalse(pendingWaiterEvidence)
        }

    private fun automaticCandidate() = QueuedSmsCandidate(
        candidateKey = "opaque-key",
        sourceIdentity = SmsSourceIdentity.androidSms(
            providerMessageId = "provider-id",
            sender = "AX-HDFCBK",
            body = "Rs 500 debited",
            sourceTimestamp = 1_000L,
            messageType = 1,
            receivedTimestamp = 1_100L
        ),
        sender = "AX-HDFCBK",
        rawMessage = "Rs 500 debited",
        date = 1_100L,
        sourceTimestamp = 1_000L,
        messageType = 1,
        origin = SmsCandidateOrigin.AUTOMATIC,
        claimToken = "work-id",
        attemptCount = 1
    )

    private class Fixture(
        private var storedValue: Boolean? = null,
        private var storedMode: String? = null,
        private var storedHour: Int? = null,
        private var storedMinute: Int? = null
    ) {
        private val context = mockk<Context>()
        private val sharedPreferences = mockk<SharedPreferences>()
        private val editor = mockk<SharedPreferences.Editor>()

        init {
            every {
                context.getSharedPreferences(
                    AutomaticProcessingPreferences.PREFERENCES_NAME,
                    Context.MODE_PRIVATE
                )
            } returns sharedPreferences
            every {
                sharedPreferences.getBoolean(
                    AutomaticProcessingPreferences.KEY_ENABLED,
                    AutomaticProcessingPreferences.DEFAULT_ENABLED
                )
            } answers {
                storedValue ?: AutomaticProcessingPreferences.DEFAULT_ENABLED
            }
            every {
                sharedPreferences.getString(
                    AutomaticProcessingPreferences.KEY_PROCESSING_MODE,
                    null
                )
            } answers { storedMode }
            every {
                sharedPreferences.getInt(
                    AutomaticProcessingPreferences.KEY_DAILY_PROMPT_HOUR,
                    DailySyncSchedule.DEFAULT_HOUR
                )
            } answers { storedHour ?: DailySyncSchedule.DEFAULT_HOUR }
            every {
                sharedPreferences.getInt(
                    AutomaticProcessingPreferences.KEY_DAILY_PROMPT_MINUTE,
                    DailySyncSchedule.DEFAULT_MINUTE
                )
            } answers { storedMinute ?: DailySyncSchedule.DEFAULT_MINUTE }
            every { sharedPreferences.edit() } returns editor
            every {
                editor.putBoolean(
                    AutomaticProcessingPreferences.KEY_ENABLED,
                    any()
                )
            } answers {
                storedValue = secondArg()
                editor
            }
            every {
                editor.putString(
                    AutomaticProcessingPreferences.KEY_PROCESSING_MODE,
                    any()
                )
            } answers {
                storedMode = secondArg()
                editor
            }
            every {
                editor.putInt(
                    AutomaticProcessingPreferences.KEY_DAILY_PROMPT_HOUR,
                    any()
                )
            } answers {
                storedHour = secondArg()
                editor
            }
            every {
                editor.putInt(
                    AutomaticProcessingPreferences.KEY_DAILY_PROMPT_MINUTE,
                    any()
                )
            } answers {
                storedMinute = secondArg()
                editor
            }
            every {
                editor.remove(any())
            } answers {
                when (firstArg<String>()) {
                    AutomaticProcessingPreferences.KEY_ENABLED -> storedValue = null
                    AutomaticProcessingPreferences.KEY_PROCESSING_MODE -> storedMode = null
                    AutomaticProcessingPreferences.KEY_DAILY_PROMPT_HOUR -> storedHour = null
                    AutomaticProcessingPreferences.KEY_DAILY_PROMPT_MINUTE -> storedMinute = null
                }
                editor
            }
            every { editor.commit() } returns true
        }

        val preferences = AutomaticProcessingPreferences(context)

        fun recreate(): AutomaticProcessingPreferences =
            AutomaticProcessingPreferences(context)
    }
}
