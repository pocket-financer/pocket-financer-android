package com.pocketfinancer.ui.home

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.MarkEmailUnread
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pocketfinancer.data.model.Transaction
import com.pocketfinancer.data.model.TransactionType
import com.pocketfinancer.inference.ModelDownloader
import com.pocketfinancer.pipeline.AutomaticProcessingPreferences
import com.pocketfinancer.pipeline.AutomaticSmsProcessingActivity
import com.pocketfinancer.pipeline.AutomaticSmsProcessingOwner
import com.pocketfinancer.setup.SetupImportState
import com.pocketfinancer.setup.SetupImportStatus
import com.pocketfinancer.ui.home.CashFlowHeatmapMath.resolvedCurrency
import com.pocketfinancer.ui.model.ModelDownloadProgressPanel
import com.pocketfinancer.ui.onboarding.HistoricalSmsProcessingActivity
import com.pocketfinancer.ui.review.GroundedEditorDraft
import com.pocketfinancer.ui.review.GroundedEditorEngine
import com.pocketfinancer.ui.review.UnifiedGroundedEditorSheet
import com.pocketfinancer.ui.smsprocessing.HomeLiveEngineStrip
import com.pocketfinancer.ui.transactions.VerifiedLedgerReceiptSheet
import com.pocketfinancer.ui.smsprocessing.LiveEngineActiveSummary
import com.pocketfinancer.ui.smsprocessing.SmsPipelineCardUiModel
import com.pocketfinancer.ui.smsprocessing.SmsProcessingTarget
import com.pocketfinancer.ui.smsprocessing.activeSmsPipelineItem
import com.pocketfinancer.ui.smsprocessing.historicalSmsPipelineGapUiModel
import com.pocketfinancer.ui.smsprocessing.ownsManualProcessingTarget
import com.pocketfinancer.ui.smsprocessing.toSmsPipelineCardUiModel
import com.pocketfinancer.ui.theme.AppTypography
import com.pocketfinancer.ui.theme.DirectionBRadii
import com.pocketfinancer.ui.theme.PocketFinancerTheme
import com.pocketfinancer.ui.theme.RamsCounterbalanceMark
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

internal sealed interface HomeSheetTarget {
    data object Queue : HomeSheetTarget

    data class Manual(
        val processingTarget: SmsProcessingTarget,
        val returnToQueue: Boolean = false
    ) : HomeSheetTarget

    data class Historical(
        val processingTarget: SmsProcessingTarget.Historical
    ) : HomeSheetTarget

    data class Automatic(
        val processingTarget: SmsProcessingTarget.Automatic
    ) : HomeSheetTarget
}

internal fun SmsProcessingTarget.toHomeSheetTarget(): HomeSheetTarget = when (this) {
    is SmsProcessingTarget.Automatic -> HomeSheetTarget.Automatic(this)
    is SmsProcessingTarget.Historical -> HomeSheetTarget.Historical(this)
    is SmsProcessingTarget.ManualRecent,
    is SmsProcessingTarget.ManualResult -> HomeSheetTarget.Manual(this)
}

internal fun homePipelineCardModel(
    manualState: HomeSyncState,
    manualStartPending: Boolean,
    historicalRunId: String?,
    historicalActivity: HistoricalSmsProcessingActivity?,
    historicalCancelling: Boolean,
    historicalFinishing: Boolean,
    historicalPreparingModel: Boolean
): SmsPipelineCardUiModel? {
    if (historicalRunId != null && !historicalPreparingModel) {
        return historicalActivity?.toSmsPipelineCardUiModel(
            runId = historicalRunId,
            isCancelling = historicalCancelling,
            isFinishing = historicalFinishing
        ) ?: historicalSmsPipelineGapUiModel(
            runId = historicalRunId,
            isCancelling = historicalCancelling,
            isFinishing = historicalFinishing
        )
    }
    return manualState.toSmsPipelineCardUiModel(
        startPending = manualStartPending
    )
}

internal fun homePipelineCardModels(
    userInitiatedCard: SmsPipelineCardUiModel?,
    automaticActivity: AutomaticSmsProcessingActivity?
): List<SmsPipelineCardUiModel> = buildList {
    userInitiatedCard?.let(::add)
    automaticActivity?.toSmsPipelineCardUiModel()?.let(::add)
}

internal fun manualQueueItemTarget(
    state: HomeSyncState,
    item: SyncSmsItem
): SmsProcessingTarget = if (
    state.activeRunId != null &&
    state.activeSmsPipelineItem()?.id == item.id &&
    state.status in setOf(
        HomeSyncState.Status.SYNCING,
        HomeSyncState.Status.CANCELLING
    )
) {
    SmsProcessingTarget.ManualRecent(state.activeRunId, item.id)
} else {
    SmsProcessingTarget.ManualResult(item.id)
}

/**
 * Returns `true` only when a genuine blocking setup or attention condition
 * requires user action on Home (initial model download/setup, broken SMS
 * permissions, paused/failed setup, retained review alerts, or recent errors).
 * When healthy and idle — or while active scanning is already surfaced by the
 * single compact [HomeLiveEngineStrip] — no stacked operational card appears.
 */
