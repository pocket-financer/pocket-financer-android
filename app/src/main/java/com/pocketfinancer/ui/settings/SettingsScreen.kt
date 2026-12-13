package com.pocketfinancer.ui.settings

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.pocketfinancer.data.repository.ProcessingConfigurationRepository
import com.pocketfinancer.hardware.DeviceCapabilities
import com.pocketfinancer.hardware.SlmTier
import com.pocketfinancer.inference.DownloadOwner
import com.pocketfinancer.inference.SlmRuntimePhase
import com.pocketfinancer.pipeline.DailySyncSchedule
import com.pocketfinancer.pipeline.SmsProcessingMode
import com.pocketfinancer.ui.model.ModelDownloadProgressPanel
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import com.pocketfinancer.ui.theme.AppTypography
import com.pocketfinancer.ui.theme.AppearanceMode
import com.pocketfinancer.ui.theme.DirectionBRadii
import com.pocketfinancer.ui.theme.PocketFinancerTheme

@Composable
fun SettingsScreen(viewModel: SettingsViewModel = hiltViewModel()) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val colors = PocketFinancerTheme.colors
    var advancedExpanded by rememberSaveable { mutableStateOf(false) }
    var showEraseConfirmation by rememberSaveable { mutableStateOf(false) }
    var showMonitoredAppsSheet by rememberSaveable { mutableStateOf(false) }
    var showAccountsSheet by rememberSaveable { mutableStateOf(false) }
    val versionName = remember(context) { viewModel.appVersionName() }

    val smsPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshPermissionHealth()
    }
    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) {
        viewModel.refreshPermissionHealth()
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshPermissionHealth()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    SettingsScreenContent(
        state = state,
        versionName = versionName,
        modelFilePath = viewModel.getModelFilePath(),
        advancedExpanded = advancedExpanded,
        onAdvancedExpandedChange = { advancedExpanded = it },
        onPrimaryCurrencySelected = viewModel::selectPrimaryCurrency,
        onConfirmPrimaryCurrency = viewModel::confirmPrimaryCurrency,
        onAppearanceModeSelected = viewModel::setAppearanceMode,
        onSmsProcessingModeSelected = { mode ->
            viewModel.setSmsProcessingMode(mode)
            if (
                shouldRequestNotificationPermissionForMode(
                    mode = mode,
                    sdkInt = Build.VERSION.SDK_INT,
                    notificationRuntimePermissionGranted =
                        state.notificationRuntimePermissionGranted
                )
            ) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        },
        onDailySyncScheduleSelected = viewModel::setDailySyncSchedule,
        onRequestSmsPermissions = {
            smsPermissionLauncher.launch(
                arrayOf(Manifest.permission.READ_SMS, Manifest.permission.RECEIVE_SMS)
            )
        },
        onRequestNotificationPermission = {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        },
        onOpenAppSettings = {
            context.startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.fromParts("package", context.packageName, null)
                )
            )
        },
        onDownloadSelectedModel = viewModel::downloadSelectedModel,
        onCancelDownload = viewModel::cancelDownload,
        onLoadSelectedModel = viewModel::loadSelectedModel,
        onUnloadModel = viewModel::unloadModel,
        onStartRecommendedUpgrade = viewModel::startRecommendedModelUpgrade,
        onCancelRecommendedUpgrade = viewModel::cancelRecommendedModelUpgrade,
        onRequestErase = { showEraseConfirmation = true },
        onGbnfGrammarChange = viewModel::setGbnfGrammarEnabled,
        onStrictSpanCoordinatesChange = viewModel::setStrictSpanCoordinates,
        onAppNotificationsCaptureChange = viewModel::setAppNotificationsEnabled,
        onBankSmsEnabledChange = viewModel::setBankSmsEnabled,
        onOpenNotificationListenerSettings = {
            context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        },
        onOpenMonitoredApps = {
            viewModel.refreshMonitoredApps()
            showMonitoredAppsSheet = true
        },
        onRequestListenerRebind = viewModel::requestNotificationListenerRebind,
        onResetSensitiveRedactionCount = viewModel::resetSensitiveRedactionDiagnostics,
        onOpenAccountsManagement = { showAccountsSheet = true }
    )

    if (showMonitoredAppsSheet) {
        MonitoredAppsSheet(
            apps = state.monitoredApps,
            onToggleApp = viewModel::setMonitoredAppEnabled,
            onRefreshInstalled = viewModel::refreshMonitoredApps,
            onDismiss = { showMonitoredAppsSheet = false }
        )
    }

    if (showAccountsSheet) {
        AccountsManagementSheet(
            accounts = state.accounts,
            onRenameAccount = viewModel::renameAccount,
            onMergeAccounts = viewModel::mergeAccounts,
            onDismiss = { showAccountsSheet = false }
        )
    }

    if (showEraseConfirmation) {
        AlertDialog(
            onDismissRequest = { showEraseConfirmation = false },
            containerColor = colors.surface,
            titleContentColor = colors.inkPrimary,
            textContentColor = colors.inkMuted,
            title = {
                Text(
                    text = "Erase all local financial data?",
                    style = AppTypography.titleSmallBold
                )
            },
            text = {
                Text(
                    text = "This permanently deletes transactions, accounts, retained source SMS " +
                        "evidence, and setup/import progress from Pocket Financer. Your " +
                        "downloaded on-device AI model stays on this device.",
                    style = MaterialTheme.typography.bodySmall
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showEraseConfirmation = false
                        viewModel.resetOnboarding {
                            (context as? Activity)?.recreate()
                        }
                    },
                    modifier = Modifier.testTag("settings-confirm-erase-button")
                ) {
                    Text(
                        text = "Erase data",
                        color = colors.vermilion,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showEraseConfirmation = false }) {
                    Text(
                        text = "Cancel",
                        color = colors.inkMuted,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        )
    }
}

@Composable
internal fun SettingsScreenContent(
    state: SettingsUiState,
    versionName: String = "0.1.0",
    modelFilePath: String = "",
    advancedExpanded: Boolean = false,
    onAdvancedExpandedChange: (Boolean) -> Unit = {},
    onPrimaryCurrencySelected: (String) -> Unit = {},
    onConfirmPrimaryCurrency: () -> Unit = {},
    onAppearanceModeSelected: (AppearanceMode) -> Unit = {},
    onSmsProcessingModeSelected: (SmsProcessingMode) -> Unit = {},
    onDailySyncScheduleSelected: (Int, Int) -> Unit = { _, _ -> },
    onRequestSmsPermissions: () -> Unit = {},
    onRequestNotificationPermission: () -> Unit = {},
    onOpenAppSettings: () -> Unit = {},
    onDownloadSelectedModel: () -> Unit = {},
    onCancelDownload: () -> Unit = {},
    onLoadSelectedModel: () -> Unit = {},
    onUnloadModel: () -> Unit = {},
    onStartRecommendedUpgrade: () -> Unit = {},
    onCancelRecommendedUpgrade: () -> Unit = {},
    onRequestErase: () -> Unit = {},
    onGbnfGrammarChange: (Boolean) -> Unit = {},
    onStrictSpanCoordinatesChange: (Boolean) -> Unit = {},
    onAppNotificationsCaptureChange: (Boolean) -> Unit = {},
    onBankSmsEnabledChange: (Boolean) -> Unit = {},
    onOpenNotificationListenerSettings: () -> Unit = {},
    onOpenMonitoredApps: () -> Unit = {},
    onRequestListenerRebind: () -> Unit = {},
    onResetSensitiveRedactionCount: () -> Unit = {},
    onOpenAccountsManagement: () -> Unit = {}
) {
    val colors = PocketFinancerTheme.colors
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 14.dp)
            .testTag("settings-screen"),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        // Plain Settings Title (no buzzwords)
        Text(
            text = "Settings",
            color = colors.inkPrimary,
            style = AppTypography.titleSmallBold.copy(fontSize = 18.sp),
            modifier = Modifier.testTag("settings-title")
        )

        // 1. CURRENCY & APPEARANCE
        CurrencyAndAppearanceGroup(
            state = state,
            onPrimaryCurrencySelected = onPrimaryCurrencySelected,
            onConfirmPrimaryCurrency = onConfirmPrimaryCurrency,
            onAppearanceModeSelected = onAppearanceModeSelected
        )

        // 2. ALERT CAPTURE CHANNELS & PERMISSIONS
        SmsAndPermissionsGroup(
            state = state,
            onSmsProcessingModeSelected = onSmsProcessingModeSelected,
            onDailySyncScheduleSelected = onDailySyncScheduleSelected,
            onRequestSmsPermissions = onRequestSmsPermissions,
            onRequestNotificationPermission = onRequestNotificationPermission,
            onOpenAppSettings = onOpenAppSettings,
            onAppNotificationsCaptureChange = onAppNotificationsCaptureChange,
            onBankSmsEnabledChange = onBankSmsEnabledChange,
            onOpenNotificationListenerSettings = onOpenNotificationListenerSettings,
            onOpenMonitoredApps = onOpenMonitoredApps,
            onRequestListenerRebind = onRequestListenerRebind,
            onResetSensitiveRedactionCount = onResetSensitiveRedactionCount
        )

        // ACCOUNTS MANAGEMENT
        DirectionBSettingsSection(title = "ACCOUNTS") {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClick = onOpenAccountsManagement)
                    .padding(14.dp)
                    .testTag("settings-manage-accounts-row"),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Manage Accounts (${state.accounts.size})",
                        color = colors.inkPrimary,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                    Text(
                        text = "Rename accounts or merge duplicate sources",
                        color = colors.inkMuted,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                Text(
                    text = "Manage →",
                    color = colors.vermilion,
                    style = AppTypography.eyebrowBold
                )
            }
        }

        // 3. ON-DEVICE AI
        OnDeviceAiGroup(
            state = state,
            onDownloadSelectedModel = onDownloadSelectedModel,
            onCancelDownload = onCancelDownload,
            onLoadSelectedModel = onLoadSelectedModel,
            onStartRecommendedUpgrade = onStartRecommendedUpgrade,
            onCancelRecommendedUpgrade = onCancelRecommendedUpgrade
        )

        // 4. DATA & PRIVACY
        DataAndPrivacyGroup(
            state = state,
            onErase = onRequestErase
        )

        // 5. ADVANCED DIAGNOSTICS (Collapsed by default)
        AdvancedDiagnostics(
            expanded = advancedExpanded,
            onExpandedChange = onAdvancedExpandedChange
        ) {
            HorizontalDivider(thickness = DirectionBRadii.hairline, color = colors.rule)
            SlmProcessingCard(
                gbnfGrammarEnabled = state.gbnfGrammarEnabled,
                gbnfGrammarError = state.gbnfGrammarError,
                onGbnfGrammarChange = onGbnfGrammarChange,
                strictSpanCoordinates = state.strictSpanCoordinates,
                strictSpanCoordinatesError = state.strictSpanCoordinatesError,
                onStrictSpanCoordinatesChange = onStrictSpanCoordinatesChange
            )
            HorizontalDivider(thickness = DirectionBRadii.hairline, color = colors.rule)
            HardwareDiagnosticsSection(
                deviceInfo = state.deviceInfo,
                hardwareError = state.hardwareError
            )
            HorizontalDivider(thickness = DirectionBRadii.hairline, color = colors.rule)
            LlamaEngineDiagnosticsSection(
                state = state,
                modelFilePath = modelFilePath,
                onDownloadSelectedModel = onDownloadSelectedModel,
                onCancelDownload = onCancelDownload,
                onLoadSelectedModel = onLoadSelectedModel,
                onUnloadModel = onUnloadModel
            )
        }

        // 6. ABOUT
        AboutGroup(versionName = versionName)

        Spacer(modifier = Modifier.height(12.dp))
    }
}

