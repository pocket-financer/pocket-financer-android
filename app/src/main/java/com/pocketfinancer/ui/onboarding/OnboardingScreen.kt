package com.pocketfinancer.ui.onboarding

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.MarkEmailRead
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.pocketfinancer.data.repository.ProcessingConfigurationRepository
import com.pocketfinancer.ui.theme.AppTypography
import com.pocketfinancer.ui.theme.DirectionBRadii
import com.pocketfinancer.ui.theme.PocketFinancerTheme
import com.pocketfinancer.ui.theme.RamsCounterbalanceMark

@Composable
fun OnboardingScreen(
    onComplete: () -> Unit,
    viewModel: OnboardingViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val context = LocalContext.current
    val colors = PocketFinancerTheme.colors

    LaunchedEffect(state.step) {
        if (state.step == OnboardingStep.COMPLETED) onComplete()
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.checkPermissions()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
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
        viewModel.onPermissionResult(readGranted && receiveGranted)
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.canvas)
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 20.dp)
            .testTag("onboarding-screen"),
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(
            targetState = state.step,
            transitionSpec = { fadeIn().togetherWith(fadeOut()) },
            label = "onboarding_step"
        ) { step ->
            when (step) {
                OnboardingStep.WELCOME -> CalmIntroduction(
                    onContinue = {
                        viewModel.setStep(OnboardingStep.PRIMARY_CURRENCY)
                    }
                )

                OnboardingStep.PRIMARY_CURRENCY -> PrimaryCurrencyStep(
                    selectedCurrency = state.selectedPrimaryCurrency,
                    onCurrencySelected = viewModel::selectPrimaryCurrency,
                    onConfirm = viewModel::confirmPrimaryCurrency
                )

                OnboardingStep.PERMISSIONS -> SmsPermissionStep(
                    deniedCount = state.deniedCount,
                    onRequestPermission = {
                        permissionLauncher.launch(
                            arrayOf(
                                Manifest.permission.READ_SMS,
                                Manifest.permission.RECEIVE_SMS
                            )
                        )
                    },
                    onOpenSettings = {
                        context.startActivity(
                            Intent(
                                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                Uri.parse("package:${context.packageName}")
                            )
                        )
                    },
                    permanentlyDenied = smsPermissionsPermanentlyDenied(
                        context = context,
                        deniedCount = state.deniedCount
                    ),
                    appNotificationsEnabled = state.appNotificationsEnabled,
                    notificationAccessGranted = state.notificationAccessGranted,
                    bankSmsEnabled = state.bankSmsEnabled,
                    onToggleAppNotifications = viewModel::setAppNotificationsEnabled,
                    onToggleBankSms = viewModel::setBankSmsEnabled,
                    onOpenNotificationListenerSettings = {
                        context.startActivity(
                            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                        )
                    },
                    onContinue = viewModel::continueFromPermissions
                )

                // Model work no longer belongs before the app shell. These
                // legacy enum values remain for the existing background
                // manager/model-upgrade state machine.
                OnboardingStep.DOWNLOAD_SLM,
                OnboardingStep.SYNCING,
                OnboardingStep.COMPLETED -> Unit
            }
        }
    }
}

@Composable
internal fun CalmIntroduction(onContinue: () -> Unit) {
    val colors = PocketFinancerTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("onboarding-welcome"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        RamsCounterbalanceMark(size = 56.dp)
        Spacer(Modifier.height(14.dp))
        Text(
            text = "POCKET FINANCER · ON-DEVICE LEDGER",
            color = colors.inkMuted,
            style = AppTypography.eyebrow
        )
        Spacer(Modifier.height(16.dp))
        Text(
            text = "A clear ledger from the alerts you already receive",
            color = colors.inkPrimary,
            style = MaterialTheme.typography.headlineSmall.copy(
                fontWeight = FontWeight.SemiBold,
                lineHeight = 30.sp
            ),
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(12.dp))
        Text(
            text = "Pocket Financer reads eligible bank and payment SMS on this device, explains what it found, and keeps saved transaction evidence encrypted locally.",
            color = colors.inkMuted,
            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 22.sp),
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(28.dp))
        OnboardingPrimaryButton(
            label = "Continue",
            trailingArrow = true,
            onClick = onContinue,
            modifier = Modifier.testTag("onboarding-continue-button")
        )
    }
}

