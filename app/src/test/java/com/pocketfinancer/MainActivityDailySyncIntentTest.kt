package com.pocketfinancer

import com.pocketfinancer.setup.SetupImportState
import com.pocketfinancer.setup.SetupImportStatus
import com.pocketfinancer.setup.SetupImportStore
import com.pocketfinancer.sms.SmsRepository
import com.pocketfinancer.ui.home.HomeSyncManager
import com.pocketfinancer.ui.home.HomeSyncState
import com.pocketfinancer.ui.home.ManualOperationReservation
import com.pocketfinancer.ui.onboarding.OnboardingSyncManager
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainActivityDailySyncIntentTest {

    @Test
    fun `ignores launch intent when daily sync extra is absent`() {
        val fixture = createFixture()
        var cancelled = false
        var startedRunId: String? = null

        val handled = handleDailySyncLaunchIntent(
            shouldStartDailySync = false,
            isOnboardingCompleted = true,
            homeSyncManager = fixture.homeSyncManager,
            onboardingSyncManager = fixture.onboardingSyncManager,
            setupImportStore = fixture.setupImportStore,
            smsRepository = fixture.smsRepository,
            cancelPromptNotification = { cancelled = true },
            startSyncService = { startedRunId = it }
        )

        assertFalse(handled)
        assertFalse(cancelled)
        assertEquals(null, startedRunId)
        verify(exactly = 0) { fixture.homeSyncManager.tryReserveServiceStart() }
    }

    @Test
    fun `cancels prompt notification and starts foreground sync when ready and permitted`() {
        val fixture = createFixture()
        var cancelled = false
        var startedRunId: String? = null

        val handled = handleDailySyncLaunchIntent(
            shouldStartDailySync = true,
            isOnboardingCompleted = true,
            homeSyncManager = fixture.homeSyncManager,
            onboardingSyncManager = fixture.onboardingSyncManager,
            setupImportStore = fixture.setupImportStore,
            smsRepository = fixture.smsRepository,
            cancelPromptNotification = { cancelled = true },
            startSyncService = { startedRunId = it }
        )

        assertTrue(handled)
        assertTrue(cancelled)
        assertEquals("daily-run-1", startedRunId)
    }

    @Test
    fun `cancels prompt notification but blocks sync when permissions missing or setup not ready`() {
        val fixture = createFixture(hasSmsPermissions = false)
        var cancelled = false
        var started = false

        val handledNoPerm = handleDailySyncLaunchIntent(
            shouldStartDailySync = true,
            isOnboardingCompleted = true,
            homeSyncManager = fixture.homeSyncManager,
            onboardingSyncManager = fixture.onboardingSyncManager,
            setupImportStore = fixture.setupImportStore,
            smsRepository = fixture.smsRepository,
            cancelPromptNotification = { cancelled = true },
            startSyncService = { started = true }
        )

        assertFalse(handledNoPerm)
        assertTrue(cancelled)
        assertFalse(started)
        verify(exactly = 1) { fixture.setupImportStore.reconcilePermission(granted = false) }

        val notReadyFixture = createFixture(setupStatus = SetupImportStatus.NOT_STARTED)
        val handledNotReady = handleDailySyncLaunchIntent(
            shouldStartDailySync = true,
            isOnboardingCompleted = true,
            homeSyncManager = notReadyFixture.homeSyncManager,
            onboardingSyncManager = notReadyFixture.onboardingSyncManager,
            setupImportStore = notReadyFixture.setupImportStore,
            smsRepository = notReadyFixture.smsRepository,
            cancelPromptNotification = {},
            startSyncService = { started = true }
        )
        assertFalse(handledNotReady)
        assertFalse(started)
    }

    @Test
    fun `releases reservation if SyncService start throws`() {
        val fixture = createFixture()

        val handled = handleDailySyncLaunchIntent(
            shouldStartDailySync = true,
            isOnboardingCompleted = true,
            homeSyncManager = fixture.homeSyncManager,
            onboardingSyncManager = fixture.onboardingSyncManager,
            setupImportStore = fixture.setupImportStore,
            smsRepository = fixture.smsRepository,
            cancelPromptNotification = {},
            startSyncService = { throw IllegalStateException("FGS blocked") }
        )

        assertFalse(handled)
        verify(exactly = 1) {
            fixture.homeSyncManager.acknowledgeServiceStart(
                runId = "daily-run-1",
                accepted = false
            )
        }
    }

    private data class Fixture(
        val homeSyncManager: HomeSyncManager,
        val onboardingSyncManager: OnboardingSyncManager,
        val setupImportStore: SetupImportStore,
        val smsRepository: SmsRepository
    )

    private fun createFixture(
        setupStatus: SetupImportStatus = SetupImportStatus.READY,
        hasSmsPermissions: Boolean = true,
        erasePending: Boolean = false
    ): Fixture {
        val homeSyncManager = mockk<HomeSyncManager>(relaxed = true)
        every { homeSyncManager.syncState } returns MutableStateFlow(HomeSyncState())
        every { homeSyncManager.manualOperationReservation } returns
            MutableStateFlow<ManualOperationReservation?>(null)
        every {
            homeSyncManager.withSmsOperationStartBoundary<String?>(any())
        } answers {
            firstArg<() -> String?>().invoke()
        }
        every { homeSyncManager.tryReserveServiceStart() } returns "daily-run-1"

        val onboardingSyncManager = mockk<OnboardingSyncManager>(relaxed = true)
        every { onboardingSyncManager.syncState } returns MutableStateFlow(
            OnboardingSyncManager.OnboardingSyncState()
        )

        val setupImportStore = mockk<SetupImportStore>(relaxed = true)
        every { setupImportStore.state } returns MutableStateFlow(
            SetupImportState(status = setupStatus)
        )
        every { setupImportStore.isLocalFinancialErasePending() } returns erasePending

        val smsRepository = mockk<SmsRepository>()
        every { smsRepository.hasPermissions() } returns hasSmsPermissions

        return Fixture(
            homeSyncManager = homeSyncManager,
            onboardingSyncManager = onboardingSyncManager,
            setupImportStore = setupImportStore,
            smsRepository = smsRepository
        )
    }
}