internal fun shouldShowBlockingSetupCard(state: HomeUiState): Boolean {
    val setup = state.setupImportState
    if (state.historicalImportPreparingModel || state.historicalImportFinishing) return true
    if (state.upgradeRecommendation.isRunning) return true
    if (!setup.modelPrepared) return true
    if (setup.retainedReviewCount > 0) return true
    if (setup.recentProcessingNeedsAttention) return true
    if (
        manualRecentSyncAvailable(setup.status) &&
        setup.actionableError != null &&
        (
            setup.actionableError.code.startsWith("RECENT_") ||
                setup.actionableError.code.startsWith("MANUAL_")
            )
    ) {
        return true
    }
    return setup.status in setOf(
        SetupImportStatus.NOT_STARTED,
        SetupImportStatus.PERMISSION_NEEDED,
        SetupImportStatus.DOWNLOADING,
        SetupImportStatus.PAUSED,
        SetupImportStatus.FAILED
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    onNavigateToTab: (String) -> Unit,
    openReviewCount: Int = 0,
    activeLiveSummary: LiveEngineActiveSummary? = null,
    onInspectLiveEngine: (SmsProcessingTarget?) -> Unit = {},
    onJumpToTimeline: (String?) -> Unit = { onNavigateToTab("transactions") },
    viewModel: HomeViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val aggregateManualSyncState by viewModel.manualSyncUiState.collectAsStateWithLifecycle()
    val manualSyncPresentation by viewModel.manualSyncPresentation.collectSensitiveManualState()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    val colors = PocketFinancerTheme.colors

    val renderedManualSyncState = manualSyncPresentation ?: aggregateManualSyncState
    var showModelDownloadConfirmation by remember { mutableStateOf(false) }
    var showHowThisWorks by remember { mutableStateOf(false) }
    var pendingBackgroundAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    var editingTransaction by remember { mutableStateOf<Transaction?>(null) }
    var editDraft by remember { mutableStateOf<GroundedEditorDraft?>(null) }
    var editBusy by remember { mutableStateOf(false) }
    var editError by remember { mutableStateOf<String?>(null) }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissionHealth()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val runSetupAction: (SetupCardAction) -> Unit = { action ->
        when (action.target()) {
            SetupCardActionTarget.OPEN_REVIEWS -> onNavigateToTab("reviews")
            SetupCardActionTarget.SCAN_OLDER -> viewModel.scanOlderMessages()
            SetupCardActionTarget.RETRY_RECENT_SYNC -> viewModel.checkForUnsynced()
            SetupCardActionTarget.START_SETUP -> viewModel.startSetupOrResume()
            SetupCardActionTarget.RESTORE_PERMISSION -> Unit
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        pendingBackgroundAction?.invoke()
        pendingBackgroundAction = null
    }
    val requestNotificationThenRun: (() -> Unit) -> Unit = { action ->
        val needsRuntimePermission =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
        if (needsRuntimePermission) {
            pendingBackgroundAction = action
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            action()
        }
    }
    val smsPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val readGranted =
            result[Manifest.permission.READ_SMS] == true ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.READ_SMS
                ) == PackageManager.PERMISSION_GRANTED
        val receiveGranted =
            result[Manifest.permission.RECEIVE_SMS] == true ||
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.RECEIVE_SMS
                ) == PackageManager.PERMISSION_GRANTED
        viewModel.onSmsPermissionResult(readGranted && receiveGranted)
    }

    val onSetupAction: (SetupCardAction) -> Unit = { action ->
        when (action) {
            SetupCardAction.OPEN_REVIEWS -> runSetupAction(action)
            SetupCardAction.RESTORE_PERMISSION -> {
                smsPermissionLauncher.launch(
                    arrayOf(
                        Manifest.permission.READ_SMS,
                        Manifest.permission.RECEIVE_SMS
                    )
                )
            }
            SetupCardAction.PREPARE_MODEL -> {
                if (state.setupImportState.modelDownloadConfirmed) {
                    requestNotificationThenRun { runSetupAction(action) }
                } else {
                    showModelDownloadConfirmation = true
                }
            }
            SetupCardAction.RETRY_RECENT_SYNC ->
                requestNotificationThenRun { runSetupAction(action) }
            else -> requestNotificationThenRun { runSetupAction(action) }
        }
    }

    val onSyncClick: () -> Unit = {
        if (activeLiveSummary != null) {
            onInspectLiveEngine(activeLiveSummary.target)
        } else if (renderedManualSyncState.queue.any { it.status == "pending" }) {
            requestNotificationThenRun { viewModel.startSync() }
        } else {
            requestNotificationThenRun {
                viewModel.resetSyncState()
                viewModel.checkForUnsynced()
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("home-screen-canvas")
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // ── Direction B Header Bar ──
            item(key = "home-header") {
                HomeHeaderBar(
                    primaryCurrency = state.primaryCurrency,
                    isSyncActive = activeLiveSummary != null,
                    onSyncClick = onSyncClick
                )
            }

            // ── Blocking / Attention Conditions (ONLY when genuinely required) ──
            if (!state.primaryCurrencyConfirmed) {
                item(key = "home-unconfirmed-currency-banner") {
                    UnconfirmedPrimaryCurrencyBanner(
                        onOpenSettings = { onNavigateToTab("settings") }
                    )
                }
            }

            if (shouldShowBlockingSetupCard(state)) {
                item(key = "home-blocking-setup-card") {
                    SetupImportCard(
                        state = state.setupImportState,
                        downloadState = state.modelDownloadState,
                        isCancelling = state.historicalImportCancelling,
                        isFinishing = state.historicalImportFinishing,
                        isPreparingModel = state.historicalImportPreparingModel,
                        modelUpgradeRunning = state.upgradeRecommendation.isRunning,
                        automaticProcessingEnabled = state.automaticProcessingEnabled,
                        setupActionsEnabled =
                            !state.manualSmsOperationRunning &&
                                !state.manualOperationStartPending,
                        onAction = onSetupAction,
                        onHowThisWorks = { showHowThisWorks = true }
                    )
                }
            }

            // ── Single Quiet Active Engine Strip (ONLY when active) ──
            activeLiveSummary?.let { summary ->
                item(key = "home-live-engine-strip") {
                    HomeLiveEngineStrip(
                        summary = summary,
                        onInspect = onInspectLiveEngine
                    )
                }
            }

            // ── Model Upgrade Banner (ONLY when upgrade available & not dismissed) ──
            val upgradeRec = state.upgradeRecommendation
            if (
                state.setupImportState.modelPrepared &&
                upgradeRec.isUpgradeAvailable &&
                !upgradeRec.isDismissed &&
                !state.historicalImportRunning &&
                (!state.manualSmsOperationRunning || upgradeRec.isRunning)
            ) {
                item(key = "home-model-upgrade-banner") {
                    ModelUpgradeBanner(
                        recommendation = upgradeRec,
                        onUpgrade = {
                            requestNotificationThenRun { viewModel.startModelUpgrade() }
                        },
                        onCancel = { viewModel.cancelModelUpgrade() },
                        onDismiss = {
                            viewModel.dismissUpgradeBanner()
                            coroutineScope.launch {
                                val result = snackbarHostState.showSnackbar(
                                    message = "You can upgrade later from Settings > On-device AI.",
                                    actionLabel = "Open settings",
                                    duration = SnackbarDuration.Long
                                )
                                if (result == SnackbarResult.ActionPerformed) {
                                    onNavigateToTab("settings")
                                }
                            }
                        }
                    )
                }
            }

            // ── Hero + Cash-Flow Heatmap Instrument Card ──
            item(key = "home-cash-flow-heatmap") {
                CashFlowHeatmapCard(
                    state = state.heatmapState,
                    onSelectMode = viewModel::selectHeatmapMode,
                    onSelectCurrency = viewModel::selectCurrency,
                    onDayClick = viewModel::toggleSelectedDay,
                    onResetDay = viewModel::clearSelectedDay,
                    onMonthClick = viewModel::openMonthStatement
                )
            }

            // ── Compact Needs Review Strip (ONLY when openReviewCount > 0) ──
            if (openReviewCount > 0) {
                item(key = "home-needs-review-strip") {
                    HomeNeedsReviewStrip(
                        openReviewCount = openReviewCount,
                        onClick = { onNavigateToTab("reviews") }
                    )
                }
            }

            // ── Coupled Activity Feed + Contextual Timeline Jump ──
            item(key = "home-activity-feed") {
                HomeActivitySection(
                    heatmapState = state.heatmapState,
                    onJumpToTimeline = {
                        if (state.heatmapState.timelineJump.enabled) {
                            onJumpToTimeline(state.heatmapState.timelineJump.targetIsoDate)
                        }
                    },
                    onTransactionClick = viewModel::selectTransaction
                )
            }
        }

        SnackbarHost(
            hostState = snackbarHostState,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(16.dp)
        )

        // ── Monthly Statement Sheet ──
        state.monthlyStatement?.let { statement ->
            MonthlyStatementSheet(
                statement = statement,
                onDismiss = viewModel::closeMonthStatement
            )
        }

        // ── Verified Ledger Receipt Sheet (Shared with Transactions) ──
        val selectedHomeTx = state.selectedTransaction
        if (selectedHomeTx != null && editingTransaction == null) {
            VerifiedLedgerReceiptSheet(
                transaction = selectedHomeTx,
                accounts = state.accounts,
                primaryCurrency = state.primaryCurrency,
                onEdit = {
                    editingTransaction = selectedHomeTx
                    editDraft = GroundedEditorEngine.seedForEdit(
                        transaction = selectedHomeTx,
                        accounts = state.accounts,
                        primaryCurrency = state.primaryCurrency
                    )
                    editError = null
                },
                onDelete = {
                    viewModel.deleteTransaction(selectedHomeTx.id)
                },
                onDismiss = { viewModel.selectTransaction(null) }
            )
        }

        // ── Unified 4-Field Grounded Editor (Edit Mode) ──
        val activeEditTx = editingTransaction
        val activeEditDraft = editDraft
        if (activeEditTx != null && activeEditDraft != null) {
            UnifiedGroundedEditorSheet(
                draft = activeEditDraft,
                accounts = state.accounts,
                isBusy = editBusy,
                errorMessage = editError,
                onDraftChange = {
                    editDraft = it
                    editError = null
                },
                onSecondaryAction = {
                    editingTransaction = null
                    editDraft = null
                    editError = null
                },
                onPrimaryAction = {
                    editBusy = true
                    editError = null
                    viewModel.saveGroundedEdit(
                        original = activeEditTx,
                        draft = activeEditDraft
                    ) { ok, err ->
                        editBusy = false
                        if (ok) {
                            editingTransaction = null
                            editDraft = null
                            editError = null
                        } else {
                            editError = err
                        }
                    }
                },
                onDismiss = {
                    editingTransaction = null
                    editDraft = null
                    editError = null
                }
            )
        }
    }

    if (showModelDownloadConfirmation) {
        AlertDialog(
            onDismissRequest = { showModelDownloadConfirmation = false },
            containerColor = colors.surface,
            titleContentColor = colors.inkPrimary,
            textContentColor = colors.inkMuted,
            title = { Text("Prepare the on-device AI model?") },
            text = {
                Text(
                    "This explicitly starts an approximately 700 MB download. " +
                        "The model stays on this device. Historical SMS scanning " +
                        "begins after the model is ready and can resume if interrupted."
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.confirmModelDownload()
                        showModelDownloadConfirmation = false
                        requestNotificationThenRun {
                            runSetupAction(SetupCardAction.PREPARE_MODEL)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.inkPrimary,
                        contentColor = colors.canvas
                    )
                ) {
                    Text("Download and continue")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showModelDownloadConfirmation = false }
                ) {
                    Text("Not now", color = colors.inkMuted)
                }
            }
        )
    }

    if (showHowThisWorks) {
        AlertDialog(
            onDismissRequest = { showHowThisWorks = false },
            containerColor = colors.surface,
            titleContentColor = colors.inkPrimary,
            textContentColor = colors.inkMuted,
            title = { Text("How this works") },
            text = {
                Text(
                    "Pocket Financer first checks 7 days of SMS locally. If no " +
                        "eligible alert is found, it widens to 30 and then 90 days. " +
                        "Only eligible candidates reach the on-device model. A saved " +
                        "transaction keeps its encrypted source SMS and sender; " +
                        "rejected messages are removed after processing. You can stop " +
                        "a history import or recent batch safely: an already-started " +
                        "save finishes, completed transactions remain, and unfinished " +
                        "messages can be rediscovered when you resume."
                )
            },
            confirmButton = {
                TextButton(onClick = { showHowThisWorks = false }) {
                    Text("Got it", color = colors.vermilion)
                }
            }
        )
    }
}