// ═══════════════════════════════════════════════════════════════════════════════
// Group 1: Currency & Appearance
// ═══════════════════════════════════════════════════════════════════════════════

@Composable
private fun CurrencyAndAppearanceGroup(
    state: SettingsUiState,
    onPrimaryCurrencySelected: (String) -> Unit,
    onConfirmPrimaryCurrency: () -> Unit,
    onAppearanceModeSelected: (AppearanceMode) -> Unit
) {
    val colors = PocketFinancerTheme.colors
    var currencyMenuExpanded by remember { mutableStateOf(false) }
    val currencyChanged = state.primaryCurrency != state.confirmedPrimaryCurrency

    DirectionBSettingsSection(title = "CURRENCY & APPEARANCE") {
        // Primary Currency (Explicit two-step confirm)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Primary currency",
                        color = colors.inkPrimary,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                    Text(
                        text = "Used only when an alert has no explicit currency. Existing records keep their original snapshot.",
                        color = colors.inkMuted,
                        style = MaterialTheme.typography.bodySmall.copy(
                            fontSize = 11.sp,
                            lineHeight = 16.sp
                        ),
                        modifier = Modifier.padding(top = 3.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Box {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(DirectionBRadii.chip))
                            .background(colors.surfaceRecessed)
                            .border(
                                BorderStroke(DirectionBRadii.hairline, colors.rule),
                                RoundedCornerShape(DirectionBRadii.chip)
                            )
                            .clickable(role = Role.DropdownList) { currencyMenuExpanded = true }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                            .testTag("settings-currency-picker")
                    ) {
                        Text(
                            text = "${state.primaryCurrency} ▾",
                            color = colors.inkPrimary,
                            style = AppTypography.monoBodyBold.copy(fontSize = 12.sp)
                        )
                    }
                    DropdownMenu(
                        expanded = currencyMenuExpanded,
                        onDismissRequest = { currencyMenuExpanded = false },
                        modifier = Modifier.background(colors.surface)
                    ) {
                        ProcessingConfigurationRepository.SUPPORTED.sorted().forEach { currency ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = currency,
                                        color = if (currency == state.primaryCurrency) {
                                            colors.vermilion
                                        } else {
                                            colors.inkPrimary
                                        },
                                        style = AppTypography.monoBodyBold
                                    )
                                },
                                onClick = {
                                    onPrimaryCurrencySelected(currency)
                                    currencyMenuExpanded = false
                                }
                            )
                        }
                    }
                }
            }

            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (currencyChanged) 1f else 0.65f)
                    .clip(RoundedCornerShape(DirectionBRadii.row))
                    .clickable(
                        enabled = currencyChanged,
                        role = Role.Button,
                        onClick = onConfirmPrimaryCurrency
                    )
                    .testTag("settings-confirm-currency-button"),
                color = if (currencyChanged) colors.inkPrimary else colors.surfaceRecessed,
                shape = RoundedCornerShape(DirectionBRadii.row),
                border = BorderStroke(
                    DirectionBRadii.hairline,
                    if (currencyChanged) colors.inkPrimary else colors.rule
                ),
                tonalElevation = 0.dp,
                shadowElevation = 0.dp
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 9.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (currencyChanged) {
                            "Confirm ${state.primaryCurrency}"
                        } else {
                            "Confirmed ${state.confirmedPrimaryCurrency ?: state.primaryCurrency}"
                        },
                        color = if (currencyChanged) colors.canvas else colors.inkMuted,
                        style = AppTypography.monoBodyBold.copy(fontSize = 12.sp)
                    )
                }
            }

            state.primaryCurrencyError?.let { error ->
                Text(
                    text = error,
                    color = colors.vermilion,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        HorizontalDivider(thickness = DirectionBRadii.hairline, color = colors.rule)

        // Appearance Switcher (Auto | Light | Dark)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Appearance",
                        color = colors.inkPrimary,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                    Text(
                        text = "Paper Light / Carbon Dark",
                        color = colors.inkMuted,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                AppearanceSegmentedControl(
                    selectedMode = state.appearanceMode,
                    onSelectMode = onAppearanceModeSelected
                )
            }
            state.appearanceModeError?.let { error ->
                Text(
                    text = error,
                    color = colors.vermilion,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
internal fun AppearanceSegmentedControl(
    selectedMode: AppearanceMode,
    onSelectMode: (AppearanceMode) -> Unit
) {
    val colors = PocketFinancerTheme.colors
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(DirectionBRadii.chip))
            .background(colors.surfaceRecessed)
            .border(
                BorderStroke(DirectionBRadii.hairline, colors.rule),
                RoundedCornerShape(DirectionBRadii.chip)
            )
            .padding(2.dp)
            .testTag("settings-appearance-control"),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AppearanceMode.entries.forEach { mode ->
            val isSelected = mode == selectedMode
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (isSelected) colors.surface else Color.Transparent)
                    .clickable(role = Role.Tab) { onSelectMode(mode) }
                    .semantics { selected = isSelected }
                    .padding(horizontal = 9.dp, vertical = 5.dp)
                    .testTag("settings-appearance-${mode.name.lowercase()}"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = mode.label,
                    color = if (isSelected) colors.inkPrimary else colors.inkMuted,
                    style = if (isSelected) AppTypography.eyebrowBold else AppTypography.eyebrow,
                    maxLines = 1
                )
            }
        }
    }
}

