package com.pocketfinancer.ui.home

import android.content.Context
import android.content.pm.ApplicationInfo
import com.pocketfinancer.SlmAppFlowCoordinator
import com.pocketfinancer.data.db.entity.SmsReviewCaseEntity
import com.pocketfinancer.data.model.Transaction
import com.pocketfinancer.data.model.TransactionType
import com.pocketfinancer.data.repository.AccountRepository
import com.pocketfinancer.data.repository.ProcessingConfigurationRepository
import com.pocketfinancer.data.repository.SmsIngestionRepository
import com.pocketfinancer.data.repository.SmsReviewRepository
import com.pocketfinancer.data.repository.TransactionRepository
import com.pocketfinancer.hardware.DeviceCapabilities
import com.pocketfinancer.inference.ModelDownloader
import com.pocketfinancer.inference.SlmModelStorage
import com.pocketfinancer.inference.SlmRuntimeState
import com.pocketfinancer.pipeline.AutomaticProcessingPreferences
import com.pocketfinancer.pipeline.AutomaticSmsProcessingActivityStore
import com.pocketfinancer.setup.FakeSharedPreferences
import com.pocketfinancer.setup.SetupImportStore
import com.pocketfinancer.sms.SmsRepository
import com.pocketfinancer.sms.SmsWorkScheduler
import com.pocketfinancer.ui.onboarding.OnboardingSyncManager
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.File
import java.util.Calendar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class HomeMultiCurrencyAndBannerTest {
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `buildHomePeriodData separates currencies and never sums across mixed currencies`() {
        val now = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 12)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
        val yesterday = now - 24 * 60 * 60 * 1000L

        val txs = listOf(
            tx("inr-today", 500.0, "INR", TransactionType.DEBIT, now),
            tx("usd-today", 25.0, "USD", TransactionType.DEBIT, now),
            tx("inr-yest", 200.0, "INR", TransactionType.DEBIT, yesterday),
            tx("usd-yest", 10.0, "USD", TransactionType.DEBIT, yesterday)
        )

        val dayData = buildHomePeriodData(txs, primaryCurrency = "INR", nowMillis = now).getValue("Day")
        assertEquals("INR", dayData.currencyCode)
        assertEquals(500.0, dayData.amount, 0.001)
        assertEquals(2, dayData.txnCount)
        assertEquals(1, dayData.secondaryCurrencies.size)
        assertEquals("USD", dayData.secondaryCurrencies.single().currencyCode)
        assertEquals(25.0, dayData.secondaryCurrencies.single().amount, 0.001)
        assertEquals("more", dayData.deltaDir)
        assertTrue(dayData.deltaLabel.contains("300"))

        val usdHeroData = buildHomePeriodData(
            txs = listOf(
                tx("usd-only", 40.0, "USD", TransactionType.DEBIT, now),
                tx("usd-prev", 15.0, "USD", TransactionType.DEBIT, yesterday)
            ),
            primaryCurrency = "INR",
            nowMillis = now
        ).getValue("Day")
        assertEquals("USD", usdHeroData.currencyCode)
        assertEquals(40.0, usdHeroData.amount, 0.001)
        assertFalse(usdHeroData.deltaLabel.contains("₹"))
    }

    @Test
    fun `upgraded user banner appears until primary currency is confirmed and triggers pending drain`() =
        runTest(testDispatcher) {
            val context = mockk<Context>(relaxed = true)
            every { context.applicationInfo } returns ApplicationInfo()
            every { context.getSharedPreferences(any(), any()) } returns FakeSharedPreferences().preferences

            val txRepo = mockk<TransactionRepository>()
            every { txRepo.getAllByDateDesc() } returns MutableStateFlow(emptyList())

            val accountRepo = mockk<AccountRepository>()
            every { accountRepo.getAll() } returns MutableStateFlow(emptyList())

            val syncManager = mockk<HomeSyncManager>(relaxed = true)
            every { syncManager.syncState } returns MutableStateFlow(HomeSyncState())
            every { syncManager.manualOperationReservation } returns MutableStateFlow(null)

            val modelStorage = mockk<SlmModelStorage>()
            every { modelStorage.modelDirectory } returns File("build/test-models")
            every { modelStorage.modelFile(any()) } answers { File("build/test-models", firstArg<String>()) }

            val deviceCapabilities = mockk<DeviceCapabilities>()
            every { deviceCapabilities.assessDevice() } returns DeviceCapabilities.DeviceInfo(
                ramGb = 6f,
                ramTier = DeviceCapabilities.RamTier.OK,
                gpu = null,
                cpu = DeviceCapabilities.CpuInfo(4, emptySet(), false, false, false, null),
                storage = DeviceCapabilities.StorageInfo(10_000L, 8_000L, 2_000L),
                isHighPerformanceDevice = false
            )

            val modelDownloader = mockk<ModelDownloader>()
            every { modelDownloader.state } returns MutableStateFlow(ModelDownloader.DownloadState())

            val onboardingSyncManager = mockk<OnboardingSyncManager>(relaxed = true)
            every { onboardingSyncManager.syncState } returns MutableStateFlow(
                OnboardingSyncManager.OnboardingSyncState()
            )

            val smsRepository = mockk<SmsRepository>()
            every { smsRepository.hasPermissions() } returns true

            val setupImportStore = SetupImportStore(FakeSharedPreferences().preferences, hasSmsPermissions = true)
            val dismissalStore = mockk<ModelUpgradeSessionDismissalStore>()
            every { dismissalStore.dismissedTierIds } returns MutableStateFlow(emptySet())

            val automaticPreferences = mockk<AutomaticProcessingPreferences>()
            every { automaticPreferences.mode } returns MutableStateFlow(
                com.pocketfinancer.pipeline.SmsProcessingMode.INSTANT
            )
            every { automaticPreferences.enabled } returns MutableStateFlow(true)

            val activityStore = mockk<AutomaticSmsProcessingActivityStore>()
            every { activityStore.activity } returns MutableStateFlow(null)

            val confirmedFlow = MutableStateFlow<String?>(null)
            val configRepo = mockk<ProcessingConfigurationRepository>()
            every { configRepo.confirmedPrimaryCurrency() } answers { confirmedFlow.value }
            every { configRepo.confirmedPrimaryCurrencyFlow } returns confirmedFlow
            every { configRepo.confirmPrimaryCurrency(any()) } answers {
                confirmedFlow.value = firstArg()
            }

            val openCasesFlow = MutableStateFlow(
                listOf(mockk<SmsReviewCaseEntity>(relaxed = true))
            )
            val reviewRepo = mockk<SmsReviewRepository>()
            every { reviewRepo.observeOpenCases() } returns openCasesFlow

            val pendingCountFlow = MutableStateFlow(3)
            val ingestionRepo = mockk<SmsIngestionRepository>()
            every { ingestionRepo.observePendingCandidateCount() } returns pendingCountFlow

            val workScheduler = mockk<SmsWorkScheduler>(relaxed = true)

            val viewModel = HomeViewModel(
                context = context,
                transactionRepository = txRepo,
                accountRepository = accountRepo,
                syncManager = syncManager,
                modelStorage = modelStorage,
                deviceCapabilities = deviceCapabilities,
                modelDownloader = modelDownloader,
                onboardingSyncManager = onboardingSyncManager,
                appFlowCoordinator = SlmAppFlowCoordinator(),
                smsRepository = smsRepository,
                setupImportStore = setupImportStore,
                modelUpgradeSessionDismissalStore = dismissalStore,
                automaticProcessingPreferences = automaticPreferences,
                automaticSmsProcessingActivityStore = activityStore,
                processingConfigurationRepository = configRepo,
                smsReviewRepository = reviewRepo,
                smsIngestionRepository = ingestionRepo,
                smsWorkScheduler = workScheduler
            )

            val collector = backgroundScope.launch { viewModel.uiState.collect() }
            runCurrent()

            assertFalse(viewModel.uiState.value.primaryCurrencyConfirmed)
            assertEquals(3, viewModel.uiState.value.pendingAlertCount)
            assertEquals(1, viewModel.uiState.value.openReviewCount)

            viewModel.selectUpgradePrimaryCurrency("USD")
            viewModel.confirmUpgradePrimaryCurrency()
            runCurrent()

            verify(exactly = 1) { configRepo.confirmPrimaryCurrency("USD") }
            coVerify(exactly = 1) { workScheduler.reconcilePendingAutomaticWork() }
            assertTrue(viewModel.uiState.value.primaryCurrencyConfirmed)
            assertEquals("USD", viewModel.uiState.value.primaryCurrency)

            openCasesFlow.value = emptyList()
            runCurrent()
            assertEquals(0, viewModel.uiState.value.openReviewCount)

            collector.cancel()
        }

    private fun tx(
        id: String,
        amount: Double,
        currency: String,
        type: TransactionType,
        date: Long
    ) = Transaction(
        id = id,
        amount = amount,
        merchant = "Merchant $id",
        date = date,
        type = type,
        accountId = "acct-1",
        accountLabel = "HDFC 1234",
        rawMessage = "SMS $id",
        sender = "AX-HDFCBK",
        currencyCode = currency
    )
}
