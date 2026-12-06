package com.pocketfinancer.pipeline

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pocketfinancer.data.db.AppDatabase
import com.pocketfinancer.data.db.entity.AccountAliasEntity
import com.pocketfinancer.data.db.entity.AccountEntity
import com.pocketfinancer.data.repository.GroundedAccountResolver
import com.pocketfinancer.data.repository.ProcessingConfigurationRepository
import com.pocketfinancer.data.repository.SmsProcessingStore
import com.pocketfinancer.hardware.DeviceCapabilities
import com.pocketfinancer.inference.DefaultDirectCandidateSelector
import com.pocketfinancer.inference.DirectCandidateSelectorResult
import com.pocketfinancer.inference.SlmLease
import com.pocketfinancer.inference.SlmModelSpec
import com.pocketfinancer.inference.SlmModelStorage
import com.pocketfinancer.inference.SlmRuntime
import com.pocketfinancer.pipeline.sms.DefaultDirectSmsExtractor
import com.pocketfinancer.pipeline.sms.DefaultSmsProcessingCoordinator
import com.pocketfinancer.pipeline.sms.SmsOperationSnapshotFactory
import com.pocketfinancer.sms.SmsReader
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import java.io.File
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PipelineServiceIntegrationTest {
    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var store: SmsProcessingStore
    private lateinit var configuration: ProcessingConfigurationRepository
    private lateinit var modelFile: File
    private lateinit var lease: SlmLease
    private lateinit var selector: DefaultDirectCandidateSelector
    private lateinit var pipeline: PipelineService

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        store = SmsProcessingStore(database, database.smsProcessingDao())
        configuration = ProcessingConfigurationRepository(context).apply {
            clear()
            confirmPrimaryCurrency("INR")
        }

        modelFile = File.createTempFile("pipeline-int-model", ".gguf").apply {
            writeText("synthetic-gguf-contents")
            deleteOnExit()
        }
        val modelSpec = SlmModelSpec("test-selector", modelFile.absolutePath)
        lease = mockk(relaxed = true)
        every { lease.model } returns modelSpec

        selector = mockk()
        val extractor = DefaultDirectSmsExtractor(selector)
        val accountResolver = GroundedAccountResolver(
            database.accountDao(),
            database.transactionRevisionDao()
        )
        val snapshotFactory = SmsOperationSnapshotFactory(context, store)
        val modelStorage = mockk<SlmModelStorage>(relaxed = true)
        val deviceCapabilities = mockk<DeviceCapabilities>(relaxed = true)
        val runtime = mockk<SlmRuntime>(relaxed = true)

        val coordinator = DefaultSmsProcessingCoordinator(
            context = context,
            store = store,
            runtime = runtime,
            modelStorage = modelStorage,
            deviceCapabilities = deviceCapabilities,
            extractor = extractor,
            accountResolver = accountResolver,
            snapshotFactory = snapshotFactory
        )
        val preferences = mockk<SlmProcessingPreferences>()
        every { preferences.gbnfGrammarEnabled } returns MutableStateFlow(false)
        every { preferences.strictSpanCoordinates } returns MutableStateFlow(false)

        pipeline = PipelineService(
            smsProcessingStore = store,
            snapshotFactory = snapshotFactory,
            processingConfiguration = configuration,
            smsProcessingCoordinator = coordinator,
            slmProcessingPreferences = preferences
        )
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `real Room store admits prepares creates claims and persists new SMS cleanly without operation_interrupted`() =
        runTest {
            val now = 1_700_000_000_000L
            database.accountDao().insert(
                AccountEntity("acct-real-1", "HDFC A/c XX4321", "HDFC Bank", "manual", now, now)
            )
            database.transactionRevisionDao().insertAccountAlias(
                AccountAliasEntity(
                    id = "alias-real-1",
                    accountId = "acct-real-1",
                    normalizedAliasHash = SmsProcessingStore.sha256("suffix:4321"),
                    aliasKind = "suffix",
                    matchingScope = GroundedAccountResolver.MATCHING_SCOPE,
                    confirmedByUser = true,
                    createdAt = now
                )
            )

            val smsBody = "INR 245.00 sent via UPI from A/c XX4321 at DEMO CAFE"
            val rawOutput =
                """{"decision":"posted","amount":{"value":"245.00","currency":"INR","evidence":{"start_scalar":0,"end_scalar":10,"text":"INR 245.00"}},"direction":{"value":"debit","evidence":{"start_scalar":11,"end_scalar":15,"text":"sent"}},"account":{"reference":"XX4321","evidence":{"start_scalar":33,"end_scalar":39,"text":"XX4321"}},"counterparty":{"value":"DEMO CAFE","evidence":{"start_scalar":43,"end_scalar":52,"text":"DEMO CAFE"}}}"""
            coEvery { selector.select(any(), any()) } returns DirectCandidateSelectorResult(
                rawOutput = rawOutput,
                completion = "complete",
                safeErrorCode = null,
                model = lease.model,
                performance = null,
                cache = null
            )

            val sms = SmsReader.SmsMessage(
                address = "AX-HDFCBK",
                body = smsBody,
                date = now,
                type = 1,
                providerMessageId = "real-room-msg-1",
                sourceTimestamp = now
            )

            val firstResult = assertIs<PipelineService.ProcessingResult.Saved>(
                pipeline.processSingle(sms, lease = lease, trigger = "manual")
            )
            assertFalse(firstResult.alreadyCommitted)
            assertEquals(1, firstResult.transactionIds.size)
            assertEquals(1, database.transactionDao().count())
            assertTrue(database.smsProcessingDao().getOpenReviewCases().isEmpty())

            val replayResult = assertIs<PipelineService.ProcessingResult.Saved>(
                pipeline.processSingle(sms, lease = lease, trigger = "manual")
            )
            assertTrue(replayResult.alreadyCommitted)
            assertEquals(firstResult.transactionIds, replayResult.transactionIds)
        }
}