@Composable
fun HomeHeaderBar(
    primaryCurrency: String,
    isSyncActive: Boolean,
    onSyncClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = PocketFinancerTheme.colors
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(top = 4.dp)
            .testTag("home-header-bar"),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            RamsCounterbalanceMark(
                size = 24.dp,
                contentDescription = "Pocket Financer"
            )
            Column {
                Text(
                    text = "Pocket Financer",
                    color = colors.inkPrimary,
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = FontWeight.SemiBold,
                        lineHeight = 18.sp
                    ),
                    maxLines = 1
                )
                Text(
                    text = "ON-DEVICE · ${primaryCurrency.uppercase(Locale.ROOT)}",
                    color = colors.inkMuted,
                    style = AppTypography.eyebrow,
                    maxLines = 1
                )
            }
        }

        Surface(
            modifier = Modifier
                .clip(RoundedCornerShape(DirectionBRadii.chip))
                .clickable(role = Role.Button, onClick = onSyncClick)
                .testTag("home-sync-button"),
            color = colors.surface,
            shape = RoundedCornerShape(DirectionBRadii.chip),
            border = BorderStroke(DirectionBRadii.hairline, colors.rule),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.Sync,
                    contentDescription = if (isSyncActive) "Inspect live sync" else "Scan recent SMS",
                    tint = if (isSyncActive) colors.vermilion else colors.inkPrimary,
                    modifier = Modifier.size(15.dp)
                )
                Text(
                    text = "Sync",
                    color = colors.inkPrimary,
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = MaterialTheme.typography.bodySmall.fontFamily,
                        fontWeight = FontWeight.Medium
                    ),
                    maxLines = 1
                )
            }
        }
    }
}

