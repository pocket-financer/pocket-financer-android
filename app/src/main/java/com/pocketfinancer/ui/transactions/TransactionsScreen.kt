package com.pocketfinancer.ui.transactions

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pocketfinancer.data.db.entity.SmsReviewCaseEntity
import com.pocketfinancer.data.model.Account
import com.pocketfinancer.data.model.Transaction
import com.pocketfinancer.data.model.TransactionType
import com.pocketfinancer.data.repository.SmsReviewInboxItem
import com.pocketfinancer.ui.home.CashFlowFormatters
import com.pocketfinancer.ui.home.CashFlowHeatmapMath.resolvedCurrency
import com.pocketfinancer.ui.home.HomeSyncState
import com.pocketfinancer.ui.home.collectSensitiveManualState
import com.pocketfinancer.ui.review.GroundedEditorDraft
import com.pocketfinancer.ui.review.GroundedEditorEngine
import com.pocketfinancer.ui.review.UnifiedGroundedEditorSheet
import com.pocketfinancer.ui.review.formatInboxItemAmount
import com.pocketfinancer.ui.review.reviewReasonSummary
import com.pocketfinancer.ui.smsprocessing.LiveEngineActiveSummary
import com.pocketfinancer.ui.smsprocessing.SmsProcessingTarget
import com.pocketfinancer.ui.smsprocessing.TransactionsLiveEngineRow
import com.pocketfinancer.ui.theme.AppTypography
import com.pocketfinancer.ui.theme.DirectionBRadii
import com.pocketfinancer.ui.theme.PocketFinancerTheme

private fun nativeStageLabel(state: String): String = when (state) {
    "ready" -> "Alert saved"
    "claimed", "analysis_started", "analyzed" -> "Inspecting message"
    "selector_started" -> "Running on-device AI"
    "selector_completed", "validated" -> "Validating details"
    "reconstructed" -> "Matching account"
    "retained_for_review" -> "Ready for review"
    "interrupted" -> "Interrupted — retry available"
    else -> "Processing locally"
}