@Composable
internal fun PrimaryCurrencyStep(
    selectedCurrency: String,
    onCurrencySelected: (String) -> Unit,
    onConfirm: () -> Unit
) {
    val colors = PocketFinancerTheme.colors
    var expanded by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("onboarding-currency-step"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        RamsCounterbalanceMark(size = 44.dp)
        Spacer(Modifier.height(16.dp))
        Text(
            text = "STEP 1 OF 2 · CURRENCY",
            color = colors.inkMuted,
            style = AppTypography.eyebrow
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "Choose your primary currency",
            color = colors.inkPrimary,
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "Used only when an alert has no explicit currency. Every alert keeps an immutable snapshot of this choice.",
            color = colors.inkMuted,
            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(22.dp))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = colors.surface,
            shape = RoundedCornerShape(DirectionBRadii.card),
            border = BorderStroke(DirectionBRadii.hairline, colors.rule),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp
        ) {
            Box(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.DropdownList) { expanded = true }
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                        .testTag("onboarding-currency-picker"),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "PRIMARY CURRENCY",
                            color = colors.inkMuted,
                            style = AppTypography.eyebrow
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = selectedCurrency,
                            color = colors.inkPrimary,
                            style = AppTypography.titleSmallBold
                        )
                    }
                    Icon(
                        imageVector = Icons.Rounded.ExpandMore,
                        contentDescription = "Select primary currency",
                        tint = colors.inkMuted,
                        modifier = Modifier.size(20.dp)
                    )
                }

                DropdownMenu(
                    expanded = expanded,
                    onDismissRequest = { expanded = false },
                    modifier = Modifier.background(colors.surface)
                ) {
                    ProcessingConfigurationRepository.SUPPORTED.sorted().forEach { currency ->
                        DropdownMenuItem(
                            text = {
                                Text(
                                    text = currency,
                                    color = if (currency == selectedCurrency) {
                                        colors.vermilion
                                    } else {
                                        colors.inkPrimary
                                    },
                                    style = AppTypography.monoBodyBold
                                )
                            },
                            onClick = {
                                onCurrencySelected(currency)
                                expanded = false
                            }
                        )
                    }
                }
            }
        }

        Spacer(Modifier.height(24.dp))
        OnboardingPrimaryButton(
            label = "Confirm $selectedCurrency",
            trailingArrow = false,
            onClick = onConfirm,
            modifier = Modifier.testTag("onboarding-confirm-currency-button")
        )
    }
}