@Composable
fun HomeNeedsReviewStrip(
    openReviewCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = PocketFinancerTheme.colors
    val title = if (openReviewCount == 1) {
        "1 alert needs review"
    } else {
        "$openReviewCount alerts need review"
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(DirectionBRadii.row))
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("home-needs-review-strip"),
        color = colors.surface,
        shape = RoundedCornerShape(DirectionBRadii.row),
        border = BorderStroke(DirectionBRadii.hairline, colors.rule),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .background(colors.vermilion, CircleShape)
                )
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        color = colors.inkPrimary,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontWeight = FontWeight.SemiBold
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "Tap words in source SMS to ground fields",
                        color = colors.inkMuted,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = MaterialTheme.typography.bodySmall.fontFamily
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(modifier = Modifier.width(8.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = "Review",
                    color = colors.vermilion,
                    style = AppTypography.eyebrowBold,
                    maxLines = 1
                )
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = colors.vermilion,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
    }
}

@Composable
fun HomeActivitySection(
    heatmapState: CashFlowHeatmapState,
    onJumpToTimeline: () -> Unit,
    onTransactionClick: (Transaction) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = PocketFinancerTheme.colors
    val today = remember(heatmapState.todayIso) {
        runCatching { LocalDate.parse(heatmapState.todayIso) }.getOrElse { LocalDate.now() }
    }
    val jump = heatmapState.timelineJump

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("home-activity-section"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = heatmapState.activityTitle,
                color = colors.inkMuted,
                style = AppTypography.eyebrow,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f)
                    .testTag("home-activity-title")
            )
            Spacer(modifier = Modifier.width(8.dp))
            Row(
                modifier = Modifier
                    .alpha(if (jump.enabled) 1f else 0.35f)
                    .clip(RoundedCornerShape(DirectionBRadii.chip))
                    .clickable(
                        enabled = jump.enabled,
                        role = Role.Button,
                        onClick = onJumpToTimeline
                    )
                    .padding(horizontal = 4.dp, vertical = 2.dp)
                    .testTag("home-timeline-jump-button"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = jump.label,
                    color = if (jump.enabled) colors.vermilion else colors.inkMuted,
                    style = AppTypography.eyebrowBold,
                    maxLines = 1
                )
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = if (jump.enabled) colors.vermilion else colors.inkMuted,
                    modifier = Modifier.size(16.dp)
                )
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = colors.surface,
            shape = RoundedCornerShape(DirectionBRadii.card),
            border = BorderStroke(DirectionBRadii.hairline, colors.rule),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp
        ) {
            if (heatmapState.activityEntries.isEmpty()) {
                val emptyCopy = if (heatmapState.selectedDayIso != null) {
                    "No verified entries on this day"
                } else {
                    "No verified transactions yet"
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp, horizontal = 16.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = emptyCopy,
                        color = colors.inkMuted,
                        style = AppTypography.monoBody,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.testTag("home-activity-empty")
                    )
                }
            } else {
                Column(modifier = Modifier.fillMaxWidth()) {
                    heatmapState.activityEntries.forEachIndexed { idx, tx ->
                        val txCurrency = tx.resolvedCurrency(heatmapState.primaryCurrency)
                        val signedAmount = if (tx.type == TransactionType.CREDIT) {
                            tx.amount
                        } else {
                            -tx.amount
                        }
                        val amountText = CashFlowFormatters.formatAmount(
                            amount = signedAmount,
                            currencyCode = txCurrency,
                            signed = true
                        )
                        val accountDisplay = tx.accountLabel?.takeIf(String::isNotBlank)
                            ?.let(::getAccountShortLabel)
                            ?: "Unassigned"
                        val timeText = CashFlowHeatmapMath.formatActivityTimestamp(
                            epochMillis = tx.date,
                            today = today
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(
                                    role = Role.Button,
                                    onClick = { onTransactionClick(tx) }
                                )
                                .padding(horizontal = 14.dp, vertical = 12.dp)
                                .testTag("home-activity-row-${tx.id}"),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = tx.merchant,
                                    color = colors.inkPrimary,
                                    style = MaterialTheme.typography.bodyMedium.copy(
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "$accountDisplay · $timeText",
                                    color = colors.inkMuted,
                                    style = AppTypography.timestamp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = amountText,
                                color = if (tx.type == TransactionType.CREDIT) {
                                    colors.green
                                } else {
                                    colors.inkPrimary
                                },
                                style = AppTypography.amountCompact.copy(fontSize = 13.sp),
                                maxLines = 1,
                                softWrap = false
                            )
                        }

                        if (idx < heatmapState.activityEntries.lastIndex) {
                            HorizontalDivider(
                                thickness = DirectionBRadii.hairline,
                                color = colors.rule
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeTransactionDetailSheet(
    transaction: Transaction,
    primaryCurrency: String,
    onDismiss: () -> Unit
) {
    val colors = PocketFinancerTheme.colors
    val currencyCode = transaction.resolvedCurrency(primaryCurrency)
    val isCredit = transaction.type == TransactionType.CREDIT
    val signedAmount = CashFlowFormatters.formatAmount(
        amount = if (isCredit) transaction.amount else -transaction.amount,
        currencyCode = currencyCode,
        signed = true
    )
    val timestampText = remember(transaction.date) {
        Instant.ofEpochMilli(transaction.date)
            .atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("EEE, dd MMM yyyy · HH:mm", Locale.US))
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = colors.canvas,
        contentColor = colors.inkPrimary,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(vertical = 10.dp)
                    .width(40.dp)
                    .height(4.dp)
                    .background(colors.ruleStrong, CircleShape)
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "VERIFIED LEDGER RECEIPT",
                    color = colors.inkMuted,
                    style = AppTypography.eyebrowBold
                )
                Box(
                    modifier = Modifier
                        .size(36.dp)
                        .clip(RoundedCornerShape(DirectionBRadii.chip))
                        .background(colors.surface)
                        .border(
                            BorderStroke(DirectionBRadii.hairline, colors.rule),
                            RoundedCornerShape(DirectionBRadii.chip)
                        )
                        .clickable(role = Role.Button, onClick = onDismiss)
                        .semantics { contentDescription = "Close receipt" },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Close,
                        contentDescription = null,
                        tint = colors.inkPrimary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = colors.surface,
                shape = RoundedCornerShape(DirectionBRadii.card),
                border = BorderStroke(DirectionBRadii.hairline, colors.rule),
                tonalElevation = 0.dp,
                shadowElevation = 0.dp
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Text(
                        text = if (isCredit) "CREDIT · INFLOW" else "DEBIT · OUTFLOW",
                        color = if (isCredit) colors.green else colors.vermilion,
                        style = AppTypography.eyebrowBold
                    )
                    Text(
                        text = signedAmount,
                        color = if (isCredit) colors.green else colors.inkPrimary,
                        style = AppTypography.amountHero
                    )
                    Text(
                        text = transaction.merchant,
                        color = colors.inkPrimary,
                        style = MaterialTheme.typography.titleSmall
                    )
                }
            }

            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = colors.surface,
                shape = RoundedCornerShape(DirectionBRadii.row),
                border = BorderStroke(DirectionBRadii.hairline, colors.rule),
                tonalElevation = 0.dp,
                shadowElevation = 0.dp
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    ReceiptMetaRow(
                        label = "Account",
                        value = transaction.accountLabel?.takeIf(String::isNotBlank) ?: "Unassigned"
                    )
                    HorizontalDivider(thickness = DirectionBRadii.hairline, color = colors.rule)
                    ReceiptMetaRow(label = "Timestamp", value = timestampText)
                }
            }

            if (transaction.rawMessage.isNotBlank()) {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    color = colors.surface,
                    shape = RoundedCornerShape(DirectionBRadii.row),
                    border = BorderStroke(DirectionBRadii.hairline, colors.rule),
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = "SOURCE SMS · LOCAL EVIDENCE",
                            color = colors.inkMuted,
                            style = AppTypography.eyebrow
                        )
                        if (transaction.sender.isNotBlank()) {
                            Text(
                                text = "from ${transaction.sender}",
                                color = colors.inkMuted,
                                style = AppTypography.timestamp
                            )
                        }
                        Text(
                            text = transaction.rawMessage,
                            color = colors.inkPrimary,
                            style = AppTypography.monoBody
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReceiptMetaRow(label: String, value: String) {
    val colors = PocketFinancerTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = colors.inkMuted,
            style = MaterialTheme.typography.bodySmall
        )
        Text(
            text = value,
            color = colors.inkPrimary,
            style = AppTypography.monoBody,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

internal fun historicalTelemetryTargetIsCurrent(
    requestedTarget: SmsProcessingTarget.Historical,
    currentRunId: String?,
    currentCandidateKey: String?
): Boolean =
    requestedTarget.runId == currentRunId &&
        requestedTarget.candidateKey == currentCandidateKey

internal fun manualTelemetryTargetIsCurrent(
    target: SmsProcessingTarget,
    state: HomeSyncState
): Boolean = when (target) {
    is SmsProcessingTarget.Automatic -> false
    is SmsProcessingTarget.ManualRecent ->
        state.ownsManualProcessingTarget(target)
    is SmsProcessingTarget.ManualResult ->
        state.queue.any {
            it.id == target.candidateKey && it.status != "syncing"
        }
    is SmsProcessingTarget.Historical -> false
}

internal fun automaticTelemetryTargetIsCurrent(
    requestedTarget: SmsProcessingTarget.Automatic,
    currentOwner: AutomaticSmsProcessingOwner?
): Boolean = currentOwner?.candidateKey == requestedTarget.candidateKey &&
    currentOwner.claimToken == requestedTarget.claimToken

@Composable
private fun UnconfirmedPrimaryCurrencyBanner(
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = PocketFinancerTheme.colors
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenSettings),
        color = colors.vermilionSoft.compositeOver(colors.surface),
        shape = RoundedCornerShape(DirectionBRadii.row),
        border = BorderStroke(DirectionBRadii.hairline, colors.vermilion.copy(alpha = 0.35f)),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "PRIMARY CURRENCY UNCONFIRMED",
                    color = colors.vermilion,
                    style = AppTypography.eyebrowBold
                )
                Text(
                    text = "Confirm your primary currency in Settings before automatic extraction.",
                    color = colors.inkPrimary,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Settings →",
                color = colors.vermilion,
                style = AppTypography.eyebrowBold,
                maxLines = 1
            )
        }
    }
}