@Composable
fun TransactionsScreen(
    onNavigateToTab: (String) -> Unit = {},
    onOpenReview: (String) -> Unit = {},
    activeLiveSummary: LiveEngineActiveSummary? = null,
    onInspectLiveEngine: (SmsProcessingTarget?) -> Unit = {},
    jumpToDateIso: String? = null,
    onConsumeJumpToDate: () -> Unit = {},
    viewModel: TransactionsViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val aggregateManualSyncState by viewModel.manualSyncUiState.collectAsStateWithLifecycle()
    val manualSyncPresentation by viewModel.manualSyncPresentation.collectSensitiveManualState()
    val renderedManualSyncState = manualSyncPresentation ?: aggregateManualSyncState
    val colors = PocketFinancerTheme.colors
    val context = LocalContext.current
    var pendingSyncAction by remember { mutableStateOf<(() -> Unit)?>(null) }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        pendingSyncAction?.invoke()
        pendingSyncAction = null
    }
    val requestNotificationThenRun: (() -> Unit) -> Unit = { action ->
        val needsRuntimePermission =
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                ContextCompat.checkSelfPermission(
                    context,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
        if (needsRuntimePermission) {
            pendingSyncAction = action
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            action()
        }
    }

    var isSearching by remember { mutableStateOf(false) }
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()
    var pendingScrollDateIso by remember { mutableStateOf<String?>(null) }

    var editingTransaction by remember { mutableStateOf<Transaction?>(null) }
    var editDraft by remember { mutableStateOf<GroundedEditorDraft?>(null) }
    var editBusy by remember { mutableStateOf(false) }
    var editError by remember { mutableStateOf<String?>(null) }
    var showManualEntrySheet by remember { mutableStateOf(false) }
    var manualEntryBusy by remember { mutableStateOf(false) }
    var manualEntryError by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(isSearching) {
        if (isSearching) {
            focusRequester.requestFocus()
        }
    }
    LaunchedEffect(jumpToDateIso) {
        if (jumpToDateIso != null) {
            isSearching = false
            viewModel.prepareTimelineJumpToDate(jumpToDateIso)
            pendingScrollDateIso = jumpToDateIso
            onConsumeJumpToDate()
        }
    }

    val showPinnedReviews = state.reviewCases.isNotEmpty() && state.searchQuery.isBlank()
    val reviewCardCount = if (showPinnedReviews) 1 else 0

    LaunchedEffect(
        pendingScrollDateIso,
        state.timelineGroups,
        activeLiveSummary,
        state.processingOperations.size,
        reviewCardCount,
        state.activeSegment,
        state.selectedAccountId,
        state.searchQuery,
        state.sortOption
    ) {
        val targetDate = pendingScrollDateIso ?: return@LaunchedEffect
        if (
            state.activeSegment == "All" &&
            state.selectedAccountId == TIMELINE_ALL_ACCOUNTS_FILTER &&
            state.searchQuery.isEmpty() &&
            state.sortOption == SortOption.DATE_DESC
        ) {
            val targetIndex = timelineDateHeaderIndex(
                dateKeys = state.timelineGroups.map { it.isoDate },
                targetIsoDate = targetDate,
                hasLiveSummary = activeLiveSummary != null,
                processingCount = state.processingOperations.size,
                reviewCount = reviewCardCount
            )
            if (targetIndex != null) {
                listState.animateScrollToItem(targetIndex)
                pendingScrollDateIso = null
            }
        }
    }

    val accountsById = remember(state.accounts) { state.accounts.associateBy { it.id } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .testTag("transactions-screen")
    ) {
        // ── Sticky Top Chrome ──
        TransactionsTopChrome(
            isSearching = isSearching,
            searchQuery = state.searchQuery,
            focusRequester = focusRequester,
            directionFilter = state.directionFilter,
            accounts = state.accounts,
            selectedAccountId = state.selectedAccountId,
            hasUnassignedAccounts = state.hasUnassignedAccounts,
            isSyncActive = activeLiveSummary != null,
            onOpenSearch = { isSearching = true },
            onCloseSearch = {
                isSearching = false
                viewModel.updateSearchQuery("")
            },
            onSearchQueryChange = viewModel::updateSearchQuery,
            onSyncClick = {
                if (activeLiveSummary != null) {
                    onInspectLiveEngine(activeLiveSummary.target)
                } else {
                    requestNotificationThenRun { viewModel.triggerRecentSync() }
                }
            },
            onSelectDirection = viewModel::updateDirectionFilter,
            onSelectAccount = viewModel::selectAccount,
            onAddClick = {
                manualEntryError = null
                showManualEntrySheet = true
            }
        )

        val hasPinnedWork =
            activeLiveSummary != null ||
                state.processingOperations.isNotEmpty() ||
                showPinnedReviews

        val showFullEmpty = !hasPinnedWork && shouldShowTransactionsEmptyState(
            hasTransactions = state.timelineGroups.isNotEmpty(),
            hasSyncCard = false,
            syncStatus = renderedManualSyncState.status
        )

        if (showFullEmpty) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f)
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                TimelineEmptyState(
                    hasActiveFilter = state.searchQuery.isNotBlank() ||
                        state.directionFilter != TimelineDirectionFilter.ALL ||
                        state.selectedAccountId != TIMELINE_ALL_ACCOUNTS_FILTER
                )
            }
        } else {
            val timelineTimeLabels = remember(state.timelineGroups) {
                state.timelineGroups
                    .asSequence()
                    .flatMap { group -> group.entries.asSequence() }
                    .map { tx -> TimelineLedgerMath.formatEntryTime(tx.date) }
                    .distinct()
                    .toList()
            }
            val timelineRailWidth = rememberTimelineRailWidth(timelineTimeLabels)

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .fillMaxSize()
                    .weight(1f)
                    .testTag("transactions-timeline-list"),
                contentPadding = PaddingValues(top = 12.dp, bottom = 28.dp)
            ) {
                activeLiveSummary?.let { summary ->
                    item(key = "transactions-live-engine-row") {
                        TransactionsLiveEngineRow(
                            summary = summary,
                            onInspect = onInspectLiveEngine,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                        )
                    }
                }

                if (state.processingOperations.isNotEmpty()) {
                    item(key = "native-processing-header") {
                        Text(
                            text = "QUEUED LOCALLY",
                            style = AppTypography.eyebrowBold,
                            color = colors.inkMuted,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                        )
                    }
                    items(
                        count = state.processingOperations.size,
                        key = { index -> state.processingOperations[index].id }
                    ) { index ->
                        val operation = state.processingOperations[index]
                        Surface(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 4.dp),
                            color = colors.surface,
                            shape = RoundedCornerShape(DirectionBRadii.row),
                            border = BorderStroke(DirectionBRadii.hairline, colors.rule),
                            tonalElevation = 0.dp,
                            shadowElevation = 0.dp
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Text(
                                    text = nativeStageLabel(operation.state),
                                    color = colors.inkPrimary,
                                    style = MaterialTheme.typography.bodySmall.copy(
                                        fontWeight = FontWeight.SemiBold
                                    )
                                )
                                Text(
                                    text = "Saved locally · queued for on-device processing",
                                    style = AppTypography.timestamp,
                                    color = colors.inkMuted
                                )
                            }
                        }
                    }
                }

                if (showPinnedReviews) {
                    item(key = "pinned-needs-review-card") {
                        val inboxItems = state.reviewInboxItems.ifEmpty {
                            state.reviewCases.map { review ->
                                SmsReviewInboxItem(
                                    reviewCase = review,
                                    sender = "",
                                    receiptTimestampEpochMs = review.updatedAt,
                                    direction = null,
                                    amountMinorUnits = null,
                                    currency = null,
                                    counterparty = null
                                )
                            }
                        }
                        PinnedNeedsReviewInboxCard(
                            reviewInboxItems = inboxItems,
                            primaryCurrency = state.primaryCurrency,
                            onOpenReview = onOpenReview,
                            modifier = Modifier.padding(
                                start = 16.dp,
                                end = 16.dp,
                                top = 4.dp,
                                bottom = 12.dp
                            )
                        )
                    }
                }

                if (state.timelineGroups.isEmpty()) {
                    item(key = "timeline-empty-state") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 24.dp, vertical = 48.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            TimelineEmptyState(
                                hasActiveFilter = state.searchQuery.isNotBlank() ||
                                    state.directionFilter != TimelineDirectionFilter.ALL ||
                                    state.selectedAccountId != TIMELINE_ALL_ACCOUNTS_FILTER
                            )
                        }
                    }
                } else {
                    state.timelineGroups.forEach { group ->
                        item(key = "day-header-${group.isoDate}") {
                            DayHeaderRow(
                                dateText = group.heading,
                                currencyTotals = group.currencyTotals,
                                isoDate = group.isoDate,
                                isHighlighted = state.highlightedDateIso == group.isoDate
                            )
                        }
                        item(key = "day-spine-${group.isoDate}") {
                            TimelineDaySpineSection(
                                group = group,
                                accountsById = accountsById,
                                primaryCurrency = state.primaryCurrency,
                                onSelectTransaction = { tx -> viewModel.selectTransaction(tx) },
                                railWidth = timelineRailWidth
                            )
                        }
                    }
                }
            }
        }
    }

    // ── Verified Ledger Receipt Modal Sheet ──
    val selectedTx = state.selectedTransaction
    if (selectedTx != null && editingTransaction == null) {
        VerifiedLedgerReceiptSheet(
            transaction = selectedTx,
            accounts = state.accounts,
            primaryCurrency = state.primaryCurrency,
            onEdit = {
                editingTransaction = selectedTx
                editDraft = GroundedEditorEngine.seedForEdit(
                    transaction = selectedTx,
                    accounts = state.accounts,
                    primaryCurrency = state.primaryCurrency
                )
                editError = null
            },
            onDelete = {
                viewModel.deleteTransaction(selectedTx.id)
            },
            onDismiss = { viewModel.selectTransaction(null) }
        )
    }

    // ── Unified 4-Field Tap-Word Grounded Editor (Edit Mode) ──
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

    if (showManualEntrySheet) {
        ManualTransactionSheet(
            accounts = state.accounts,
            primaryCurrency = state.primaryCurrency,
            isBusy = manualEntryBusy,
            errorMessage = manualEntryError,
            onSave = { amountMinor, currency, type, counterparty, accId, newAccName, occurredAt, note ->
                manualEntryBusy = true
                manualEntryError = null
                viewModel.saveManualTransaction(
                    amountMinorUnits = amountMinor,
                    currencyCode = currency,
                    type = type,
                    counterparty = counterparty,
                    selectedAccountId = accId,
                    newAccountName = newAccName,
                    occurredAtEpochMs = occurredAt,
                    note = note
                ) { ok, err ->
                    manualEntryBusy = false
                    if (ok) {
                        showManualEntrySheet = false
                        manualEntryError = null
                    } else {
                        manualEntryError = err
                    }
                }
            },
            onDismiss = {
                showManualEntrySheet = false
                manualEntryError = null
            }
        )
    }
}

