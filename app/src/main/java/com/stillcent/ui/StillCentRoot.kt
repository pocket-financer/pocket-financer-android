package com.stillcent.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.stillcent.pipeline.AutomaticSmsProcessingActivity
import com.stillcent.pipeline.AutomaticSmsProcessingOwner
import com.stillcent.ui.home.HomeScreen
import com.stillcent.ui.home.HomeSyncState
import com.stillcent.ui.home.collectSensitiveManualState
import com.stillcent.ui.home.collectSensitiveNullableState
import com.stillcent.ui.home.historicalTelemetryTargetIsCurrent
import com.stillcent.ui.home.manualTelemetryTargetIsCurrent
import com.stillcent.ui.navigation.DirectionBBottomBar
import com.stillcent.ui.navigation.Screen
import com.stillcent.ui.onboarding.HistoricalSmsProcessingActivity
import com.stillcent.ui.onboarding.OnboardingScreen
import com.stillcent.ui.review.ReviewDetailScreen
import com.stillcent.ui.review.ReviewInboxScreen
import com.stillcent.ui.settings.SettingsScreen
import com.stillcent.ui.smsprocessing.LiveEngineInspectorSheet
import com.stillcent.ui.smsprocessing.SmsPipelinePhase
import com.stillcent.ui.smsprocessing.SmsProcessingTarget
import com.stillcent.ui.smsprocessing.SmsStopUiState
import com.stillcent.ui.smsprocessing.SmsTelemetryPresenter
import com.stillcent.ui.smsprocessing.activeSmsPipelineItem
import com.stillcent.ui.smsprocessing.formatGroundedSelectorOutput
import com.stillcent.ui.smsprocessing.ownsAutomaticProcessingTarget
import com.stillcent.ui.smsprocessing.resolveActiveLiveEngineSummary
import com.stillcent.ui.theme.AppearanceMode
import com.stillcent.ui.theme.StillCentTheme
import com.stillcent.ui.transactions.TransactionsScreen
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

@Composable
fun StillCentRoot(
    appearanceMode: AppearanceMode = AppearanceMode.AUTO
) {
    StillCentTheme(appearanceMode = appearanceMode) {
        val context = LocalContext.current
        val preferences = remember(context) {
            context.getSharedPreferences(
                ".app_settings",
                Context.MODE_PRIVATE
            )
        }
        var onboardingCompleted by remember(preferences) {
            mutableStateOf(preferences.getBoolean("onboarding_completed", false))
        }
        DisposableEffect(preferences) {
            val listener =
                SharedPreferences.OnSharedPreferenceChangeListener { changedPreferences, key ->
                    if (key == "onboarding_completed") {
                        onboardingCompleted = changedPreferences.getBoolean(
                            "onboarding_completed",
                            false
                        )
                    }
                }
            preferences.registerOnSharedPreferenceChangeListener(listener)
            // Re-read after registering so a commit racing with composition
            // cannot leave the shell gate stale.
            onboardingCompleted = preferences.getBoolean(
                "onboarding_completed",
                false
            )
            onDispose {
                preferences.unregisterOnSharedPreferenceChangeListener(listener)
            }
        }

        if (!onboardingCompleted) {
            OnboardingScreen(
                onComplete = { onboardingCompleted = true }
            )
        } else {
            StillCentMainShell()
        }
    }
}