/**
 * Stops high-frequency telemetry collection with the UI lifecycle and clears
 * the Compose holder immediately on STOP so raw SMS/model output is not kept
 * by an inactive composition.
 */
@Composable
internal fun <T> Flow<T?>.collectSensitiveNullableState(): State<T?> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState<T?>(
        initialValue = null,
        this,
        lifecycle
    ) {
        collectNullableStateWhileStarted(
            lifecycle = lifecycle,
            source = this@collectSensitiveNullableState,
            publish = { value = it }
        )
    }
}

@Composable
internal fun <T : Any> Flow<T>.collectSensitiveManualState(): State<T?> {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    return produceState<T?>(
        initialValue = null,
        this,
        lifecycle
    ) {
        collectSensitiveStateWhileStarted(
            lifecycle = lifecycle,
            source = this@collectSensitiveManualState,
            publish = { value = it }
        )
    }
}

internal suspend fun <T> collectNullableStateWhileStarted(
    lifecycle: Lifecycle,
    source: Flow<T?>,
    publish: (T?) -> Unit
) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
        try {
            source.collect { publish(it) }
        } finally {
            publish(null)
        }
    }
}

internal suspend fun <T : Any> collectSensitiveStateWhileStarted(
    lifecycle: Lifecycle,
    source: Flow<T>,
    publish: (T?) -> Unit
) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
        try {
            source.collect { publish(it) }
        } finally {
            publish(null)
        }
    }
}