// ═══════════════════════════════════════════════════════════════════════════════
// Group 2: SMS & Permissions
// ═══════════════════════════════════════════════════════════════════════════════

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SmsAndPermissionsGroup(
    state: SettingsUiState,
    onSmsProcessingModeSelected: (SmsProcessingMode) -> Unit,
    onDailySyncScheduleSelected: (Int, Int) -> Unit,
    onRequestSmsPermissions: () -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onOpenAppSettings: () -> Unit,
    onAppNotificationsCaptureChange: (Boolean) -> Unit = {},
    onBankSmsEnabledChange: (Boolean) -> Unit = {},
    onOpenNotificationListenerSettings: () -> Unit = {},
    onOpenMonitoredApps: () -> Unit = {},
    onRequestListenerRebind: () -> Unit = {},
    onResetSensitiveRedactionCount: () -> Unit = {}
) {
    val colors = PocketFinancerTheme.colors
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var showTimePickerDialog by rememberSaveable { mutableStateOf(false) }
    var is24Hour by remember(context) {
        mutableStateOf(runCatching { DateFormat.is24HourFormat(context) }.getOrDefault(false))
    }
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                is24Hour = runCatching { DateFormat.is24HourFormat(context) }.getOrDefault(false)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    val formattedScheduleTime = remember(state.dailySyncSchedule, is24Hour) {
        formatDailySyncScheduleTime(state.dailySyncSchedule, is24Hour)
    }
    val dailyModeSelected = state.smsProcessingMode == SmsProcessingMode.DAILY_PROMPT
    val needsNotificationAttention =
        !state.notificationPermissionGranted ||
            (dailyModeSelected && !state.dailyPromptNotificationsHealthy)

    DirectionBSettingsSection(title = "ALERT CAPTURE & PERMISSIONS") {
        // Multi-channel toggles: App Notifications & Optional Bank SMS
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "App Notifications",
                        color = colors.inkPrimary,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                    Text(
                        text = if (state.notificationAccessGranted) {
                            if (state.notificationListenerConnected) {
                                "Active · ${state.monitoredApps.count { it.enabled }} monitored apps"
                            } else {
                                "Granted · listener disconnected"
                            }
                        } else {
                            "Notification access not granted yet"
                        },
                        color = if (state.notificationAccessGranted && state.notificationListenerConnected) {
                            colors.green
                        } else {
                            colors.inkMuted
                        },
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp)
                    )
                }
                Switch(
                    checked = state.captureAppNotificationsEnabled,
                    onCheckedChange = onAppNotificationsCaptureChange,
                    modifier = Modifier.testTag("settings-app-notifications-switch")
                )
            }

            if (state.captureAppNotificationsEnabled) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!state.notificationAccessGranted) {
                        DirectionBSecondaryButton(
                            label = "Allow Notification Access",
                            onClick = onOpenNotificationListenerSettings,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings-notification-access-button")
                        )
                    } else if (!state.notificationListenerConnected) {
                        DirectionBSecondaryButton(
                            label = "Reconnect Alert Listener",
                            onClick = onRequestListenerRebind,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings-reconnect-listener-button")
                        )
                    }
                    DirectionBSecondaryButton(
                        label = "Monitored Apps",
                        onClick = onOpenMonitoredApps,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("settings-monitored-apps-button")
                    )
                }
                if (state.sensitiveRedactionCount > 0) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${state.sensitiveRedactionCount} sensitive alert" +
                                (if (state.sensitiveRedactionCount == 1) "" else "s") +
                                " hidden by Android privacy lock",
                            color = colors.inkMuted,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onResetSensitiveRedactionCount) {
                            Text(
                                text = "Clear",
                                color = colors.inkMuted,
                                style = AppTypography.eyebrow
                            )
                        }
                    }
                }
            }

            HorizontalDivider(thickness = DirectionBRadii.hairline, color = colors.rule)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Bank SMS Alerts (Optional)",
                        color = colors.inkPrimary,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                    Text(
                        text = if (state.bankSmsEnabled) {
                            "Reading bank & card SMS alerts locally"
                        } else {
                            "Off — zero SMS permissions requested"
                        },
                        color = colors.inkMuted,
                        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp)
                    )
                }
                Switch(
                    checked = state.bankSmsEnabled,
                    onCheckedChange = onBankSmsEnabledChange,
                    modifier = Modifier.testTag("settings-bank-sms-switch")
                )
            }
        }

        HorizontalDivider(thickness = DirectionBRadii.hairline, color = colors.rule)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "SMS processing",
                    color = colors.inkPrimary,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                SmsProcessingModeSegmentedControl(
                    selectedMode = state.smsProcessingMode,
                    enabled = !state.automaticProcessingChangeRunning,
                    onSelectMode = onSmsProcessingModeSelected
                )
            }

            Text(
                text = when (state.smsProcessingMode) {
                    SmsProcessingMode.MANUAL ->
                        "Incoming SMS alerts wait quietly until you tap Sync on Home."
                    SmsProcessingMode.DAILY_PROMPT ->
                        "Incoming alerts wait for one daily notification when eligible messages are ready. Tap Sync Now to process locally in the background."
                    SmsProcessingMode.INSTANT ->
                        "Incoming alerts are analyzed automatically as they arrive. Complete valid alerts become transactions; exceptions go to Review."
                },
                color = colors.inkMuted,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 16.sp)
            )

            if (dailyModeSelected) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Daily prompt time",
                            color = colors.inkPrimary,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        )
                        Text(
                            text = "Quiet when no eligible messages are waiting.",
                            color = colors.inkMuted,
                            style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Box(
                        modifier = Modifier
                            .alpha(if (state.automaticProcessingChangeRunning) 0.5f else 1f)
                            .clip(RoundedCornerShape(DirectionBRadii.chip))
                            .background(colors.surfaceRecessed)
                            .border(
                                BorderStroke(DirectionBRadii.hairline, colors.rule),
                                RoundedCornerShape(DirectionBRadii.chip)
                            )
                            .clickable(
                                enabled = !state.automaticProcessingChangeRunning,
                                role = Role.Button
                            ) {
                                showTimePickerDialog = true
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp)
                            .testTag("settings-daily-time-chip")
                    ) {
                        Text(
                            text = formattedScheduleTime,
                            color = colors.inkPrimary,
                            style = AppTypography.monoBodyBold.copy(fontSize = 12.sp)
                        )
                    }
                }
            }

            if (state.automaticProcessingChangeRunning) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(4.dp)
                        .clip(CircleShape),
                    color = colors.vermilion,
                    trackColor = colors.rule
                )
            }
            state.automaticProcessingError?.let { error ->
                Text(
                    text = error,
                    color = colors.vermilion,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }

        HorizontalDivider(thickness = DirectionBRadii.hairline, color = colors.rule)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (state.bankSmsEnabled) {
                PermissionStatusRow("Read messages", state.readSmsPermissionGranted)
                PermissionStatusRow("Receive new alerts", state.receiveSmsPermissionGranted)
            }
            PermissionStatusRow(
                "Background progress notifications",
                state.notificationPermissionGranted
            )
            if (dailyModeSelected) {
                PermissionStatusRow(
                    "Daily sync notifications",
                    state.dailyPromptNotificationsHealthy
                )
            }

            if (state.bankSmsEnabled && !state.smsPermissionGranted) {
                Text(
                    text = "SMS access is incomplete. Historical scans need Read messages; automatic capture needs Receive new alerts.",
                    color = colors.vermilion,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    modifier = Modifier.padding(top = 4.dp)
                )
                DirectionBSecondaryButton(
                    label = "Restore SMS access",
                    onClick = onRequestSmsPermissions,
                    modifier = Modifier.testTag("settings-restore-sms-button")
                )
            }

            if (needsNotificationAttention) {
                Text(
                    text = when {
                        state.notificationPermissionRequired &&
                            !state.notificationRuntimePermissionGranted ->
                            if (dailyModeSelected) {
                                "Allow notifications so Pocket Financer can post your scheduled daily sync prompt and background progress."
                            } else {
                                "Allow notifications so Android can show honest progress when a model download or scan continues in the background."
                            }
                        !state.appNotificationsEnabled ->
                            "Notifications are turned off for Pocket Financer in Android settings. Re-enable them to see background progress and daily prompts."
                        dailyModeSelected && !state.dailyPromptChannelEnabled ->
                            "The Daily Transaction Sync notification channel is turned off. Re-enable it in Android settings to receive daily prompts."
                        !state.progressNotificationChannelEnabled ->
                            "The SMS Transaction Sync notification channel is turned off. Re-enable it in Android settings to see background progress."
                        else ->
                            "Notifications need attention in Android settings."
                    },
                    color = colors.inkMuted,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 16.sp),
                    modifier = Modifier.padding(top = 4.dp)
                )
            }

            if ((state.bankSmsEnabled && !state.smsPermissionGranted) || needsNotificationAttention) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (state.notificationPermissionRequired &&
                        !state.notificationRuntimePermissionGranted
                    ) {
                        DirectionBSecondaryButton(
                            label = "Allow notifications",
                            onClick = onRequestNotificationPermission,
                            modifier = Modifier
                                .weight(1f)
                                .testTag("settings-allow-notifications-button")
                        )
                    }
                    Surface(
                        modifier = Modifier
                            .clip(RoundedCornerShape(DirectionBRadii.row))
                            .clickable(role = Role.Button, onClick = onOpenAppSettings)
                            .testTag("settings-app-settings-button"),
                        color = Color.Transparent,
                        shape = RoundedCornerShape(DirectionBRadii.row),
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp
                    ) {
                        Text(
                            text = "App settings",
                            color = colors.inkMuted,
                            style = AppTypography.monoBody.copy(fontSize = 12.sp),
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 9.dp)
                        )
                    }
                }
            }
        }
    }

    if (showTimePickerDialog) {
        val screenHeightDp = LocalConfiguration.current.screenHeightDp
        var useCompactInput by rememberSaveable(showTimePickerDialog, screenHeightDp) {
            mutableStateOf(shouldDefaultToCompactTimeInput(screenHeightDp))
        }
        val timePickerState = rememberTimePickerState(
            initialHour = state.dailySyncSchedule.hour,
            initialMinute = state.dailySyncSchedule.minute,
            is24Hour = is24Hour
        )
        val timePickerColors = TimePickerDefaults.colors(
            clockDialColor = colors.surfaceRecessed,
            selectorColor = colors.vermilion,
            containerColor = colors.surface,
            periodSelectorBorderColor = colors.rule,
            clockDialSelectedContentColor = Color(0xFFFAF8F4),
            clockDialUnselectedContentColor = colors.inkPrimary,
            periodSelectorSelectedContainerColor = colors.vermilion.copy(alpha = 0.14f),
            periodSelectorUnselectedContainerColor = colors.surfaceRecessed,
            periodSelectorSelectedContentColor = colors.vermilion,
            periodSelectorUnselectedContentColor = colors.inkMuted,
            timeSelectorSelectedContainerColor = colors.vermilion.copy(alpha = 0.14f),
            timeSelectorUnselectedContainerColor = colors.surfaceRecessed,
            timeSelectorSelectedContentColor = colors.vermilion,
            timeSelectorUnselectedContentColor = colors.inkPrimary
        )
        AlertDialog(
            onDismissRequest = { showTimePickerDialog = false },
            containerColor = colors.surface,
            titleContentColor = colors.inkPrimary,
            textContentColor = colors.inkPrimary,
            modifier = Modifier.testTag("settings-daily-time-dialog"),
            title = {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Daily prompt time",
                        style = AppTypography.titleSmallBold
                    )
                    TextButton(
                        onClick = { useCompactInput = !useCompactInput },
                        modifier = Modifier.testTag("settings-daily-time-mode-toggle")
                    ) {
                        Text(
                            text = if (useCompactInput) "Clock" else "Keyboard",
                            color = colors.inkMuted,
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (useCompactInput) {
                        TimeInput(
                            state = timePickerState,
                            colors = timePickerColors
                        )
                    } else {
                        TimePicker(
                            state = timePickerState,
                            colors = timePickerColors
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showTimePickerDialog = false
                        onDailySyncScheduleSelected(
                            timePickerState.hour,
                            timePickerState.minute
                        )
                    },
                    modifier = Modifier.testTag("settings-daily-time-confirm")
                ) {
                    Text(
                        text = "Save",
                        color = colors.vermilion,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { showTimePickerDialog = false }) {
                    Text(
                        text = "Cancel",
                        color = colors.inkMuted,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }
        )
    }
}

internal fun shouldRequestNotificationPermissionForMode(
    mode: SmsProcessingMode,
    sdkInt: Int,
    notificationRuntimePermissionGranted: Boolean
): Boolean =
    (mode == SmsProcessingMode.DAILY_PROMPT || mode == SmsProcessingMode.INSTANT) &&
        sdkInt >= Build.VERSION_CODES.TIRAMISU &&
        !notificationRuntimePermissionGranted

internal fun shouldDefaultToCompactTimeInput(screenHeightDp: Int): Boolean =
    screenHeightDp < 600

@Composable
internal fun SmsProcessingModeSegmentedControl(
    selectedMode: SmsProcessingMode,
    enabled: Boolean,
    onSelectMode: (SmsProcessingMode) -> Unit
) {
    val colors = PocketFinancerTheme.colors
    Row(
        modifier = Modifier
            .alpha(if (enabled) 1f else 0.5f)
            .clip(RoundedCornerShape(DirectionBRadii.chip))
            .background(colors.surfaceRecessed)
            .border(
                BorderStroke(DirectionBRadii.hairline, colors.rule),
                RoundedCornerShape(DirectionBRadii.chip)
            )
            .padding(2.dp)
            .testTag("settings-sms-mode-control"),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        SmsProcessingMode.entries.forEach { mode ->
            val isSelected = mode == selectedMode
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(if (isSelected) colors.surface else Color.Transparent)
                    .clickable(enabled = enabled, role = Role.Tab) { onSelectMode(mode) }
                    .semantics { selected = isSelected }
                    .padding(horizontal = 9.dp, vertical = 5.dp)
                    .testTag("settings-sms-mode-${mode.storageValue}"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = mode.label,
                    color = if (isSelected) colors.inkPrimary else colors.inkMuted,
                    style = if (isSelected) AppTypography.eyebrowBold else AppTypography.eyebrow,
                    maxLines = 1
                )
            }
        }
    }
}

internal fun formatDailySyncScheduleTime(
    schedule: DailySyncSchedule,
    is24Hour: Boolean,
    locale: Locale = Locale.getDefault()
): String {
    val localTime = LocalTime.of(schedule.hour, schedule.minute)
    val pattern = if (is24Hour) "HH:mm" else "h:mm a"
    return localTime.format(DateTimeFormatter.ofPattern(pattern, locale))
}

// ═══════════════════════════════════════════════════════════════════════════════
// Group 3: On-Device AI
// ═══════════════════════════════════════════════════════════════════════════════

@Composable
private fun OnDeviceAiGroup(
    state: SettingsUiState,
    onDownloadSelectedModel: () -> Unit,
    onCancelDownload: () -> Unit,
    onLoadSelectedModel: () -> Unit,
    onStartRecommendedUpgrade: () -> Unit,
    onCancelRecommendedUpgrade: () -> Unit
) {
    val colors = PocketFinancerTheme.colors
    val download = state.downloadState
    val activeDownloadTier = download.artifactFileName?.let { fileName ->
        SlmTier.ALL_TIERS.find { it.modelFile == fileName }
    }

    DirectionBSettingsSection(title = "ON-DEVICE AI") {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val selected = state.selectedSlm
            if (selected == null) {
                Text(
                    text = "No compatible local model is available for this device.",
                    color = colors.vermilion,
                    style = MaterialTheme.typography.bodySmall
                )
                return@Column
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = selected.name,
                    color = colors.inkPrimary,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                val statusLabel = when {
                    state.modelLoaded -> "Ready"
                    download.isComplete -> "Downloaded"
                    download.isDownloading -> "Downloading"
                    else -> "Not prepared"
                }
                Text(
                    text = statusLabel,
                    color = when {
                        state.modelLoaded -> colors.green
                        download.isDownloading -> colors.vermilion
                        else -> colors.inkMuted
                    },
                    style = AppTypography.monoBodyBold.copy(fontSize = 12.sp)
                )
            }

            Text(
                text = "Transaction alerts are interpreted locally on this device. Model downloads start only after you confirm.",
                color = colors.inkMuted,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 16.sp)
            )

            val initialDownload = state.initialSetupDownloadState
            val upgrade = state.upgradeRecommendation
            if (initialDownload != null) {
                ModelDownloadProgressPanel(
                    downloadState = initialDownload,
                    label = "Downloading the first on-device model...",
                    preparingLabel = "Preparing the first on-device model download..."
                )
            } else if (!state.initialSetupModelPrepared) {
                Text(
                    text = "Prepare the first on-device model from Home. The Home setup card keeps size confirmation, background progress, and restart recovery together.",
                    color = colors.inkMuted,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 16.sp)
                )
            } else if (download.isDownloading) {
                val downloadName = activeDownloadTier?.name ?: download.artifactFileName ?: "model"
                ModelDownloadProgressPanel(
                    downloadState = download,
                    label = "Downloading $downloadName...",
                    preparingLabel = "Preparing $downloadName download..."
                )
                DirectionBSecondaryButton(
                    label = if (download.owner == DownloadOwner.SETTINGS) {
                        "Cancel download"
                    } else {
                        "Managed from Home"
                    },
                    enabled = download.owner == DownloadOwner.SETTINGS,
                    onClick = onCancelDownload
                )
            } else if (upgrade.isUpgradeAvailable) {
                RecommendedModelUpgradeSection(
                    state = state,
                    onStartUpgrade = onStartRecommendedUpgrade,
                    onCancelUpgrade = onCancelRecommendedUpgrade
                )
            } else if (!download.isComplete) {
                DirectionBPrimaryButton(
                    label = "Prepare model (${selected.sizeMb} MB)",
                    enabled = !state.runtimeBusy &&
                        !state.flowBusy &&
                        !state.loadingModel &&
                        !state.resetRunning,
                    onClick = onDownloadSelectedModel
                )
            } else if (!state.modelPinnedByUser) {
                DirectionBPrimaryButton(
                    label = if (state.loadingModel) "Loading..." else "Use downloaded model",
                    enabled = state.canLoadModel,
                    onClick = onLoadSelectedModel
                )
            }

            state.modelLoadError?.let { error ->
                Text(
                    text = error,
                    color = colors.vermilion,
                    style = MaterialTheme.typography.bodySmall
                )
            }
        }
    }
}

