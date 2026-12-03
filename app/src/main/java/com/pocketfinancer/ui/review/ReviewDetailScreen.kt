package com.pocketfinancer.ui.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pocketfinancer.data.repository.SmsReviewAction
import com.pocketfinancer.pipeline.sms.SmsContractAssets

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewDetailScreen(
    reviewCaseId: String,
    onFinished: () -> Unit,
    onNavigateBack: () -> Unit = onFinished,
    viewModel: ReviewViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(reviewCaseId) { viewModel.loadDetails(reviewCaseId) }
    LaunchedEffect(state.actionCompleted) { if (state.actionCompleted) onFinished() }
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            TopAppBar(
                title = { Text("Review saved alert") },
                windowInsets = WindowInsets(0, 0, 0, 0),
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back"
                        )
                    }
                }
            )
        }
    ) { padding ->
        val details = state.details
        if (state.loading && details == null) {
            Column(
                Modifier.fillMaxSize().padding(padding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) { CircularProgressIndicator() }
            return@Scaffold
        }
        if (details == null) {
            Text(state.error ?: "Review is unavailable.", Modifier.padding(padding).padding(24.dp))
            return@Scaffold
        }
        if (
            details.operation.contractReleaseId == SmsContractAssets.RELEASE_ID &&
            details.retainedEvidence != null
        ) {
            GroundedReviewContent(
                details = details,
                state = state,
                padding = padding,
                viewModel = viewModel
            )
        } else {
            Column(
                Modifier.fillMaxSize().padding(padding).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("The on-device result could not be verified")
                Text("Nothing can be saved from this result. Retry local extraction or mark the alert as not a transaction.")
                OutlinedButton(
                    enabled = !state.loading,
                    onClick = {
                        viewModel.resolve(
                            SmsReviewAction.RETRY,
                            retryConfiguration = "current"
                        )
                    }
                ) { Text("Retry extraction") }
                TextButton(
                    enabled = !state.loading,
                    onClick = { viewModel.resolve(SmsReviewAction.REJECT) }
                ) { Text("Not a transaction") }
                state.error?.let { Text(it) }
            }
        }
    }
}