@Composable
internal fun SmsPermissionStep(
    deniedCount: Int,
    permanentlyDenied: Boolean,
    onRequestPermission: () -> Unit,
    onOpenSettings: () -> Unit,
    appNotificationsEnabled: Boolean = true,
    notificationAccessGranted: Boolean = false,
    bankSmsEnabled: Boolean = true,
    onToggleAppNotifications: (Boolean) -> Unit = {},
    onToggleBankSms: (Boolean) -> Unit = {},
    onOpenNotificationListenerSettings: () -> Unit = {},
    onContinue: () -> Unit = {}
) {
    val colors = PocketFinancerTheme.colors
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("onboarding-permissions-step"),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(56.dp)
                .clip(RoundedCornerShape(DirectionBRadii.card))
                .background(colors.surface)
                .border(
                    BorderStroke(DirectionBRadii.hairline, colors.rule),
                    RoundedCornerShape(DirectionBRadii.card)
                ),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Rounded.MarkEmailRead,
                contentDescription = null,
                tint = colors.vermilion,
                modifier = Modifier.size(28.dp)
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = "STEP 2 OF 2 · ALERT CAPTURE",
            color = colors.inkMuted,
            style = AppTypography.eyebrow
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = if (bankSmsEnabled) {
                "Choose alert capture channels"
            } else {
                "Enable App Notifications"
            },
            color = colors.inkPrimary,
            style = MaterialTheme.typography.headlineSmall.copy(fontWeight = FontWeight.SemiBold),
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(10.dp))
        Text(
            text = "Pocket Financer captures alerts locally from wallets, banks, and payment apps. Personal chats, OTPs, and promos are dropped before AI runs.",
            color = colors.inkMuted,
            style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 21.sp),
            textAlign = TextAlign.Center
        )
        Spacer(Modifier.height(16.dp))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = colors.surface,
            shape = RoundedCornerShape(DirectionBRadii.card),
            border = BorderStroke(DirectionBRadii.hairline, colors.rule),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp
        ) {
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
                            text = "App Notifications (Global)",
                            color = colors.inkPrimary,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                        )
                        Text(
                            text = if (notificationAccessGranted) {
                                "Notification access granted"
                            } else {
                                "Works with Google Wallet, Revolut, Monzo, GPay, Chase & email alerts"
                            },
                            color = if (notificationAccessGranted) colors.green else colors.inkMuted,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    androidx.compose.material3.Switch(
                        checked = appNotificationsEnabled,
                        onCheckedChange = onToggleAppNotifications
                    )
                }
                if (appNotificationsEnabled && !notificationAccessGranted) {
                    OnboardingPrimaryButton(
                        label = "Allow Notification Access",
                        leadingSettingsIcon = true,
                        onClick = onOpenNotificationListenerSettings,
                        modifier = Modifier.testTag("onboarding-allow-notification-access-button")
                    )
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        Surface(
            modifier = Modifier.fillMaxWidth(),
            color = colors.surface,
            shape = RoundedCornerShape(DirectionBRadii.card),
            border = BorderStroke(DirectionBRadii.hairline, colors.rule),
            tonalElevation = 0.dp,
            shadowElevation = 0.dp
        ) {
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
                            text = "Bank SMS (Optional)",
                            color = colors.inkPrimary,
                            style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold)
                        )
                        Text(
                            text = if (bankSmsEnabled) {
                                "Recommended in India for bank & card SMS capture"
                            } else {
                                "Off — SMS permission is not required"
                            },
                            color = colors.inkMuted,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    androidx.compose.material3.Switch(
                        checked = bankSmsEnabled,
                        onCheckedChange = onToggleBankSms,
                        modifier = Modifier.testTag("onboarding-bank-sms-switch")
                    )
                }
                if (!bankSmsEnabled && deniedCount == 0) {
                    Text(
                        text = "The app shell opens immediately; SMS access stays off unless you enable it.",
                        color = colors.inkMuted,
                        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp)
                    )
                } else if (deniedCount > 0 && bankSmsEnabled) {
                    Text(
                        text = "Nothing was downloaded. Grant SMS access or turn Bank SMS off to continue.",
                        color = colors.inkMuted,
                        style = MaterialTheme.typography.bodySmall.copy(lineHeight = 18.sp)
                    )
                }
            }
        }
        Spacer(Modifier.height(18.dp))

        if (bankSmsEnabled) {
            if (permanentlyDenied) {
                OnboardingPrimaryButton(
                    label = "Open app settings",
                    leadingSettingsIcon = true,
                    onClick = onOpenSettings,
                    modifier = Modifier.testTag("onboarding-open-settings-button")
                )
                Spacer(Modifier.height(10.dp))
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(DirectionBRadii.row))
                        .clickable(role = Role.Button, onClick = onRequestPermission),
                    color = colors.surface,
                    shape = RoundedCornerShape(DirectionBRadii.row),
                    border = BorderStroke(DirectionBRadii.hairline, colors.rule),
                    tonalElevation = 0.dp,
                    shadowElevation = 0.dp
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 13.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Check permission again",
                            color = colors.inkPrimary,
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            } else {
                OnboardingPrimaryButton(
                    label = if (deniedCount == 0) "Allow SMS access" else "Try again",
                    trailingArrow = false,
                    onClick = onRequestPermission,
                    modifier = Modifier.testTag("onboarding-allow-sms-button")
                )
            }
        } else {
            OnboardingPrimaryButton(
                label = "Continue to Pocket Financer",
                trailingArrow = true,
                onClick = onContinue,
                modifier = Modifier.testTag("onboarding-continue-no-sms-button")
            )
        }
    }
}

@Composable
private fun OnboardingPrimaryButton(
    label: String,
    trailingArrow: Boolean = false,
    leadingSettingsIcon: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = PocketFinancerTheme.colors
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(DirectionBRadii.row))
            .clickable(role = Role.Button, onClick = onClick),
        color = colors.inkPrimary,
        shape = RoundedCornerShape(DirectionBRadii.row),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp, horizontal = 16.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (leadingSettingsIcon) {
                Icon(
                    imageVector = Icons.Rounded.Settings,
                    contentDescription = null,
                    tint = colors.canvas,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(
                text = label,
                color = colors.canvas,
                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold)
            )
            if (trailingArrow) {
                Spacer(Modifier.width(8.dp))
                Icon(
                    imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                    contentDescription = null,
                    tint = colors.canvas,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

internal fun backgroundWorkNoticeText(hasNotificationPermission: Boolean): String =
    if (hasNotificationPermission) {
        "You can switch apps and track progress in notifications."
    } else {
        "You can switch apps and return to Pocket Financer to check progress."
    }

private fun smsPermissionsPermanentlyDenied(
    context: Context,
    deniedCount: Int
): Boolean {
    if (deniedCount == 0) return false
    val activity = context.findActivity() ?: return false
    val readDenied = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.READ_SMS
    ) != PackageManager.PERMISSION_GRANTED
    val receiveDenied = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.RECEIVE_SMS
    ) != PackageManager.PERMISSION_GRANTED
    return (readDenied &&
        !ActivityCompat.shouldShowRequestPermissionRationale(
            activity,
            Manifest.permission.READ_SMS
        )) ||
        (receiveDenied &&
            !ActivityCompat.shouldShowRequestPermissionRationale(
                activity,
                Manifest.permission.RECEIVE_SMS
            ))
}

private fun Context.findActivity(): Activity? {
    var current = this
    while (current is ContextWrapper) {
        if (current is Activity) return current
        current = current.baseContext
    }
    return null
}