@Composable
private fun RecommendedModelUpgradeSection(
    state: SettingsUiState,
    onStartUpgrade: () -> Unit,
    onCancelUpgrade: () -> Unit
) {
    val colors = PocketFinancerTheme.colors
    val upgrade = state.upgradeRecommendation
    val target = upgrade.recommendedSlm ?: return
    val wasCancelled = !upgrade.isRunning && upgrade.statusMessage == "Cancelled"

    HorizontalDivider(
        modifier = Modifier.padding(vertical = 4.dp),
        thickness = DirectionBRadii.hairline,
        color = colors.rule
    )
    Text(
        text = "UPDATE AVAILABLE",
        color = colors.vermilion,
        style = AppTypography.eyebrowBold
    )
    Text(
        text = target.name,
        color = colors.inkPrimary,
        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
    )
    Text(
        text = "A higher-quality local model is available (~${"%.1f".format(target.sizeGb)} GB). " +
            "The current model remains active until the download is validated and safely activated.",
        color = colors.inkMuted,
        style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 16.sp)
    )

    when {
        upgrade.isDownloading && !upgrade.isCancelling -> {
            ModelDownloadProgressPanel(
                downloadState = upgrade.downloadState,
                preparingLabel = "Preparing model upgrade download..."
            )
        }
        upgrade.isRunning -> {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(18.dp),
                    strokeWidth = 2.dp,
                    color = colors.vermilion
                )
                Column {
                    Text(
                        text = when {
                            upgrade.isCancelling -> "Cancelling model upgrade..."
                            upgrade.isApplying -> "Activating model..."
                            else -> "Preparing model upgrade..."
                        },
                        color = colors.inkPrimary,
                        style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium)
                    )
                    upgrade.statusMessage?.let { message ->
                        Text(
                            text = message,
                            color = colors.inkMuted,
                            style = AppTypography.timestamp
                        )
                    }
                }
            }
        }
        else -> {
            upgrade.error?.let { error ->
                Text(
                    text = error,
                    color = colors.vermilion,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            upgrade.startBlockedMessage?.let { message ->
                Text(
                    text = message,
                    color = colors.inkMuted,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            DirectionBPrimaryButton(
                label = when {
                    wasCancelled -> "Resume upgrade"
                    upgrade.error != null -> "Retry upgrade"
                    else -> "Download and use update"
                },
                enabled = upgrade.startBlockedMessage == null &&
                    !state.flowBusy &&
                    !state.resetRunning &&
                    !state.loadingModel,
                onClick = onStartUpgrade
            )
        }
    }

    if (upgrade.canCancel) {
        DirectionBSecondaryButton(
            label = "Cancel upgrade",
            onClick = onCancelUpgrade
        )
    }
}

// ═══════════════════════════════════════════════════════════════════════════════
// Group 4: Data & Privacy
// ═══════════════════════════════════════════════════════════════════════════════

@Composable
private fun DataAndPrivacyGroup(
    state: SettingsUiState,
    onErase: () -> Unit
) {
    val colors = PocketFinancerTheme.colors
    val eraseBg = colors.vermilionSoft.compositeOver(colors.surface)

    DirectionBSettingsSection(title = "DATA & PRIVACY") {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                text = "Saved transactions keep the original SMS sender and full message body locally as evidence inside the encrypted database.",
                color = colors.inkPrimary,
                style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp)
            )
            Text(
                text = "Messages rejected as non-transactions are not retained — raw bodies and senders are erased into body-free tombstones. No cloud sync.",
                color = colors.inkMuted,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 16.sp)
            )
        }

        HorizontalDivider(thickness = DirectionBRadii.hairline, color = colors.rule)

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (state.canResetOnboarding) 1f else 0.45f)
                    .clip(RoundedCornerShape(DirectionBRadii.row))
                    .clickable(
                        enabled = state.canResetOnboarding,
                        role = Role.Button,
                        onClick = onErase
                    )
                    .testTag("settings-erase-button"),
                color = eraseBg,
                shape = RoundedCornerShape(DirectionBRadii.row),
                border = BorderStroke(DirectionBRadii.hairline, colors.vermilion),
                tonalElevation = 0.dp,
                shadowElevation = 0.dp
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 11.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (state.resetRunning) {
                            "Erasing..."
                        } else {
                            "Erase all local financial data"
                        },
                        color = colors.vermilion,
                        style = MaterialTheme.typography.labelLarge.copy(
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    )
                }
            }
            if (!state.canResetOnboarding && !state.resetRunning) {
                Text(
                    text = "Erase is available after current model or import work finishes.",
                    color = colors.inkMuted,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp)
                )
            }
        }
    }
}

