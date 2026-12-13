package com.pocketfinancer.ui.onboarding

import androidx.lifecycle.ViewModel
import com.pocketfinancer.data.repository.ProcessingConfigurationRepository
import com.pocketfinancer.notifications.NotificationListenerHealth
import com.pocketfinancer.pipeline.AlertSourcePreferences
import com.pocketfinancer.setup.SetupImportStore
import com.pocketfinancer.sms.SmsRepository
import com.pocketfinancer.ui.home.DailySyncPromptScheduler
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The pre-shell flow owns currency confirmation and alert source onboarding:
 * App Notifications globally (primary) plus optional Bank SMS (e.g. India).
 * Model preparation and history import live in the durable Home setup flow.
 */
enum class OnboardingStep {
    WELCOME,
    PRIMARY_CURRENCY,
    PERMISSIONS,
    DOWNLOAD_SLM,
    SYNCING,
    COMPLETED
}

data class OnboardingUiState(
    val step: OnboardingStep = OnboardingStep.WELCOME,
    val hasPermissions: Boolean = false,
    val deniedCount: Int = 0,
    val selectedPrimaryCurrency: String = "INR",
    val primaryCurrencyConfirmed: Boolean = false,
    val appNotificationsEnabled: Boolean = true,
    val notificationAccessGranted: Boolean = false,
    val bankSmsEnabled: Boolean = true
)

@HiltViewModel
class OnboardingViewModel private constructor(
    private val smsRepository: SmsRepository,
    private val setupImportStore: SetupImportStore,
    private val processingConfiguration: ProcessingConfigurationRepository,
    private val dailySyncPromptScheduler: DailySyncPromptScheduler,
    private val alertSourcePreferences: AlertSourcePreferences?,
    private val notificationListenerHealth: NotificationListenerHealth?,
    @Suppress("UNUSED_PARAMETER") unusedMarker: Boolean
) : ViewModel() {

    @Inject
    constructor(
        smsRepository: SmsRepository,
        setupImportStore: SetupImportStore,
        processingConfiguration: ProcessingConfigurationRepository,
        dailySyncPromptScheduler: DailySyncPromptScheduler,
        alertSourcePreferences: AlertSourcePreferences,
        notificationListenerHealth: NotificationListenerHealth
    ) : this(
        smsRepository = smsRepository,
        setupImportStore = setupImportStore,
        processingConfiguration = processingConfiguration,
        dailySyncPromptScheduler = dailySyncPromptScheduler,
        alertSourcePreferences = alertSourcePreferences,
        notificationListenerHealth = notificationListenerHealth,
        unusedMarker = false
    )

    internal constructor(
        smsRepository: SmsRepository,
        setupImportStore: SetupImportStore,
        processingConfiguration: ProcessingConfigurationRepository,
        dailySyncPromptScheduler: DailySyncPromptScheduler
    ) : this(
        smsRepository = smsRepository,
        setupImportStore = setupImportStore,
        processingConfiguration = processingConfiguration,
        dailySyncPromptScheduler = dailySyncPromptScheduler,
        alertSourcePreferences = null,
        notificationListenerHealth = null,
        unusedMarker = false
    )

    private val _state = MutableStateFlow(
        OnboardingUiState(
            appNotificationsEnabled = alertSourcePreferences?.appNotificationsEnabled?.value ?: true,
            notificationAccessGranted = notificationListenerHealth?.isPermissionGranted() ?: false,
            bankSmsEnabled = alertSourcePreferences?.bankSmsEnabled?.value ?: true
        )
    )
    val state: StateFlow<OnboardingUiState> = _state.asStateFlow()

    init {
        processingConfiguration.confirmedPrimaryCurrency()?.let { currency ->
            _state.value = _state.value.copy(
                selectedPrimaryCurrency = currency,
                primaryCurrencyConfirmed = true
            )
        }
        checkPermissions()
    }

    fun setStep(step: OnboardingStep) {
        _state.value = _state.value.copy(step = step)
        val current = _state.value
        val smsReady = !current.bankSmsEnabled || smsRepository.hasPermissions()
        val captureReady = if (current.bankSmsEnabled) {
            smsRepository.hasPermissions()
        } else {
            current.notificationAccessGranted
        }
        if (
            step == OnboardingStep.PERMISSIONS &&
            smsReady &&
            captureReady &&
            current.primaryCurrencyConfirmed
        ) {
            unlockAppShell()
        }
    }

    fun selectPrimaryCurrency(currency: String) {
        val normalized = currency.uppercase()
        require(normalized in ProcessingConfigurationRepository.SUPPORTED)
        _state.value = _state.value.copy(selectedPrimaryCurrency = normalized)
    }

    fun confirmPrimaryCurrency() {
        processingConfiguration.confirmPrimaryCurrency(_state.value.selectedPrimaryCurrency)
        _state.value = _state.value.copy(
            step = OnboardingStep.PERMISSIONS,
            primaryCurrencyConfirmed = true
        )
        val current = _state.value
        val ready = if (current.bankSmsEnabled) {
            smsRepository.hasPermissions()
        } else {
            current.notificationAccessGranted
        }
        if (ready) unlockAppShell()
    }

    fun setAppNotificationsEnabled(enabled: Boolean) {
        alertSourcePreferences?.setAppNotificationsEnabled(enabled)
        _state.value = _state.value.copy(appNotificationsEnabled = enabled)
    }

    fun setBankSmsEnabled(enabled: Boolean) {
        alertSourcePreferences?.setBankSmsEnabled(enabled)
        val hasSms = smsRepository.hasPermissions()
        _state.value = _state.value.copy(
            bankSmsEnabled = enabled,
            hasPermissions = if (enabled) hasSms else _state.value.notificationAccessGranted
        )
    }

    fun continueFromPermissions() {
        val current = _state.value
        if (!current.primaryCurrencyConfirmed) return
        if (current.bankSmsEnabled && !smsRepository.hasPermissions()) return
        unlockAppShell()
    }

    fun checkPermissions() {
        val smsGranted = smsRepository.hasPermissions()
        val notifGranted = notificationListenerHealth?.isPermissionGranted() ?: false
        val bankSms = alertSourcePreferences?.bankSmsEnabled?.value ?: _state.value.bankSmsEnabled
        val effectiveGranted = if (bankSms) smsGranted else notifGranted
        _state.value = _state.value.copy(
            hasPermissions = effectiveGranted,
            notificationAccessGranted = notifGranted,
            bankSmsEnabled = bankSms,
            appNotificationsEnabled = alertSourcePreferences?.appNotificationsEnabled?.value
                ?: _state.value.appNotificationsEnabled
        )
        if (
            effectiveGranted &&
            _state.value.step == OnboardingStep.PERMISSIONS &&
            _state.value.primaryCurrencyConfirmed
        ) {
            unlockAppShell()
        }
    }

    fun onPermissionResult(granted: Boolean) {
        if (granted && _state.value.primaryCurrencyConfirmed) {
            unlockAppShell()
        } else {
            _state.value = _state.value.copy(
                hasPermissions = false,
                deniedCount = _state.value.deniedCount + 1
            )
        }
    }

    private fun unlockAppShell() {
        setupImportStore.tryCompleteRequiredPermissions() ?: return
        dailySyncPromptScheduler.reconcileSchedule(forceReplace = false)
        _state.value = _state.value.copy(
            step = OnboardingStep.COMPLETED,
            hasPermissions = true
        )
    }
}
