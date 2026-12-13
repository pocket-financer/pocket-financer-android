package com.pocketfinancer.ui.model

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.StatFs
import android.util.Log
import com.pocketfinancer.SelectedModelResidency
import com.pocketfinancer.SlmAppFlowCoordinator
import com.pocketfinancer.SlmAppFlowLease
import com.pocketfinancer.hardware.DeviceCapabilities
import com.pocketfinancer.hardware.SlmTier
import com.pocketfinancer.hardware.isPublishedModelArtifact
import com.pocketfinancer.hardware.resolveActiveSlmTier
import com.pocketfinancer.inference.DownloadOwner
import com.pocketfinancer.inference.ModelDownloader
import com.pocketfinancer.inference.SlmModelStorage
import com.pocketfinancer.inference.SlmRuntime
import com.pocketfinancer.inference.SlmRuntimeOwner
import com.pocketfinancer.pipeline.AlertNotificationHelper
import com.pocketfinancer.setup.SetupImportStore
import com.pocketfinancer.toModelSpec
import com.pocketfinancer.ui.onboarding.OnboardingSyncManager
import dagger.hilt.android.AndroidEntryPoint
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Disk headroom preflight checked before any GGUF download (`ONBOARDING`,
 * `SETTINGS`, or `UPGRADE`).
 */
object ModelDownloadPreflight {
    const val DISK_HEADROOM_BYTES: Long = 250L * 1024L * 1024L

    sealed interface Result {
        data class Ok(val availableBytes: Long, val neededBytes: Long) : Result
        data class InsufficientSpace(
            val availableMb: Long,
            val neededMb: Long,
            val message: String
        ) : Result
    }

    fun checkDiskHeadroom(
        targetDir: File,
        requiredModelBytes: Long,
        headroomBytes: Long = DISK_HEADROOM_BYTES,
        availableBytesOverride: Long? = null
    ): Result {
        val neededBytes = requiredModelBytes + headroomBytes
        val availableBytes = availableBytesOverride ?: runCatching {
            val probeDir = if (targetDir.exists()) targetDir else generateSequence(targetDir) { it.parentFile }
                .firstOrNull { it.exists() } ?: targetDir
            StatFs(probeDir.absolutePath).availableBytes
        }.getOrDefault(Long.MAX_VALUE)

        if (availableBytes >= neededBytes) {
            return Result.Ok(availableBytes = availableBytes, neededBytes = neededBytes)
        }
        val availableMb = availableBytes / (1024L * 1024L)
        val neededMb = (neededBytes + 1024L * 1024L - 1L) / (1024L * 1024L)
        return Result.InsufficientSpace(
            availableMb = availableMb,
            neededMb = neededMb,
            message = "Not enough storage: need at least ${neededMb} MB free (only ${availableMb} MB available)."
        )
    }
}

@Singleton
class ModelDownloadLauncher @Inject constructor() {
    fun startSettingsOrUpgradeDownload(
        context: Context,
        tier: SlmTier,
        owner: DownloadOwner,
        autoLoad: Boolean
    ) {
        ModelDownloadService.startDownload(
            context = context,
            tier = tier,
            owner = owner,
            autoLoad = autoLoad
        )
    }

    fun cancelDownload(context: Context) {
        ModelDownloadService.cancelDownload(context)
    }
}

/**
 * Foreground `dataSync` service unifying GGUF downloads across [DownloadOwner.SETTINGS],
 * [DownloadOwner.UPGRADE], and [DownloadOwner.ONBOARDING] requests.
 *
 * Enforces [ModelDownloadPreflight.checkDiskHeadroom], HTTP Range resume via
 * [ModelDownloader], throttled ~500 ms lock-screen-safe progress updates via
 * [AlertNotificationHelper] with an inline Cancel PendingIntent, `POST_NOTIFICATIONS`
 * denial resilience, and rollback to the previous working tier if native loading fails.
 */
@AndroidEntryPoint
class ModelDownloadService : Service() {

    @Inject lateinit var modelDownloader: ModelDownloader
    @Inject lateinit var modelStorage: SlmModelStorage
    @Inject lateinit var deviceCapabilities: DeviceCapabilities
    @Inject lateinit var slmRuntime: SlmRuntime
    @Inject lateinit var selectedModelResidency: SelectedModelResidency
    @Inject lateinit var appFlowCoordinator: SlmAppFlowCoordinator
    @Inject lateinit var setupImportStore: SetupImportStore
    @Inject lateinit var onboardingSyncManager: OnboardingSyncManager

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var lastNotificationUpdateMs: Long = 0L

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_CANCEL_DOWNLOAD -> {
                activeJob?.let { job ->
                    modelDownloader.cancel(job)
                    job.cancel()
                }
                _status.value = Status(isRunning = false, error = null)
                stopForegroundCompat()
                stopSelf()
                return START_NOT_STICKY
            }