@Composable
private fun StillCentMainShell(
    liveEngineViewModel: RootLiveEngineViewModel = hiltViewModel()
) {
    val navController = rememberNavController()
    val openReviewCount by liveEngineViewModel.openReviewCount.collectAsStateWithLifecycle()
    val aggregateManualSyncState by liveEngineViewModel.manualSyncUiState.collectAsStateWithLifecycle()
    val manualSyncPresentation by liveEngineViewModel.manualSyncPresentation.collectSensitiveManualState()
    val manualStartPending by liveEngineViewModel.manualOperationStartPending.collectAsStateWithLifecycle()
    val historicalRunState by liveEngineViewModel.historicalRunState.collectAsStateWithLifecycle()
    val activeHistoricalCard by liveEngineViewModel.activeHistoricalSmsCard.collectSensitiveNullableState()
    val activeAutomaticCard by liveEngineViewModel.automaticSmsPresentation.collectSensitiveNullableState()

    val renderedManualSyncState = manualSyncPresentation ?: aggregateManualSyncState
    val activeLiveSummary = resolveActiveLiveEngineSummary(
        manualState = renderedManualSyncState,
        manualStartPending = manualStartPending,
        historicalRunId = historicalRunState.runId,
        historicalActivity = activeHistoricalCard,
        historicalCancelling = historicalRunState.isCancelling,
        historicalFinishing = historicalRunState.isFinishing,
        historicalPreparingModel = historicalRunState.isPreparingModel,
        automaticActivity = activeAutomaticCard
    )

    var inspectedTarget by remember { mutableStateOf<SmsProcessingTarget?>(null) }
    var pendingTimelineJumpDay by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(historicalRunState.runId) {
        val current = inspectedTarget
        if (current is SmsProcessingTarget.Historical && current.runId != historicalRunState.runId) {
            inspectedTarget = null
        }
    }

    val openInspector: (SmsProcessingTarget?) -> Unit = { requested ->
        val resolved = requested ?: activeLiveSummary?.target
        if (resolved != null) {
            inspectedTarget = resolved
        }
    }

    val navigateToTransactionsTab: () -> Unit = {
        navController.navigate(Screen.Transactions.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    Scaffold(
        containerColor = StillCentTheme.colors.canvas,
        bottomBar = {
            val navBackStackEntry by navController.currentBackStackEntryAsState()
            val currentDestination = navBackStackEntry?.destination
            val activeTabRoute = Screen.tabs.firstOrNull { tab ->
                currentDestination?.hierarchy?.any { it.route == tab.route } == true
            }?.route

            DirectionBBottomBar(
                currentRoute = activeTabRoute,
                reviewCount = openReviewCount,
                onSelectTab = { screen ->
                    navController.navigate(screen.route) {
                        popUpTo(navController.graph.findStartDestination().id) {
                            saveState = true
                        }
                        launchSingleTop = true
                        restoreState = true
                    }
                }
            )
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = Screen.Home.route,
            modifier = Modifier.padding(innerPadding)
        ) {
            composable(Screen.Home.route) {
                HomeScreen(
                    onNavigateToTab = { tab ->
                        when (tab.lowercase()) {
                            "reviews" -> navController.navigate(Screen.Reviews.route) {
                                launchSingleTop = true
                            }
                            "transactions" -> navigateToTransactionsTab()
                            "settings" -> navController.navigate(Screen.Settings.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                        }
                    },
                    openReviewCount = openReviewCount,
                    activeLiveSummary = activeLiveSummary,
                    onInspectLiveEngine = openInspector,
                    onJumpToTimeline = { isoDate ->
                        pendingTimelineJumpDay = isoDate
                        navigateToTransactionsTab()
                    }
                )
            }
            composable(Screen.Transactions.route) {
                TransactionsScreen(
                    onNavigateToTab = { tab ->
                        when (tab.lowercase()) {
                            "settings" -> navController.navigate(Screen.Settings.route) {
                                popUpTo(navController.graph.findStartDestination().id) {
                                    saveState = true
                                }
                                launchSingleTop = true
                                restoreState = true
                            }
                            "reviews" -> navController.navigate(Screen.Reviews.route) {
                                launchSingleTop = true
                            }
                        }
                    },
                    onOpenReview = { reviewCaseId ->
                        navController.navigate(Screen.ReviewDetail.route(reviewCaseId))
                    },
                    activeLiveSummary = activeLiveSummary,
                    onInspectLiveEngine = openInspector,
                    jumpToDateIso = pendingTimelineJumpDay,
                    onConsumeJumpToDate = { pendingTimelineJumpDay = null }
                )
            }
            composable(Screen.Settings.route) { SettingsScreen() }
            composable(Screen.Reviews.route) {
                ReviewInboxScreen(
                    onOpenReview = { reviewCaseId ->
                        navController.navigate(Screen.ReviewDetail.route(reviewCaseId))
                    },
                    onNavigateBack = { navController.popBackStack() }
                )
            }
            composable(Screen.ReviewDetail.route) { entry ->
                val reviewCaseId = entry.arguments?.getString("reviewCaseId")
                if (reviewCaseId != null) {
                    ReviewDetailScreen(
                        reviewCaseId = reviewCaseId,
                        onNavigateBack = { navController.popBackStack() },
                        onFinished = { navController.popBackStack() }
                    )
                }
            }
        }
    }

    when (val target = inspectedTarget) {
        null -> Unit
        is SmsProcessingTarget.ManualRecent,
        is SmsProcessingTarget.ManualResult -> {
            RootManualLiveInspectorSheet(
                requestedTarget = target,
                stateFlow = liveEngineViewModel.manualSyncTelemetry,
                viewModel = liveEngineViewModel,
                onStop = liveEngineViewModel::stopTarget,
                onTargetExpired = { inspectedTarget = null },
                onClose = {
                    if (target is SmsProcessingTarget.ManualResult) {
                        liveEngineViewModel.resetManualSyncState()
                    }
                    inspectedTarget = null
                }
            )
        }

        is SmsProcessingTarget.Historical -> {
            RootHistoricalLiveInspectorSheet(
                requestedTarget = target,
                runState = historicalRunState,
                currentCandidateKey = activeHistoricalCard?.candidateKey,
                activityFlow = liveEngineViewModel.activeHistoricalSmsTelemetry,
                viewModel = liveEngineViewModel,
                onStop = liveEngineViewModel::stopTarget,
                onClose = { inspectedTarget = null }
            )
        }

        is SmsProcessingTarget.Automatic -> {
            RootAutomaticLiveInspectorSheet(
                requestedTarget = target,
                currentOwner = activeAutomaticCard?.owner,
                activityFlow = liveEngineViewModel.automaticSmsTelemetry,
                viewModel = liveEngineViewModel,
                onClose = { inspectedTarget = null }
            )
        }
    }
}

@Composable
private fun RootManualLiveInspectorSheet(
    requestedTarget: SmsProcessingTarget,
    stateFlow: StateFlow<HomeSyncState>,
    viewModel: RootLiveEngineViewModel,
    onStop: (SmsProcessingTarget) -> Unit,
    onTargetExpired: () -> Unit,
    onClose: () -> Unit
) {
    val syncState by stateFlow.collectSensitiveManualState()
    val currentState = syncState ?: return
    val targetIsCurrent = manualTelemetryTargetIsCurrent(
        target = requestedTarget,
        state = currentState
    )
    LaunchedEffect(
        requestedTarget,
        currentState.activeRunId,
        currentState.status,
        currentState.queue
    ) {
        if (!targetIsCurrent) onTargetExpired()
    }
    if (!targetIsCurrent) return

    val candidate = when (requestedTarget) {
        is SmsProcessingTarget.ManualRecent ->
            currentState.activeSmsPipelineItem()?.takeIf {
                it.id == requestedTarget.candidateKey
            }
        is SmsProcessingTarget.ManualResult ->
            currentState.queue.firstOrNull { it.id == requestedTarget.candidateKey }
        else -> null
    }
    val total = currentState.queue.size.coerceAtLeast(1)
    val position = candidate?.let { item ->
        currentState.queue.indexOfFirst { it.id == item.id }
            .takeIf { it >= 0 }
            ?.plus(1)
    } ?: currentState.currentIndex?.plus(1)?.coerceIn(1, total) ?: 1

    val model = if (candidate != null) {
        val filterLogs = remember(candidate.id, candidate.sender, candidate.body, candidate.status) {
            viewModel.getFilterLogs(candidate)
        }
        val cacheLogs = remember(candidate.id, candidate.sender, candidate.body, candidate.status) {
            viewModel.getKvCacheLogs(candidate)
        }
        val slmPrompt = remember(candidate.id, candidate.sender, candidate.body, candidate.status) {
            viewModel.getSlmPrompt(candidate)
        }
        SmsTelemetryPresenter.manual(
            state = currentState,
            sms = candidate,
            filterLogs = filterLogs,
            cacheLogs = cacheLogs,
            slmPrompt = slmPrompt,
            parseJson = ::formatGroundedSelectorOutput,
            target = requestedTarget
        )
    } else {
        val manualTarget = requestedTarget as? SmsProcessingTarget.ManualRecent ?: return
        val phase = when (currentState.status) {
            HomeSyncState.Status.SCANNING -> SmsPipelinePhase.SCANNING
            HomeSyncState.Status.CANCELLING -> SmsPipelinePhase.STOPPING
            else -> SmsPipelinePhase.PROCESSING
        }
        val stopState = when {
            currentState.activeRunId != manualTarget.runId -> SmsStopUiState.HIDDEN
            currentState.status == HomeSyncState.Status.CANCELLING -> SmsStopUiState.STOPPING
            currentState.status in setOf(
                HomeSyncState.Status.SCANNING,
                HomeSyncState.Status.SYNCING
            ) -> SmsStopUiState.AVAILABLE
            else -> SmsStopUiState.HIDDEN
        }
        SmsTelemetryPresenter.gap(
            target = SmsProcessingTarget.ManualRecent(manualTarget.runId, null),
            phase = phase,
            stopState = stopState,
            title = if (phase == SmsPipelinePhase.SCANNING) {
                "Scanning recent messages"
            } else {
                "Preparing next message"
            }
        )
    }

    key(model.target.candidateKey ?: "root-manual-gap") {
        LiveEngineInspectorSheet(
            model = model,
            position = position,
            total = total,
            onStop = onStop,
            onClose = onClose
        )
    }
}

@Composable
private fun RootHistoricalLiveInspectorSheet(
    requestedTarget: SmsProcessingTarget.Historical,
    runState: RootHistoricalRunState,
    currentCandidateKey: String?,
    activityFlow: Flow<HistoricalSmsProcessingActivity?>,
    viewModel: RootLiveEngineViewModel,
    onStop: (SmsProcessingTarget) -> Unit,
    onClose: () -> Unit
) {
    val targetIsCurrent = historicalTelemetryTargetIsCurrent(
        requestedTarget = requestedTarget,
        currentRunId = runState.runId,
        currentCandidateKey = currentCandidateKey
    )
    LaunchedEffect(requestedTarget, runState.runId, currentCandidateKey) {
        if (!targetIsCurrent) onClose()
    }
    if (!targetIsCurrent) return

    val rawActivity by activityFlow.collectSensitiveNullableState()
    val matchingActivity = rawActivity?.takeIf {
        it.candidateKey == requestedTarget.candidateKey
    }
    val stopState = when {
        runState.isCancelling -> SmsStopUiState.STOPPING
        runState.isFinishing -> SmsStopUiState.COMMIT_UNAVAILABLE
        runState.isCancellationAllowed -> SmsStopUiState.AVAILABLE
        else -> SmsStopUiState.HIDDEN
    }
    val model = if (matchingActivity != null) {
        val filterLogs = remember(matchingActivity.candidateKey, matchingActivity.body) {
            viewModel.filterLogsForBody(matchingActivity.body)
        }
        val slmPrompt = remember(matchingActivity.candidateKey) {
            viewModel.defaultSlmPrompt()
        }
        SmsTelemetryPresenter.historical(
            activity = matchingActivity,
            runId = requestedTarget.runId,
            filterLogs = filterLogs,
            slmPrompt = slmPrompt,
            parseJson = ::formatGroundedSelectorOutput,
            stopState = stopState
        )
    } else {
        SmsTelemetryPresenter.gap(
            target = SmsProcessingTarget.Historical(requestedTarget.runId, null),
            phase = when {
                runState.isCancelling -> SmsPipelinePhase.STOPPING
                runState.isFinishing -> SmsPipelinePhase.FINISHING
                else -> SmsPipelinePhase.PROCESSING
            },
            stopState = stopState
        )
    }

    key(matchingActivity?.candidateKey ?: "root-historical-gap") {
        LiveEngineInspectorSheet(
            model = model,
            position = matchingActivity?.position ?: 1,
            total = matchingActivity?.total ?: 1,
            onStop = onStop,
            onClose = onClose
        )
    }
}

@Composable
private fun RootAutomaticLiveInspectorSheet(
    requestedTarget: SmsProcessingTarget.Automatic,
    currentOwner: AutomaticSmsProcessingOwner?,
    activityFlow: StateFlow<AutomaticSmsProcessingActivity?>,
    viewModel: RootLiveEngineViewModel,
    onClose: () -> Unit
) {
    val ownerMatches = currentOwner != null &&
        currentOwner.claimToken == requestedTarget.claimToken &&
        currentOwner.candidateKey == requestedTarget.candidateKey
    LaunchedEffect(requestedTarget, currentOwner) {
        if (!ownerMatches) onClose()
    }
    if (!ownerMatches) return

    val rawActivity by activityFlow.collectSensitiveNullableState()
    val matchingActivity = rawActivity?.takeIf {
        it.ownsAutomaticProcessingTarget(requestedTarget)
    } ?: return

    val filterLogs = remember(matchingActivity.owner, matchingActivity.body) {
        viewModel.filterLogsForBody(matchingActivity.body)
    }
    val slmPrompt = remember(matchingActivity.owner) {
        viewModel.defaultSlmPrompt()
    }
    val model = SmsTelemetryPresenter.automatic(
        activity = matchingActivity,
        filterLogs = filterLogs,
        slmPrompt = slmPrompt,
        parseJson = ::formatGroundedSelectorOutput,
        target = requestedTarget
    )

    key(matchingActivity.owner) {
        LiveEngineInspectorSheet(
            model = model,
            position = 1,
            total = 1,
            onStop = {},
            onClose = onClose
        )
    }
}