@Composable
internal fun TransactionsTopChrome(
    isSearching: Boolean,
    searchQuery: String,
    focusRequester: FocusRequester,
    directionFilter: TimelineDirectionFilter,
    accounts: List<Account>,
    selectedAccountId: String,
    hasUnassignedAccounts: Boolean,
    isSyncActive: Boolean,
    onOpenSearch: () -> Unit,
    onCloseSearch: () -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onSyncClick: () -> Unit,
    onSelectDirection: (TimelineDirectionFilter) -> Unit,
    onSelectAccount: (String) -> Unit,
    onAddClick: (() -> Unit)? = null
) {
    val colors = PocketFinancerTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.canvas)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (isSearching) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(DirectionBRadii.row))
                        .background(colors.surface)
                        .border(
                            BorderStroke(DirectionBRadii.hairline, colors.rule),
                            RoundedCornerShape(DirectionBRadii.row)
                        )
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .testTag("timeline-search-bar"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Search,
                        contentDescription = null,
                        tint = colors.inkMuted,
                        modifier = Modifier.size(16.dp)
                    )
                    Box(modifier = Modifier.weight(1f)) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = "Counterparty, amount, account…",
                                color = colors.inkMuted,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = onSearchQueryChange,
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodySmall.copy(
                                color = colors.inkPrimary
                            ),
                            cursorBrush = SolidColor(colors.vermilion),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(focusRequester)
                                .testTag("timeline-search-input")
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(24.dp)
                            .clip(CircleShape)
                            .clickable(role = Role.Button, onClick = onCloseSearch)
                            .semantics { contentDescription = "Close search" }
                            .testTag("timeline-search-close"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Close,
                            contentDescription = null,
                            tint = colors.inkMuted,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Transactions",
                            color = colors.inkPrimary,
                            style = AppTypography.titleSmallBold.copy(fontSize = 17.sp),
                            maxLines = 1
                        )
                        Text(
                            text = "CHRONOLOGICAL TIMELINE",
                            color = colors.inkMuted,
                            style = AppTypography.eyebrow,
                            maxLines = 1
                        )
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (onAddClick != null) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(DirectionBRadii.chip))
                                    .background(colors.surface)
                                    .border(
                                        BorderStroke(DirectionBRadii.hairline, colors.rule),
                                        RoundedCornerShape(DirectionBRadii.chip)
                                    )
                                    .clickable(role = Role.Button, onClick = onAddClick)
                                    .semantics { contentDescription = "Add manual transaction" }
                                    .testTag("timeline-add-manual-button"),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Add,
                                    contentDescription = null,
                                    tint = colors.inkPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }

                        Box(
                            modifier = Modifier
                                .size(32.dp)
                                .clip(RoundedCornerShape(DirectionBRadii.chip))
                                .background(colors.surface)
                                .border(
                                    BorderStroke(DirectionBRadii.hairline, colors.rule),
                                    RoundedCornerShape(DirectionBRadii.chip)
                                )
                                .clickable(role = Role.Button, onClick = onOpenSearch)
                                .semantics { contentDescription = "Search transactions" }
                                .testTag("timeline-open-search"),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Search,
                                contentDescription = null,
                                tint = colors.inkPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        }

                        Row(
                            modifier = Modifier
                                .height(32.dp)
                                .clip(RoundedCornerShape(DirectionBRadii.chip))
                                .background(colors.surface)
                                .border(
                                    BorderStroke(
                                        DirectionBRadii.hairline,
                                        if (isSyncActive) colors.vermilion else colors.rule
                                    ),
                                    RoundedCornerShape(DirectionBRadii.chip)
                                )
                                .clickable(role = Role.Button, onClick = onSyncClick)
                                .padding(horizontal = 10.dp)
                                .testTag("timeline-sync-button"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Sync,
                                contentDescription = null,
                                tint = if (isSyncActive) colors.vermilion else colors.inkPrimary,
                                modifier = Modifier.size(14.dp)
                            )
                            Text(
                                text = "Sync",
                                color = if (isSyncActive) colors.vermilion else colors.inkPrimary,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium
                                ),
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            // ── Single Horizontal Filter Strip: Direction | Accounts ──
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .testTag("timeline-filter-strip"),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TimelineDirectionFilter.entries.forEach { dir ->
                    TimelineFilterPill(
                        label = dir.label,
                        isSelected = directionFilter == dir,
                        onClick = { onSelectDirection(dir) },
                        testTag = "timeline-dir-${dir.name.lowercase()}"
                    )
                }

                Box(
                    modifier = Modifier
                        .padding(horizontal = 2.dp)
                        .width(DirectionBRadii.hairline)
                        .height(16.dp)
                        .background(colors.ruleStrong)
                )

                TimelineFilterPill(
                    label = "All Accounts",
                    isSelected = selectedAccountId == TIMELINE_ALL_ACCOUNTS_FILTER,
                    onClick = { onSelectAccount(TIMELINE_ALL_ACCOUNTS_FILTER) },
                    testTag = "timeline-acc-all"
                )

                accounts.forEach { acc ->
                    TimelineFilterPill(
                        label = TimelineLedgerMath.formatAccountChipLabel(acc),
                        isSelected = selectedAccountId == acc.id,
                        onClick = { onSelectAccount(acc.id) },
                        testTag = "timeline-acc-${acc.id}"
                    )
                }

                if (hasUnassignedAccounts) {
                    TimelineFilterPill(
                        label = "Unassigned",
                        isSelected = selectedAccountId == TIMELINE_UNASSIGNED_ACCOUNT_FILTER,
                        onClick = { onSelectAccount(TIMELINE_UNASSIGNED_ACCOUNT_FILTER) },
                        testTag = "timeline-acc-unassigned"
                    )
                }
            }
        }

        HorizontalDivider(
            thickness = DirectionBRadii.hairline,
            color = colors.rule
        )
    }
}

