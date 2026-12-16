package com.stillcent.ui.home

import com.stillcent.SlmAppFlowCoordinator
import com.stillcent.inference.SlmRuntimeOwner
import com.stillcent.pipeline.HomeSyncDelegate
import com.stillcent.pipeline.SmsWorkerFlowLease
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class HomeSyncDelegateImpl @Inject constructor(
    private val appFlowCoordinator: SlmAppFlowCoordinator
) : HomeSyncDelegate {

    override suspend fun tryEnterSmsWorkerFlow(): SmsWorkerFlowLease? {
        val flowLease = appFlowCoordinator.tryEnter(SlmRuntimeOwner.SMS_WORKER)
            ?: return null
        return object : SmsWorkerFlowLease {
            override suspend fun release() {
                flowLease.release()
            }
        }
    }
}