// ═══════════════════════════════════════════════════════════════════════════════
// Group 5: Advanced Diagnostics (Collapsed Accordion by Default)
// ═══════════════════════════════════════════════════════════════════════════════

@Composable
internal fun AdvancedDiagnostics(
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    expandedContent: @Composable () -> Unit
) {
    val colors = PocketFinancerTheme.colors
    DirectionBSettingsSection(title = "ADVANCED DIAGNOSTICS") {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(role = Role.Button) { onExpandedChange(!expanded) }
                .padding(14.dp)
                .testTag("settings-diagnostics-toggle"),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = if (expanded) "Hide technical details" else "Show technical details",
                    color = colors.inkPrimary,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                )
                Text(
                    text = "Grammar, validation, hardware & llama engine controls",
                    color = colors.inkMuted,
                    style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp),
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = if (expanded) "−" else "+",
                color = colors.vermilion,
                style = AppTypography.titleSmallBold.copy(fontSize = 20.sp)
            )
        }
        if (expanded) {
            expandedContent()
        }
    }
}

@Composable
internal fun SlmProcessingCard(
    gbnfGrammarEnabled: Boolean,
    gbnfGrammarError: String?,
    onGbnfGrammarChange: (Boolean) -> Unit,
    strictSpanCoordinates: Boolean,
    strictSpanCoordinatesError: String?,
    onStrictSpanCoordinatesChange: (Boolean) -> Unit
) {
    val colors = PocketFinancerTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp)
            .testTag("settings-slm-processing"),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            text = "SLM PROCESSING",
            color = colors.inkMuted,
            style = AppTypography.eyebrow.copy(fontSize = 10.sp)
        )
        SettingSwitchRow(
            title = "Use GBNF grammar",
            description = "Constrains output to valid transaction JSON. Changes apply to the next SMS.",
            checked = gbnfGrammarEnabled,
            enabled = true,
            onCheckedChange = onGbnfGrammarChange
        )
        gbnfGrammarError?.let { message ->
            Text(
                text = message,
                color = colors.vermilion,
                style = MaterialTheme.typography.bodySmall
            )
        }
        SettingSwitchRow(
            title = "Strict span coordinate check",
            description = "Require exact model offset indices in SMS. When off, extracted evidence text is verified verbatim.",
            checked = strictSpanCoordinates,
            enabled = true,
            onCheckedChange = onStrictSpanCoordinatesChange
        )
        strictSpanCoordinatesError?.let { message ->
            Text(
                text = message,
                color = colors.vermilion,
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}

@Composable
private fun HardwareDiagnosticsSection(
    deviceInfo: DeviceCapabilities.DeviceInfo?,
    hardwareError: String?
) {
    val colors = PocketFinancerTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp)
            .testTag("settings-hardware-diagnostics"),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = "DEVICE HARDWARE",
            color = colors.inkMuted,
            style = AppTypography.eyebrow.copy(fontSize = 10.sp)
        )
        if (hardwareError != null) {
            Text(hardwareError, color = colors.vermilion, style = MaterialTheme.typography.bodySmall)
            return
        }
        val device = deviceInfo ?: run {
            Text("Reading hardware...", color = colors.inkMuted, style = AppTypography.monoBody)
            return
        }

        InfoRow(
            label = "RAM",
            value = "${"%.1f".format(device.ramGb)} GB",
            badge = ramBadge(device.ramTier)
        )
        device.gpu?.let { gpu ->
            InfoRow(label = "GPU", value = gpu.gpuType)
            if (gpu.renderer.isNotEmpty() && gpu.gpuType != gpu.renderer) {
                LabelValue("Renderer", gpu.renderer)
            }
            LabelValue("OpenGL", gpu.version)
        }
        device.cpu?.let { cpu ->
            val features = buildString {
                append("${cpu.cores} cores · i8mm ")
                append(if (cpu.hasI8mm) "✓" else "✗")
                append(" dotprod ")
                append(if (cpu.hasDotProd) "✓" else "✗")
                append(" fp16 ")
                append(if (cpu.hasFp16) "✓" else "✗")
            }
            InfoRow(label = "CPU", value = features)
            cpu.socModel?.let { LabelValue("SoC", it) }
        } ?: InfoRow(label = "CPU", value = "Could not detect")

        InfoRow(
            label = "Storage",
            value = "${"%.1f".format(device.storage.availableGb)} GB free / ${"%.1f".format(device.storage.totalGb)} GB"
        )
        LabelValue(
            label = "Fits model",
            value = if (device.storage.canFit(DeviceCapabilities.MODEL_SIZE_BYTES)) "YES" else "NO"
        )
    }
}

