package com.pocketfinancer.ui.model

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.pocketfinancer.inference.ModelDownloader
import com.pocketfinancer.ui.theme.AppTypography
import com.pocketfinancer.ui.theme.DirectionBRadii
import com.pocketfinancer.ui.theme.PocketFinancerTheme

internal data class ModelDownloadProgressText(
    val isPreparing: Boolean,
    val percentage: String?,
    val transferred: String?,
    val speed: String?,
    val eta: String?
)

internal fun ModelDownloader.DownloadState.toProgressText(): ModelDownloadProgressText {
    val hasKnownTotal = totalMb > 0f
    return ModelDownloadProgressText(
        isPreparing = !hasKnownTotal,
        percentage = if (hasKnownTotal) {
            "${"%.0f".format(progress.coerceIn(0f, 1f) * 100)}%"
        } else {
            null
        },
        transferred = if (hasKnownTotal) {
            "${"%.1f".format(downloadedMb)} / ${"%.1f".format(totalMb)} MB"
        } else {
            null
        },
        speed = speedMbps
            .takeIf { hasKnownTotal && it > 0.01f }
            ?.let { "${"%.1f".format(it)} MB/s" },
        eta = etaSeconds
            .takeIf { hasKnownTotal && it > 0L }
            ?.let { "ETA: ${formatDownloadEta(it)}" }
    )
}

internal fun formatDownloadEta(seconds: Long): String {
    val safeSeconds = seconds.coerceAtLeast(0L)
    val hours = safeSeconds / 3_600L
    val minutes = (safeSeconds % 3_600L) / 60L
    val remainingSeconds = safeSeconds % 60L
    return when {
        hours > 0L -> "${hours}h ${minutes}m"
        minutes > 0L -> "${minutes}m ${remainingSeconds}s"
        else -> "${remainingSeconds}s"
    }
}

@Composable
internal fun ModelDownloadProgressPanel(
    downloadState: ModelDownloader.DownloadState,
    modifier: Modifier = Modifier,
    label: String = "Downloading model in background...",
    preparingLabel: String = "Preparing model download..."
) {
    val colors = PocketFinancerTheme.colors
    val text = downloadState.toProgressText()
    val shape = RoundedCornerShape(DirectionBRadii.row)
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(colors.surfaceRecessed)
            .border(BorderStroke(DirectionBRadii.hairline, colors.rule), shape)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (text.isPreparing) preparingLabel else label,
                color = colors.inkPrimary,
                style = MaterialTheme.typography.labelSmall
            )
            text.percentage?.let { percentage ->
                Text(
                    text = percentage,
                    color = colors.vermilion,
                    style = AppTypography.monoBodyBold
                )
            }
        }
        val progressModifier = Modifier
            .fillMaxWidth()
            .height(6.dp)
            .clip(RoundedCornerShape(3.dp))
        if (text.isPreparing) {
            LinearProgressIndicator(
                modifier = progressModifier,
                color = colors.vermilion,
                trackColor = colors.rule
            )
        } else {
            LinearProgressIndicator(
                progress = { downloadState.progress.coerceIn(0f, 1f) },
                modifier = progressModifier,
                color = colors.vermilion,
                trackColor = colors.rule
            )
        }
        text.transferred?.let { transferred ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = transferred,
                    color = colors.inkMuted,
                    style = AppTypography.timestamp
                )
                text.speed?.let { speed ->
                    Text(
                        text = speed,
                        color = colors.inkMuted,
                        style = AppTypography.timestamp
                    )
                }
            }
        }
        text.eta?.let { eta ->
            Text(
                text = eta,
                color = colors.inkMuted,
                style = AppTypography.timestamp
            )
        }
    }
}
