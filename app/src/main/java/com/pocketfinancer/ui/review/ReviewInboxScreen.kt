package com.pocketfinancer.ui.review

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ChevronRight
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pocketfinancer.ui.theme.AppTypography
import com.pocketfinancer.ui.theme.DirectionBRadii
import com.pocketfinancer.ui.theme.PocketFinancerTheme
import java.text.DateFormat
import java.util.Date

@Composable
fun ReviewInboxScreen(
    onOpenReview: (String) -> Unit,
    onNavigateBack: () -> Unit = {},
    viewModel: ReviewViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val colors = PocketFinancerTheme.colors
    LaunchedEffect(Unit) { viewModel.loadInbox() }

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
                            text = "Needs Review",
                            color = colors.inkPrimary,
                            style = AppTypography.titleSmallBold.copy(fontSize = 17.sp)
                        )
                        Text(
                            text = "SAVED ALERTS AWAITING GROUNDING",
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
        when {
            state.loading && state.inboxItems.isEmpty() -> Column(
                Modifier
                    .fillMaxSize()
                    .padding(padding),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                CircularProgressIndicator(color = colors.vermilion)
            }
            state.error != null -> Text(
                text = state.error.orEmpty(),
                modifier = Modifier
                    .padding(padding)
                    .padding(24.dp),
                color = colors.vermilion,
                style = MaterialTheme.typography.bodyMedium
            )
            state.inboxItems.isEmpty() -> Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(24.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "No alerts need review.",
                    color = colors.inkMuted,
                    style = AppTypography.monoBody
                )
            }
            else -> LazyColumn(
                Modifier
                    .fillMaxSize()
                    .padding(padding),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(state.inboxItems, key = { it.reviewCase.id }) { item ->
                    val review = item.reviewCase
                    val headline = item.counterparty?.takeIf { it.isNotBlank() }
                        ?: item.sender.takeIf { it.isNotBlank() }
                        ?: "Saved alert"
                    val formattedTime = DateFormat.getDateTimeInstance(
                        DateFormat.SHORT,
                        DateFormat.SHORT
                    ).format(Date(item.receiptTimestampEpochMs))
                    val reason = reviewReasonSummary(review.reasonCodesJson)
                    val amountText = formatInboxItemAmount(item, state.primaryCurrency)
                    Surface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(role = Role.Button) { onOpenReview(review.id) },
                        color = colors.surface,
                        shape = RoundedCornerShape(DirectionBRadii.row),
                        border = BorderStroke(DirectionBRadii.hairline, colors.rule),
                        tonalElevation = 0.dp,
                        shadowElevation = 0.dp
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .background(colors.vermilion, CircleShape)
                                )
                                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = headline,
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
                                        style = MaterialTheme.typography.labelSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "${item.sender.ifBlank { "Saved alert" }} · $formattedTime",
                                        color = colors.inkMuted,
                                        style = AppTypography.timestamp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            if (amountText != null) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = amountText,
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
                    }
                }
            }
        }
    }
}