@Composable
private fun LlamaEngineDiagnosticsSection(
    state: SettingsUiState,
    modelFilePath: String,
    onDownloadSelectedModel: () -> Unit,
    onCancelDownload: () -> Unit,
    onLoadSelectedModel: () -> Unit,
    onUnloadModel: () -> Unit
) {
    val colors = PocketFinancerTheme.colors
    val ds = state.downloadState
    val activeDownloadTier = ds.artifactFileName?.let { fileName ->
        SlmTier.ALL_TIERS.find { it.modelFile == fileName }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(14.dp)
            .testTag("settings-llama-engine"),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(
            text = "LLAMA ENGINE",
            color = colors.inkMuted,
            style = AppTypography.eyebrow.copy(fontSize = 10.sp)
        )
        InfoRow(
            label = "Status",
            value = when {
                state.runtimePhase != SlmRuntimePhase.UNLOADED &&
                    state.runtimePhase != SlmRuntimePhase.READY ->
                    state.runtimePhase.name
                state.loadingModel -> "LOADING..."
                state.runtimePhase == SlmRuntimePhase.READY -> "READY"
                else -> "NOT LOADED"
            },
            valueColor = when (state.runtimePhase) {
                SlmRuntimePhase.ERROR -> colors.vermilion
                SlmRuntimePhase.READY -> colors.green
                else -> colors.inkMuted
            }
        )
        if (state.runtimeQueueDepth > 0) {
            LabelValue("Queue", "${state.runtimeQueueDepth} request(s) waiting")
        }
        state.runtimeActiveOwner?.let { owner ->
            LabelValue("Active owner", owner)
        }
        state.pendingRuntimeAction?.let { pending ->
            LabelValue("Pending", pending)
        }
        state.selectedSlm?.let { slm ->
            InfoRow(label = "Artifact", value = slm.modelFile)
            LabelValue("Size", "${"%.0f".format(slm.sizeMb.toFloat())} MB")
            if (modelFilePath.isNotBlank()) {
                val shortPath = if (modelFilePath.contains("/files/models/")) {
                    ".../models/" + modelFilePath.substringAfter("/files/models/")
                } else {
                    modelFilePath
                }
                LabelValue("Path", shortPath)
            }
        }

        state.runtimeError?.let { error ->
            Text(text = "Runtime: $error", color = colors.vermilion, style = AppTypography.monoBody)
        }
        state.modelLoadError?.takeUnless { it == state.runtimeError }?.let { error ->
            Text(text = error, color = colors.vermilion, style = AppTypography.monoBody)
        }

        if (ds.isDownloading) {
            val downloadName = activeDownloadTier?.name ?: ds.artifactFileName ?: "model"
            ModelDownloadProgressPanel(
                downloadState = ds,
                label = "Downloading $downloadName...",
                preparingLabel = "Preparing $downloadName download..."
            )
            DirectionBSecondaryButton(
                label = if (ds.owner == DownloadOwner.SETTINGS) "Cancel download" else "Managed from Home",
                enabled = ds.owner == DownloadOwner.SETTINGS,
                textColor = colors.vermilion,
                onClick = onCancelDownload
            )
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!state.modelLoaded && !ds.isComplete) {
                    DirectionBSecondaryButton(
                        label = state.selectedSlm?.let { "Download (${it.sizeMb}MB)" } ?: "Download",
                        enabled = state.selectedSlm != null &&
                            !state.runtimeBusy &&
                            !state.flowBusy &&
                            !state.loadingModel &&
                            !state.resetRunning,
                        onClick = onDownloadSelectedModel,
                        modifier = Modifier.weight(1f)
                    )
                }
                DirectionBSecondaryButton(
                    label = if (state.loadingModel) "Loading..." else "Load Model",
                    enabled = state.canLoadModel && !state.modelPinnedByUser,
                    onClick = onLoadSelectedModel,
                    modifier = Modifier.weight(1f)
                )
                DirectionBSecondaryButton(
                    label = "Unload",
                    enabled = state.modelLoaded && state.canUnloadModel,
                    textColor = colors.vermilion,
                    onClick = onUnloadModel,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

// ═══════════════════════════════════════════════════════════════════════════════
// Group 6: About
// ═══════════════════════════════════════════════════════════════════════════════

@Composable
private fun AboutGroup(versionName: String) {
    val colors = PocketFinancerTheme.colors
    DirectionBSettingsSection(title = "ABOUT") {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Pocket Financer",
                    color = colors.inkPrimary,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                )
                Text(
                    text = "v$versionName",
                    color = colors.inkMuted,
                    style = AppTypography.timestamp
                )
            }
            Text(
                text = "Local-first financial ledger. Extraction and storage stay on this device. Network access is used only to download the model you choose.",
                color = colors.inkMuted,
                style = MaterialTheme.typography.bodySmall.copy(fontSize = 11.sp, lineHeight = 16.sp)
            )
        }
    }
}