@Composable
private fun SetupImportCard(
    state: SetupImportState,
    isCancelling: Boolean,
    isFinishing: Boolean,
    isPreparingModel: Boolean,
    modelUpgradeRunning: Boolean,
    automaticProcessingEnabled: Boolean,
    setupActionsEnabled: Boolean,
    downloadState: ModelDownloader.DownloadState,
    onAction: (SetupCardAction) -> Unit,
    onHowThisWorks: () -> Unit
) {
    val colors = PocketFinancerTheme.colors
    val model = setupImportCardModel(
        state = state,
        automaticProcessingEnabled = automaticProcessingEnabled,
        isCancelling = isCancelling,
        isFinishing = isFinishing,
        isPreparingModel = isPreparingModel,
        modelUpgradeRunning = modelUpgradeRunning
    )
    val isAlertTone = state.status in setOf(
        SetupImportStatus.PERMISSION_NEEDED,
        SetupImportStatus.FAILED
    )
    val containerColor = if (isAlertTone) {
        colors.vermilionSoft.compositeOver(colors.surface)
    } else {
        colors.surface
    }
    val borderColor = if (isAlertTone) {
        colors.vermilion.copy(alpha = 0.35f)
    } else {
        colors.rule
    }
    val iconTint = if (isAlertTone) colors.vermilion else colors.inkPrimary

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .semantics {
                liveRegion = LiveRegionMode.Polite
                stateDescription = "${model.title}. ${model.body}"
            },
        shape = RoundedCornerShape(DirectionBRadii.card),
        color = containerColor,
        border = BorderStroke(DirectionBRadii.hairline, borderColor),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = model.eyebrow,
                    color = if (isAlertTone) colors.vermilion else colors.inkMuted,
                    style = AppTypography.eyebrowBold
                )
                Icon(
                    imageVector = when (state.status) {
                        SetupImportStatus.PERMISSION_NEEDED -> Icons.Rounded.Lock
                        SetupImportStatus.DOWNLOADING -> Icons.Rounded.Download
                        SetupImportStatus.SCANNING -> Icons.Rounded.Search
                        SetupImportStatus.PROCESSING -> Icons.Rounded.Memory
                        SetupImportStatus.READY,
                        SetupImportStatus.READY_NO_HISTORY -> Icons.Rounded.Verified
                        SetupImportStatus.FAILED -> Icons.Rounded.ErrorOutline
                        else -> Icons.Rounded.Shield
                    },
                    contentDescription = null,
                    tint = iconTint,
                    modifier = Modifier.size(18.dp)
                )
            }
            Text(
                text = model.title,
                color = colors.inkPrimary,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold)
            )
            Text(
                text = model.body,
                color = colors.inkMuted,
                style = MaterialTheme.typography.bodySmall
            )
            model.evidence?.let { evidence ->
                Text(
                    text = evidence,
                    color = colors.inkPrimary,
                    style = AppTypography.monoBody
                )
            }
            if (model.showProgress) {
                if (state.status == SetupImportStatus.DOWNLOADING) {
                    ModelDownloadProgressPanel(
                        downloadState = downloadState,
                        label = "Downloading the on-device model...",
                        preparingLabel = "Preparing the on-device model download..."
                    )
                } else {
                    LinearProgressIndicator(
                        modifier = Modifier.fillMaxWidth(),
                        color = colors.vermilion,
                        trackColor = colors.surfaceRecessed
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                model.primaryAction?.let { action ->
                    Button(
                        onClick = { onAction(action) },
                        enabled = setupActionsEnabled,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(DirectionBRadii.row),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.inkPrimary,
                            contentColor = colors.canvas
                        )
                    ) {
                        Text(model.primaryLabel.orEmpty())
                    }
                }
                TextButton(
                    onClick = onHowThisWorks,
                    modifier = if (model.primaryAction == null) Modifier.fillMaxWidth() else Modifier
                ) {
                    Text("How this works", color = colors.inkMuted)
                }
            }
        }
    }
}

