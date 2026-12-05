package com.pocketfinancer.ui.review

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pocketfinancer.data.repository.SmsReviewAction
import com.pocketfinancer.ui.smsprocessing.DecisionTraceTimeline
import com.pocketfinancer.ui.theme.AppTypography
import com.pocketfinancer.ui.theme.DirectionBRadii
import com.pocketfinancer.ui.theme.PocketFinancerTheme
import org.json.JSONArray
import org.json.JSONObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReviewDetailScreen(
    reviewCaseId: String,
    onFinished: () -> Unit,
    viewModel: ReviewViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = PocketFinancerTheme.colors
    LaunchedEffect(reviewCaseId) { viewModel.loadDetails(reviewCaseId) }
    LaunchedEffect(state.actionCompleted) { if (state.actionCompleted) onFinished() }

    Scaffold(
        containerColor = colors.canvas,
        topBar = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(colors.canvas)
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp)
                ) {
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
            details.operation.contractReleaseId == "native-integration-v4" ||
            details.operation.contractReleaseId in setOf(
                "native-integration-v5",
                "native-integration-v6",
                "pocketfinancer.sms-pipeline/1"
            )
        ) {
            val reviewIsRenderable = if (
                details.operation.contractReleaseId == "native-integration-v4"
            ) {
                details.groundedProposal != null
            } else {
                details.retainedEvidence != null
            }
            if (reviewIsRenderable) {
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
                        .padding(20.dp),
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
                        label = "Not a Transaction",
                        primary = false,
                        enabled = !state.loading,
                        onClick = { viewModel.resolve(SmsReviewAction.REJECT) }
                    )
                    state.error?.let {
                        Text(it, color = colors.vermilion, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            return@Scaffold
        }

        // Legacy fallback contract (pre-v4) styled in Direction B tokens
        val proposal = remember(details.reconstructedResult?.semanticResultJson) {
            details.reconstructedResult?.semanticResultJson?.let(::JSONObject)
        }
        val draft = remember(details.reviewCase.draftJson) {
            details.reviewCase.draftJson?.let(::draftValues).orEmpty()
        }
        var amount by remember(details.reviewCase.draftJson, proposal) {
            mutableStateOf(
                draft["amount_minor_units"]?.toString()
                    ?: proposal?.takeIf { it.has("minor_units") }
                        ?.getLong("minor_units")?.toString().orEmpty()
            )
        }
        var currency by remember(details.reviewCase.draftJson, proposal) {
            mutableStateOf(draft["currency"] as? String ?: proposal?.optString("currency", "INR") ?: "INR")
        }
        var direction by remember(details.reviewCase.draftJson, proposal) {
            mutableStateOf(draft["direction"] as? String ?: proposal?.optString("direction", "debit") ?: "debit")
        }
        var counterparty by remember(details.reviewCase.draftJson, proposal) {
            mutableStateOf(
                draft["counterparty"] as? String
                    ?: proposal?.optString("counterparty_evidence")?.takeUnless { it == "null" }
                    ?: "Unspecified counterparty"
            )
        }
        var occurredAt by remember(details.reviewCase.draftJson, proposal) {
            mutableStateOf(
                draft["occurred_at_epoch_ms"]?.toString()
                    ?: proposal?.takeIf { it.has("occurred_at_epoch_ms") && !it.isNull("occurred_at_epoch_ms") }
                        ?.getLong("occurred_at_epoch_ms")?.toString().orEmpty()
            )
        }
        var accountId by remember(details.reviewCase.draftJson) {
            mutableStateOf(draft["account_id"] as? String ?: "")
        }
        var accountMenu by remember { mutableStateOf(false) }

        Column(
            Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                color = colors.surface,
                shape = RoundedCornerShape(DirectionBRadii.card),
                border = BorderStroke(DirectionBRadii.hairline, colors.rule),
                tonalElevation = 0.dp,
                shadowElevation = 0.dp
            ) {
                Text(
                    text = details.source.rawMessage,
                    color = colors.inkPrimary,
                    style = AppTypography.monoBody,
                    modifier = Modifier.padding(14.dp)
                )
            }
            Text(
                text = "Original alert evidence is stored locally and protected.",
                color = colors.inkMuted,
                style = MaterialTheme.typography.bodySmall
            )
            DecisionTraceTimeline(details.trace)
            OutlinedTextField(
                amount,
                { amount = it },
                label = { Text("Exact amount (minor units)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                currency,
                { currency = it.uppercase() },
                label = { Text("Currency") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                direction,
                { direction = it.lowercase() },
                label = { Text("Direction") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                counterparty,
                { counterparty = it },
                label = { Text("Counterparty") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                occurredAt,
                { occurredAt = it },
                label = { Text("Transaction time (epoch ms)") },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
            )
            ExposedDropdownMenuBox(expanded = accountMenu, onExpandedChange = { accountMenu = it }) {
                OutlinedTextField(
                    details.accounts.firstOrNull { it.id == accountId }?.name.orEmpty(),
                    {},
                    readOnly = true,
                    label = { Text("Owned account") },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(accountMenu) },
                    modifier = Modifier
                        .menuAnchor()
                        .fillMaxWidth()
                )
                ExposedDropdownMenu(expanded = accountMenu, onDismissRequest = { accountMenu = false }) {
                    details.accounts.forEach { account ->
                        DropdownMenuItem(
                            text = { Text(account.name) },
                            onClick = {
                                accountId = account.id
                                accountMenu = false
                            }
                        )
                    }
                }
            }
            DirectionBReviewActionButton(
                label = "Save Grounded Entry",
                primary = true,
                enabled = !state.loading &&
                    amount.toLongOrNull()?.let { it > 0 } == true &&
                    currency.isNotBlank() &&
                    direction in setOf("debit", "credit") &&
                    counterparty.isNotBlank() &&
                    accountId.isNotBlank() &&
                    occurredAt.toLongOrNull() != null,
                onClick = {
                    viewModel.resolve(
                        SmsReviewAction.CORRECT,
                        ReviewCorrectionInput(amount, currency, direction, counterparty, accountId, occurredAt)
                    )
                }
            )
            DirectionBReviewActionButton(
                label = "Save draft",
                primary = false,
                enabled = !state.loading,
                onClick = {
                    viewModel.resolve(
                        SmsReviewAction.SAVE_DRAFT,
                        ReviewCorrectionInput(amount, currency, direction, counterparty, accountId, occurredAt)
                    )
                }
            )
            DirectionBReviewActionButton(
                label = "Not a Transaction",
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

private fun draftValues(json: String): Map<String, Any> = runCatching {
    val array = JSONArray(json)
    buildMap {
        repeat(array.length()) { index ->
            val correction = array.getJSONObject(index)
            if (!correction.isNull("new_value")) {
                put(correction.getString("field"), correction.get("new_value"))
            }
        }
    }
}.getOrDefault(emptyMap())