// ═══════════════════════════════════════════════════════════════════════════════
// Rams Counterbalance Settings Primitives
// ═══════════════════════════════════════════════════════════════════════════════

@Composable
private fun DirectionBSettingsSection(
    title: String,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = PocketFinancerTheme.colors
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Text(
            text = title,
            color = colors.inkMuted,
            style = AppTypography.eyebrow,
            modifier = Modifier.padding(horizontal = 4.dp)
        )
        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = colors.surface,
            shape = RoundedCornerShape(DirectionBRadii.card),
            border = BorderStroke(DirectionBRadii.hairline, colors.rule),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp
        ) {
            Column(modifier = Modifier.fillMaxWidth(), content = content)
        }
    }
}

@Composable
private fun DirectionBPrimaryButton(
    label: String,
    enabled: Boolean = true,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = PocketFinancerTheme.colors
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(DirectionBRadii.row))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        color = colors.inkPrimary,
        shape = RoundedCornerShape(DirectionBRadii.row),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp, horizontal = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = colors.canvas,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DirectionBSecondaryButton(
    label: String,
    enabled: Boolean = true,
    textColor: Color = PocketFinancerTheme.colors.inkPrimary,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = PocketFinancerTheme.colors
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .alpha(if (enabled) 1f else 0.45f)
            .clip(RoundedCornerShape(DirectionBRadii.chip))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        color = colors.surfaceRecessed,
        shape = RoundedCornerShape(DirectionBRadii.chip),
        border = BorderStroke(DirectionBRadii.hairline, colors.rule),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 8.dp, horizontal = 10.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = textColor,
                style = AppTypography.monoBody.copy(
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium
                ),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun PermissionStatusRow(label: String, granted: Boolean) {
    val colors = PocketFinancerTheme.colors
    InfoRow(
        label = label,
        value = if (granted) "Allowed" else "Needs attention",
        valueColor = if (granted) colors.green else colors.vermilion
    )
}

@Composable
private fun SettingSwitchRow(
    title: String,
    description: String,
    checked: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = PocketFinancerTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onCheckedChange
            )
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                color = colors.inkPrimary,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium
                )
            )
            Text(
                text = description,
                color = colors.inkMuted,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontSize = 11.sp,
                    lineHeight = 16.sp
                ),
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Switch(
            checked = checked,
            enabled = enabled,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color(0xFFFAF8F4),
                checkedTrackColor = colors.vermilion,
                checkedBorderColor = colors.vermilion,
                uncheckedThumbColor = colors.surface,
                uncheckedTrackColor = colors.surfaceRecessed,
                uncheckedBorderColor = colors.ruleStrong
            )
        )
    }
}