@Composable
private fun TimelineFilterPill(
    label: String,
    isSelected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val colors = PocketFinancerTheme.colors
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(if (isSelected) colors.inkPrimary else colors.surface)
            .border(
                BorderStroke(
                    DirectionBRadii.hairline,
                    if (isSelected) colors.inkPrimary else colors.rule
                ),
                CircleShape
            )
            .clickable(role = Role.Tab, onClick = onClick)
            .semantics { selected = isSelected }
            .padding(horizontal = 10.dp, vertical = 5.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (isSelected) colors.canvas else colors.inkMuted,
            style = AppTypography.eyebrow.copy(
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
            ),
            maxLines = 1
        )
    }
}

@Composable
internal fun PinnedNeedsReviewCard(
    reviewCases: List<SmsReviewCaseEntity>,
    onOpenReview: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    PinnedNeedsReviewInboxCard(
        reviewInboxItems = reviewCases.map { review ->
            SmsReviewInboxItem(
                reviewCase = review,
                sender = "",
                receiptTimestampEpochMs = review.updatedAt,
                direction = null,
                amountMinorUnits = null,
                currency = null,
                counterparty = null
            )
        },
        primaryCurrency = "INR",
        onOpenReview = onOpenReview,
        modifier = modifier
    )
}

@Composable
internal fun PinnedNeedsReviewInboxCard(
    reviewInboxItems: List<SmsReviewInboxItem>,
    primaryCurrency: String = "INR",
    onOpenReview: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = PocketFinancerTheme.colors
    val headerBg = colors.vermilionSoft.compositeOver(colors.surface)
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("timeline-needs-review-card"),
        color = colors.surface,
        shape = RoundedCornerShape(DirectionBRadii.row),
        border = BorderStroke(DirectionBRadii.hairline, colors.rule),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(headerBg)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(colors.vermilion, CircleShape)
                    )
                    Text(
                        text = "NEEDS REVIEW (${reviewInboxItems.size})",
                        color = colors.vermilion,
                        style = AppTypography.eyebrowBold,
                        maxLines = 1
                    )
                }
                Text(
                    text = "Tap to ground",
                    color = colors.inkMuted,
                    style = AppTypography.timestamp,
                    maxLines = 1
                )
            }

            HorizontalDivider(
                thickness = DirectionBRadii.hairline,
                color = colors.rule
            )

            reviewInboxItems.forEachIndexed { idx, item ->
                val review = item.reviewCase
                val title = item.counterparty?.takeIf { it.isNotBlank() }
                    ?: item.sender.takeIf { it.isNotBlank() }
                    ?: "Saved alert · rev ${review.revision}"
                val amountLabel = formatInboxItemAmount(item, primaryCurrency)
                val reason = reviewReasonSummary(review.reasonCodesJson)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button) { onOpenReview(review.id) }
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("timeline-review-item-${review.id}"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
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
                            text = reason,
                            color = colors.inkMuted,
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = MaterialTheme.typography.bodySmall.fontFamily
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (amountLabel != null) {
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = amountLabel,
                            color = if (item.direction == "credit") {
                                colors.green
                            } else {
                                colors.inkPrimary
                            },
                            style = AppTypography.amountCompact,
                            maxLines = 1
                        )
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Icon(
                        imageVector = Icons.Rounded.ChevronRight,
                        contentDescription = null,
                        tint = colors.vermilion,
                        modifier = Modifier.size(18.dp)
                    )
                }
                if (idx < reviewInboxItems.lastIndex) {
                    HorizontalDivider(
                        thickness = DirectionBRadii.hairline,
                        color = colors.rule
                    )
                }
            }
        }
    }
}