/**
 * Retained in Direction B styling for manual queue launcher compatibility and
 * existing Compose UI tests.
 */
@Composable
fun RecentSmsScanLauncher(
    syncState: HomeSyncState,
    onStartSync: () -> Unit,
    onOpenQueue: () -> Unit,
    onCheckForUnsynced: () -> Unit
) {
    if (
        syncState.status !in setOf(
            HomeSyncState.Status.IDLE,
            HomeSyncState.Status.DONE
        )
    ) return

    val colors = PocketFinancerTheme.colors
    val pendingCount = syncState.queue.count { it.status == "pending" }
    val hasQueue = syncState.queue.isNotEmpty()

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = RoundedCornerShape(DirectionBRadii.card),
        color = colors.surface,
        border = BorderStroke(DirectionBRadii.hairline, colors.rule),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .background(colors.surfaceRecessed, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (pendingCount > 0) {
                            Icons.Rounded.MarkEmailUnread
                        } else {
                            Icons.Default.Refresh
                        },
                        contentDescription = null,
                        tint = colors.inkPrimary,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "MANUAL SMS SCAN",
                        color = colors.inkMuted,
                        style = AppTypography.eyebrow
                    )
                    Text(
                        text = if (pendingCount > 0) {
                            "$pendingCount eligible " +
                                if (pendingCount == 1) "message is ready" else "messages are ready"
                        } else {
                            "Check for recent eligible alerts"
                        },
                        color = colors.inkPrimary,
                        style = AppTypography.bodyMediumBold
                    )
                    Text(
                        text = if (pendingCount > 0) {
                            "Review the queue or process it entirely on this device."
                        } else {
                            "Look for recent messages that have not been processed yet."
                        },
                        color = colors.inkMuted,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            if (hasQueue) {
                OutlinedButton(
                    onClick = onOpenQueue,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(DirectionBRadii.row),
                    border = BorderStroke(DirectionBRadii.hairline, colors.ruleStrong),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = colors.inkPrimary)
                ) {
                    Text("Review queue")
                }
            }
            if (pendingCount > 0) {
                Button(
                    onClick = onStartSync,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(DirectionBRadii.row),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.inkPrimary,
                        contentColor = colors.canvas
                    )
                ) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Process messages")
                }
            } else {
                Button(
                    onClick = onCheckForUnsynced,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp),
                    shape = RoundedCornerShape(DirectionBRadii.row),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.inkPrimary,
                        contentColor = colors.canvas
                    )
                ) {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Scan recent messages")
                }
            }
        }
    }
}

private fun getAccountShortLabel(label: String?): String {
    if (label.isNullOrBlank()) return "Unassigned"
    val parts = label.trim().split(Regex("\\s+"))
    val firstWord = parts.firstOrNull().orEmpty()
    val shortBank = if (firstWord.length <= 5) {
        firstWord.uppercase(Locale.ROOT)
    } else {
        firstWord.take(4).uppercase(Locale.ROOT)
    }
    val digits = Regex("\\d{4}$").find(label)?.value.orEmpty()
    return if (digits.isNotEmpty()) "$shortBank ··$digits" else label.trim()
}