            ACTION_START_DOWNLOAD -> {
                val tierId = intent.getStringExtra(EXTRA_TIER_ID)
                val ownerName = intent.getStringExtra(EXTRA_OWNER)
                val autoLoad = intent.getBooleanExtra(EXTRA_AUTO_LOAD, true)
                val tier = SlmTier.ALL_TIERS.firstOrNull { it.id == tierId }
                val owner = runCatching {
                    DownloadOwner.valueOf(ownerName ?: DownloadOwner.SETTINGS.name)
                }.getOrDefault(DownloadOwner.SETTINGS)

                if (tier == null) {
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                if (owner == DownloadOwner.ONBOARDING) {
                    onboardingSyncManager.startOnboarding(this, tier)
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                if (activeJob?.isActive == true) {
                    return START_NOT_STICKY
                }

                startForegroundSafe(
                    AlertNotificationHelper.buildModelDownloadProgressNotification(
                        context = this,
                        modelName = tier.name,
                        progressPercent = 0,
                        downloadedMb = 0f,
                        totalMb = tier.sizeMb.toFloat(),
                        speedMbps = 0f,
                        etaSeconds = 0L,
                        cancelPendingIntent = cancelPendingIntent(this)
                    )
                )

                activeJob = scope.launch {
                    runDownloadAndValidate(tier = tier, owner = owner, autoLoad = autoLoad)
                    withContext(NonCancellable) {
                        stopForegroundCompat()
                        stopSelf(startId)
                    }
                }
                return START_NOT_STICKY
            }

            else -> {
                stopSelf(startId)
                return START_NOT_STICKY
            }
        }
    }

    private suspend fun runDownloadAndValidate(
        tier: SlmTier,
        owner: DownloadOwner,
        autoLoad: Boolean
    ) {
        val destination = modelStorage.modelFile(tier.modelFile)
        val priorTier = runCatching {
            val device = deviceCapabilities.assessDevice()
            resolveActiveSlmTier(applicationContext, modelStorage.modelDirectory, device)
        }.getOrNull()
        val preExistingArtifact = isPublishedModelArtifact(destination)

        val headroom = ModelDownloadPreflight.checkDiskHeadroom(
            targetDir = modelStorage.modelDirectory,
            requiredModelBytes = tier.sizeMb.toLong() * 1024L * 1024L
        )
        if (headroom is ModelDownloadPreflight.Result.InsufficientSpace) {
            _status.value = Status(isRunning = false, error = headroom.message)
            AlertNotificationHelper.showModelDownloadTerminalNotification(
                context = applicationContext,
                title = "Model Download Blocked",
                text = headroom.message,
                isError = true
            )
            return
        }

        val flowOwner = when (owner) {
            DownloadOwner.SETTINGS -> SlmRuntimeOwner.SETTINGS_MANUAL
            DownloadOwner.UPGRADE -> SlmRuntimeOwner.MODEL_UPGRADE
            DownloadOwner.ONBOARDING -> SlmRuntimeOwner.ONBOARDING
        }
        val flowLease: SlmAppFlowLease? = appFlowCoordinator.tryEnter(flowOwner)
        if (flowLease == null) {
            val msg = "Downloads are paused while another setup or reset flow completes."
            _status.value = Status(isRunning = false, error = msg)
            AlertNotificationHelper.showModelDownloadTerminalNotification(
                context = applicationContext,
                title = "Model Download Paused",
                text = msg,
                isError = true
            )
            return
        }

        _status.value = Status(isRunning = true, tierId = tier.id, error = null)
        val observerJob = scope.launch {
            modelDownloader.state.collect { ds ->
                val now = System.currentTimeMillis()
                if (ds.isDownloading && now - lastNotificationUpdateMs >= 500L) {
                    lastNotificationUpdateMs = now
                    notifyProgressSafe(tier.name, ds)
                }
            }
        }

        var downloadedPath: String? = null
        try {
            val result = modelDownloader.download(tier.downloadUrl, destination, owner)
            result.fold(
                onSuccess = { path -> downloadedPath = path },
                onFailure = { err ->
                    val message = err.message ?: "Model download failed."
                    _status.value = Status(isRunning = false, tierId = tier.id, error = message)
                    AlertNotificationHelper.showModelDownloadTerminalNotification(
                        context = applicationContext,
                        title = "Model Download Failed",
                        text = message,
                        isError = true
                    )
                }
            )
        } catch (cancelled: CancellationException) {
            _status.value = Status(isRunning = false, error = null)
            throw cancelled
        } finally {
            observerJob.cancel()
            withContext(NonCancellable) {
                flowLease.release()
            }
        }

        val path = downloadedPath ?: return
        if (!autoLoad) {
            setupImportStore.markModelPrepared(tier.id)
            _status.value = Status(isRunning = false, tierId = tier.id, completedPath = path)
            AlertNotificationHelper.showModelDownloadTerminalNotification(
                context = applicationContext,
                title = "Model Ready",
                text = "${tier.name} downloaded for local processing.",
                isError = false
            )
            return
        }

        val device = deviceCapabilities.assessDevice()
        val spec = tier.toModelSpec(modelStorage, device)
        val priorSpec = priorTier?.toModelSpec(modelStorage, device)
        var provisional: com.pocketfinancer.ProvisionalSelectedModelPin? = null
        try {
            val pin = selectedModelResidency.beginProvisionalPin(
                spec = spec,
                persistedFallback = priorSpec
            )
            provisional = pin
            val committed = withContext(NonCancellable) {
                pin.commit {
                    setupImportStore.markModelPrepared(tier.id)
                    true
                }
            }
            if (!committed) {
                error("Selected-model residency changed while committing.")
            }
            _status.value = Status(isRunning = false, tierId = tier.id, completedPath = path)
            AlertNotificationHelper.showModelDownloadTerminalNotification(
                context = applicationContext,
                title = "Model Ready",
                text = "${tier.name} is active for local processing.",
                isError = false
            )
        } catch (error: Exception) {
            withContext(NonCancellable) {
                provisional?.rollbackUnlessCommitted()
            }
            if (!preExistingArtifact && destination.exists()) {
                runCatching { destination.delete() }
            }
            val msg = "Model failed native load validation and rolled back: ${error.message}"
            _status.value = Status(isRunning = false, tierId = tier.id, error = msg)
            AlertNotificationHelper.showModelDownloadTerminalNotification(
                context = applicationContext,
                title = "Model Load Failed",
                text = "Rolled back safely after native validation failure.",
                isError = true
            )
        }
    }