@Composable
fun DayHeaderRow(
    dateText: String,
    debitTotal: Double = 0.0,
    creditTotal: Double = 0.0,
    currencyTotals: List<TimelineDayCurrencyTotal> = if (debitTotal > 0.0 || creditTotal > 0.0) {
        listOf(TimelineDayCurrencyTotal("INR", inflow = creditTotal, outflow = debitTotal))
    } else {
        emptyList()
    },
    isoDate: String = "",
    isHighlighted: Boolean = false
) {
    val colors = PocketFinancerTheme.colors
    val rowBackground = if (isHighlighted) {
        colors.vermilionSoft.compositeOver(colors.surface)
    } else {
        colors.surfaceRecessed
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        HorizontalDivider(
            thickness = DirectionBRadii.hairline,
            color = colors.rule
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (isoDate.isNotEmpty()) {
                        Modifier.testTag("timeline-day-header-$isoDate")
                    } else {
                        Modifier
                    }
                )
                .background(rowBackground)
                .height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isHighlighted) {
                Box(
                    modifier = Modifier
                        .width(3.dp)
                        .fillMaxHeight()
                        .background(colors.vermilion)
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = dateText.uppercase(),
                        color = if (isHighlighted) colors.vermilion else colors.inkPrimary,
                        style = AppTypography.eyebrowBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isHighlighted) {
                        Text(
                            text = "· JUMPED",
                            color = colors.vermilion,
                            style = AppTypography.eyebrowBold,
                            maxLines = 1
                        )
                    }
                }
                Spacer(modifier = Modifier.width(8.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    currencyTotals.forEach { total ->
                        if (total.inflow > 0.0) {
                            Text(
                                text = CashFlowFormatters.formatAmount(
                                    amount = total.inflow,
                                    currencyCode = total.currencyCode,
                                    signed = true
                                ),
                                color = colors.green,
                                style = AppTypography.eyebrow,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                        if (total.outflow > 0.0) {
                            Text(
                                text = CashFlowFormatters.formatAmount(
                                    amount = -total.outflow,
                                    currencyCode = total.currencyCode,
                                    signed = true
                                ),
                                color = colors.inkMuted,
                                style = AppTypography.eyebrow,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }
        }
        HorizontalDivider(
            thickness = DirectionBRadii.hairline,
            color = colors.rule
        )
    }
}

internal val TIMELINE_HORIZONTAL_PADDING = 16.dp
internal val TIMELINE_RAIL_MIN_WIDTH = 56.dp
internal val TIMELINE_PILL_HORIZONTAL_PADDING = 6.dp
internal val TIMELINE_PILL_DOT_SIZE = 6.dp
internal val TIMELINE_PILL_DOT_GAP = 4.dp

internal fun timelineSpineCenterX(railWidth: Dp): Dp =
    TIMELINE_HORIZONTAL_PADDING + railWidth / 2f

@Composable
internal fun rememberTimelineTimeStyle(): TextStyle = AppTypography.timestamp.copy(
    fontSize = 10.sp,
    lineHeight = 12.sp,
    letterSpacing = 0.2.sp,
    fontWeight = FontWeight.Medium
)

@Composable
internal fun rememberTimelineRailWidth(
    timeLabels: List<String>,
    timeStyle: TextStyle = rememberTimelineTimeStyle()
): Dp {
    val textMeasurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val pillChromeWidth = TIMELINE_PILL_HORIZONTAL_PADDING * 2 +
        TIMELINE_PILL_DOT_SIZE +
        TIMELINE_PILL_DOT_GAP +
        4.dp
    return remember(timeLabels, timeStyle, density) {
        val maxTextWidthPx = timeLabels.maxOfOrNull { label ->
            textMeasurer.measure(
                text = label,
                style = timeStyle,
                maxLines = 1,
                softWrap = false
            ).size.width
        } ?: 0
        val measuredPillWidth = with(density) { maxTextWidthPx.toDp() } + pillChromeWidth
        maxOf(TIMELINE_RAIL_MIN_WIDTH, measuredPillWidth)
    }
}

@Composable
internal fun TimelineDaySpineSection(
    group: TimelineDayGroup,
    accountsById: Map<String, Account>,
    primaryCurrency: String,
    onSelectTransaction: (Transaction) -> Unit,
    railWidth: Dp? = null
) {
    val colors = PocketFinancerTheme.colors
    val timeStyle = rememberTimelineTimeStyle()
    val entryTimeTexts = remember(group.entries) {
        group.entries.map { TimelineLedgerMath.formatEntryTime(it.date) }
    }
    val resolvedRailWidth = railWidth ?: rememberTimelineRailWidth(entryTimeTexts, timeStyle)

    // Day-bounded vertical spine: 1dp ruleStrong centered on the time-node rail
    // (16dp start pad + railWidth / 2). Starts beneath the Date Header and terminates at the last entry.
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 14.dp)
            .drawBehind {
                val railX = timelineSpineCenterX(resolvedRailWidth).toPx()
                val topInset = 18.dp.toPx()
                val bottomInset = 18.dp.toPx()
                if (size.height > topInset + bottomInset) {
                    drawLine(
                        color = colors.ruleStrong,
                        start = Offset(railX, topInset),
                        end = Offset(railX, size.height - bottomInset),
                        strokeWidth = DirectionBRadii.hairline.toPx()
                    )
                }
            }
            .padding(
                start = TIMELINE_HORIZONTAL_PADDING,
                end = TIMELINE_HORIZONTAL_PADDING,
                top = 8.dp,
                bottom = 4.dp
            )
            .testTag("timeline-day-spine-${group.isoDate}")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            group.entries.forEachIndexed { index, tx ->
                TimelineEntryRow(
                    transaction = tx,
                    accountDisplay = TimelineLedgerMath.accountDisplayLabel(tx, accountsById),
                    primaryCurrency = primaryCurrency,
                    onClick = { onSelectTransaction(tx) },
                    railWidth = resolvedRailWidth,
                    timeText = entryTimeTexts[index],
                    timeStyle = timeStyle
                )
            }
        }
    }
}

@Composable
internal fun TimelineEntryRow(
    transaction: Transaction,
    accountDisplay: String,
    primaryCurrency: String,
    onClick: () -> Unit,
    railWidth: Dp = TIMELINE_RAIL_MIN_WIDTH,
    timeText: String = TimelineLedgerMath.formatEntryTime(transaction.date),
    timeStyle: TextStyle = rememberTimelineTimeStyle()
) {
    val colors = PocketFinancerTheme.colors
    val isCredit = transaction.type == TransactionType.CREDIT
    val dotColor = if (isCredit) colors.green else colors.vermilion
    val currency = transaction.resolvedCurrency(primaryCurrency)
    val signedAmount = CashFlowFormatters.formatAmount(
        amount = if (isCredit) transaction.amount else -transaction.amount,
        currencyCode = currency,
        signed = true
    )

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("timeline-entry-${transaction.id}"),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // Overlapping Time Node Pill centered over the vertical rail without wrapping or clipping
        Box(
            modifier = Modifier
                .widthIn(min = railWidth)
                .testTag("timeline-time-rail-${transaction.id}"),
            contentAlignment = Alignment.Center
        ) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.canvas)
                    .border(
                        BorderStroke(DirectionBRadii.hairline, colors.rule),
                        RoundedCornerShape(6.dp)
                    )
                    .padding(horizontal = TIMELINE_PILL_HORIZONTAL_PADDING, vertical = 3.dp)
                    .testTag("timeline-time-pill-${transaction.id}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(TIMELINE_PILL_DOT_GAP)
            ) {
                Box(
                    modifier = Modifier
                        .size(TIMELINE_PILL_DOT_SIZE)
                        .background(dotColor, CircleShape)
                )
                Text(
                    text = timeText,
                    color = colors.inkPrimary,
                    style = timeStyle,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Clip
                )
            }
        }

        // Right Compact Surface Card
        Surface(
            modifier = Modifier.weight(1f),
            color = colors.surface,
            shape = RoundedCornerShape(DirectionBRadii.row),
            border = BorderStroke(DirectionBRadii.hairline, colors.rule),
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
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = transaction.merchant,
                            color = colors.inkPrimary,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                        if (transaction.isEdited) {
                            Text(
                                text = "EDITED",
                                color = colors.inkMuted,
                                style = AppTypography.eyebrow.copy(fontSize = 9.sp),
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(colors.surfaceRecessed)
                                    .padding(horizontal = 4.dp, vertical = 1.dp)
                            )
                        }
                    }
                    Text(
                        text = accountDisplay,
                        color = colors.inkMuted,
                        style = AppTypography.timestamp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(10.dp))
                Text(
                    text = signedAmount,
                    color = if (isCredit) colors.green else colors.inkPrimary,
                    style = AppTypography.amountCompact.copy(fontSize = 13.sp),
                    maxLines = 1,
                    softWrap = false
                )
            }
        }
    }
}