internal fun selectedPeriodEmptyMessage(
    selectedPeriod: String,
    totalTransactionCount: Int,
    setupStatus: SetupImportStatus,
    setupFinishing: Boolean = false,
    automaticProcessingEnabled: Boolean =
        AutomaticProcessingPreferences.DEFAULT_ENABLED
): String {
    if (totalTransactionCount > 0) {
        return "No spending transactions in the selected ${selectedPeriod.lowercase()} period"
    }
    if (setupFinishing) {
        return "No transactions yet. Finishing local setup; the setup card shows current progress."
    }
    return when (setupStatus) {
        SetupImportStatus.PERMISSION_NEEDED ->
            "SMS access is off. Restore it to discover transaction alerts."
        SetupImportStatus.NOT_STARTED,
        SetupImportStatus.DOWNLOADING,
        SetupImportStatus.SCANNING,
        SetupImportStatus.PROCESSING,
        SetupImportStatus.PAUSED ->
            "No transactions yet. The setup card shows what remains."
        SetupImportStatus.FAILED ->
            "No transactions were saved. The setup card explains what needs attention."
        SetupImportStatus.READY_NO_HISTORY ->
            if (automaticProcessingEnabled) {
                "No eligible transaction history was found. The next eligible alert will appear here."
            } else {
                "No eligible transaction history was found. Pocket Financer will not process new alerts automatically; scan manually or turn automatic SMS processing on."
            }
        SetupImportStatus.READY ->
            "No saved spending transactions in this period."
    }
}

@Composable
fun ModelUpgradeBanner(
    recommendation: ModelUpgradeRecommendation,
    onUpgrade: () -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit
) {
    val recSlm = recommendation.recommendedSlm ?: return
    val colors = PocketFinancerTheme.colors
    val ds = recommendation.downloadState
    val wasCancelled =
        !recommendation.isRunning &&
            recommendation.statusMessage == "Cancelled"
    val eyebrow = if (recommendation.isDebugEmulatorOverride) {
        "DEBUG EMULATOR UPGRADE TEST"
    } else {
        "ACCURACY UPGRADE AVAILABLE"
    }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(DirectionBRadii.card),
        color = colors.surface,
        border = BorderStroke(DirectionBRadii.hairline, colors.rule),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .background(colors.surfaceRecessed, CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = colors.inkPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                    Text(
                        text = eyebrow,
                        color = colors.inkMuted,
                        style = AppTypography.eyebrowBold
                    )
                }

                if (!recommendation.isRunning) {
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = "Dismiss model upgrade",
                            tint = colors.inkMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = if (recommendation.isDebugEmulatorOverride) {
                        "Test ${recSlm.name} on this emulator"
                    } else {
                        "Improve accuracy with ${recSlm.name}"
                    },
                    color = colors.inkPrimary,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold)
                )
                Text(
                    text = if (recommendation.isDebugEmulatorOverride) {
                        "This debug emulator has enough RAM and storage to exercise the larger-model flow (~${"%.1f".format(recSlm.sizeGb)} GB). Inference may be slower than on an accelerated phone."
                    } else {
                        "Your phone supports a higher quality local AI model (~${"%.1f".format(recSlm.sizeGb)} GB) that can improve transaction extraction accuracy."
                    },
                    color = colors.inkMuted,
                    style = MaterialTheme.typography.bodySmall
                )
            }

            if (wasCancelled) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceRecessed, RoundedCornerShape(DirectionBRadii.row))
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.PauseCircle,
                        contentDescription = null,
                        tint = colors.inkMuted,
                        modifier = Modifier.size(16.dp)
                    )
                    Text(
                        text = "Upgrade canceled. Downloaded progress is kept for when you resume.",
                        color = colors.inkMuted,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            recommendation.error
                ?.takeIf { !recommendation.isRunning }
                ?.let { error ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                colors.vermilionSoft.compositeOver(colors.surface),
                                RoundedCornerShape(DirectionBRadii.row)
                            )
                            .padding(12.dp),
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Warning,
                            contentDescription = null,
                            tint = colors.vermilion,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = error,
                            color = colors.inkPrimary,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }

            if (recommendation.isDownloading && !recommendation.isCancelling) {
                ModelDownloadProgressPanel(
                    downloadState = ds,
                    preparingLabel = "Preparing model upgrade download..."
                )
            } else if (recommendation.isRunning) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.surfaceRecessed, RoundedCornerShape(DirectionBRadii.row))
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = colors.vermilion,
                        trackColor = colors.rule
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = when {
                                recommendation.isCancelling -> "Cancelling model upgrade..."
                                recommendation.isApplying -> "Activating model..."
                                else -> "Preparing model upgrade..."
                            },
                            color = colors.inkPrimary,
                            style = AppTypography.bodySmallBold
                        )
                        Text(
                            text = recommendation.statusMessage
                                ?: when {
                                    recommendation.isCancelling ->
                                        "Waiting for model work to stop safely."
                                    recommendation.isApplying ->
                                        "Validating the download and safely switching models."
                                    else ->
                                        "Starting the background download service."
                                },
                            color = colors.inkMuted,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            } else {
                recommendation.startBlockedMessage?.let { message ->
                    Text(
                        text = message,
                        color = colors.inkMuted,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = onDismiss) {
                        Text("Later", color = colors.inkMuted)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Button(
                        onClick = onUpgrade,
                        enabled = recommendation.startBlockedMessage == null,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = colors.inkPrimary,
                            contentColor = colors.canvas
                        ),
                        shape = RoundedCornerShape(DirectionBRadii.row)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = when {
                                wasCancelled -> "Resume Upgrade"
                                recommendation.error != null -> "Retry Upgrade"
                                else -> "Upgrade Model"
                            }
                        )
                    }
                }
            }

            if (recommendation.canCancel) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onCancel) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = null,
                            tint = colors.vermilion,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Cancel upgrade", color = colors.vermilion)
                    }
                }
            }
        }
    }
}