    private fun startForegroundSafe(notification: Notification) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (error: Exception) {
            Log.w(TAG, "Unable to promote ModelDownloadService to foreground", error)
        }
    }

    private fun stopForegroundCompat() {
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
    }

    private fun notifyProgressSafe(modelName: String, ds: ModelDownloader.DownloadState) {
        val notification = AlertNotificationHelper.buildModelDownloadProgressNotification(
            context = applicationContext,
            modelName = modelName,
            progressPercent = (ds.progress * 100f).toInt().coerceIn(0, 100),
            downloadedMb = ds.downloadedMb,
            totalMb = ds.totalMb,
            speedMbps = ds.speedMbps,
            etaSeconds = ds.etaSeconds,
            cancelPendingIntent = cancelPendingIntent(applicationContext)
        )
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, notification)
        }
    }

    data class Status(
        val isRunning: Boolean = false,
        val tierId: String? = null,
        val completedPath: String? = null,
        val error: String? = null
    )

    companion object {
        private const val TAG = "ModelDownloadService"
        private const val NOTIFICATION_ID = 30001
        private const val REQUEST_CODE_CANCEL = 30002

        const val ACTION_START_DOWNLOAD = "com.pocketfinancer.action.MODEL_DOWNLOAD_START"
        const val ACTION_CANCEL_DOWNLOAD = "com.pocketfinancer.action.MODEL_DOWNLOAD_CANCEL"
        const val EXTRA_TIER_ID = "extra_tier_id"
        const val EXTRA_OWNER = "extra_owner"
        const val EXTRA_AUTO_LOAD = "extra_auto_load"

        private val _status = MutableStateFlow(Status())
        val status: StateFlow<Status> = _status.asStateFlow()

        fun startDownload(
            context: Context,
            tier: SlmTier,
            owner: DownloadOwner,
            autoLoad: Boolean = true
        ) {
            val intent = Intent(context, ModelDownloadService::class.java).apply {
                action = ACTION_START_DOWNLOAD
                putExtra(EXTRA_TIER_ID, tier.id)
                putExtra(EXTRA_OWNER, owner.name)
                putExtra(EXTRA_AUTO_LOAD, autoLoad)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun cancelDownload(context: Context) {
            val intent = Intent(context, ModelDownloadService::class.java).apply {
                action = ACTION_CANCEL_DOWNLOAD
            }
            runCatching { context.startService(intent) }
        }

        internal fun cancelPendingIntent(context: Context): PendingIntent {
            val intent = Intent(context, ModelDownloadService::class.java).apply {
                action = ACTION_CANCEL_DOWNLOAD
            }
            return PendingIntent.getService(
                context,
                REQUEST_CODE_CANCEL,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }
    }
}