@Composable
private fun InfoRow(
    label: String,
    value: String,
    badge: Pair<String, Color>? = null,
    valueColor: Color = PocketFinancerTheme.colors.inkPrimary
) {
    val colors = PocketFinancerTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            color = colors.inkMuted,
            style = MaterialTheme.typography.bodySmall.copy(fontSize = 12.sp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = value,
                color = valueColor,
                style = AppTypography.monoBody.copy(fontSize = 11.sp),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            badge?.let { (text, color) ->
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = text,
                    color = color,
                    style = AppTypography.eyebrowBold.copy(fontSize = 10.sp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(color.copy(alpha = 0.14f))
                        .padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
        }
    }
}

@Composable
private fun LabelValue(label: String, value: String) {
    val colors = PocketFinancerTheme.colors
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 1.dp),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        if (label.isNotEmpty()) {
            Text(
                text = label,
                color = colors.inkMuted,
                style = AppTypography.timestamp
            )
            Spacer(modifier = Modifier.width(8.dp))
        }
        Text(
            text = value,
            color = colors.inkMuted,
            style = AppTypography.timestamp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun ramBadge(tier: DeviceCapabilities.RamTier): Pair<String, Color> {
    val colors = PocketFinancerTheme.colors
    return when (tier) {
        DeviceCapabilities.RamTier.OK -> "OK" to colors.green
        DeviceCapabilities.RamTier.WARNING -> "WARNING" to colors.amber
        DeviceCapabilities.RamTier.BLOCKED -> "BLOCKED" to colors.vermilion
    }
}
