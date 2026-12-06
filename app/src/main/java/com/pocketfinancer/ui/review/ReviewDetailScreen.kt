package com.pocketfinancer.ui.review

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pocketfinancer.data.repository.SmsReviewAction
import com.pocketfinancer.pipeline.sms.SmsContractAssets
import com.pocketfinancer.ui.theme.AppTypography
import com.pocketfinancer.ui.theme.DirectionBRadii
import com.pocketfinancer.ui.theme.PocketFinancerTheme

@Composable
fun ReviewDetailScreen(
    reviewCaseId: String,
    onFinished: () -> Unit,
    onNavigateBack: () -> Unit = onFinished,
    viewModel: ReviewViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = PocketFinancerTheme.colors
    LaunchedEffect(reviewCaseId) { viewModel.loadDetails(reviewCaseId) }
    LaunchedEffect(state.actionCompleted) { if (state.actionCompleted) onFinished() }

    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = colors.canvas,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.canvas)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 4.dp, end = 16.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(onClick = onNavigateBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.ArrowBack,
                            contentDescription = "Back",
                            tint = colors.inkPrimary
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Review saved alert",
                            color = colors.inkPrimary,
                            style = AppTypography.titleSmallBold.copy(fontSize = 17.sp)
                        )
                        Text(
                            text = "GROUNDED EVIDENCE VERIFICATION",
                            color = colors.inkMuted,
                            style = AppTypography.eyebrow
                        )
                    }
                }
                HorizontalDivider(
                    thickness = DirectionBRadii.hairline,
                    color = colors.rule
                )
            }
        }
    ) { padding ->
        val details = state.details
        if (state.loading && details == null) {
            Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator(color = colors.vermilion)
            }
            return@Scaffold
        }
        if (details == null) {
            Text(
                text = state.error ?: "Review is unavailable.",
                color = colors.inkMuted,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier
                    .padding(padding)
                    .padding(24.dp)
            )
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
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "The on-device result could not be verified",
                    color = colors.inkPrimary,
                    style = AppTypography.titleSmallBold
                )
                Text(
                    text = "Nothing can be saved from this result. Retry local extraction or mark the alert as not a transaction.",
                    color = colors.inkMuted,
                    style = MaterialTheme.typography.bodySmall
                )
                DirectionBReviewActionButton(
                    label = "Retry extraction",
                    primary = true,
                    enabled = !state.loading,
                    onClick = {
                        viewModel.resolve(
                            SmsReviewAction.RETRY,
                            retryConfiguration = "current"
                        )
                    }
                )
                DirectionBReviewActionButton(
                    label = "Not a transaction",
                    primary = false,
                    enabled = !state.loading,
                    onClick = { viewModel.resolve(SmsReviewAction.REJECT) }
                )
                state.error?.let {
                    Text(it, color = colors.vermilion, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun DirectionBReviewActionButton(
    label: String,
    primary: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    val colors = PocketFinancerTheme.colors
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(DirectionBRadii.row))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        color = if (primary) colors.inkPrimary else colors.surface,
        shape = RoundedCornerShape(DirectionBRadii.row),
        border = if (primary) null else BorderStroke(DirectionBRadii.hairline, colors.rule),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = label,
                color = if (primary) colors.canvas else colors.inkPrimary,
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (primary) FontWeight.SemiBold else FontWeight.Medium
                )
            )
        }
    }
}