@Composable
private fun TimelineEmptyState(hasActiveFilter: Boolean) {
    val colors = PocketFinancerTheme.colors
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.testTag("timeline-empty-copy")
    ) {
        Text(
            text = if (hasActiveFilter) "No matching transactions" else "No verified transactions yet",
            color = colors.inkPrimary,
            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
            textAlign = TextAlign.Center
        )
        Text(
            text = if (hasActiveFilter) {
                "Try clearing your search or account filter."
            } else {
                "Synced bank and payment alerts will appear chronologically here."
            },
            color = colors.inkMuted,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.Center
        )
    }
}

internal fun shouldShowTransactionsEmptyState(
    hasTransactions: Boolean,
    hasSyncCard: Boolean,
    syncStatus: HomeSyncState.Status
): Boolean {
    if (hasTransactions) return false
    if (hasSyncCard) return false
    return syncStatus == HomeSyncState.Status.IDLE
}

internal fun timelineDateHeaderIndex(
    dateKeys: List<String>,
    targetIsoDate: String,
    hasLiveSummary: Boolean,
    processingCount: Int,
    reviewCount: Int
): Int? {
    val groupIndex = dateKeys.indexOf(targetIsoDate)
    if (groupIndex < 0) return null
    var prefixCount = 0
    if (hasLiveSummary) prefixCount += 1
    if (processingCount > 0) prefixCount += 1 + processingCount
    if (reviewCount > 0) prefixCount += reviewCount
    return prefixCount + groupIndex * 2
}
