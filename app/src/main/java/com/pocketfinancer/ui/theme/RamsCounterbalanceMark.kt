package com.pocketfinancer.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Exact `512x512` vector geometry constants from
 * `docs/design/brand-b-rams-counterbalance.svg`.
 */
object RamsCounterbalanceGeometry {
    const val VIEWBOX_SIZE = 512f
    const val UPPER_ARM_PATH_DATA =
        "M 108 240 A 132 132 0 0 1 240 108 L 404 108 L 404 240 L 320.03 240 A 66 66 0 0 0 191.97 240 Z"
    const val LOWER_ARM_PATH_DATA =
        "M 404 272 A 132 132 0 0 1 272 404 L 108 404 L 108 272 L 191.97 272 A 66 66 0 0 0 320.03 272 Z"
    const val CENTER_DOT_X = 256f
    const val CENTER_DOT_Y = 256f
    const val CENTER_DOT_RADIUS = 39f
}

/**
 * Direction B ("Rams Counterbalance") brand mark composable.
 *
 * Renders the canonical `512x512` interlocking counterbalance geometry and
 * vermilion fulcrum dot, adapting automatically to Paper Light and Carbon Dark
 * via [PocketFinancerTheme.colors].
 */
@Composable
fun RamsCounterbalanceMark(
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    cornerRadius: Dp = size / 4f,
    showBackground: Boolean = true,
    canvasColor: Color = PocketFinancerTheme.colors.canvas,
    inkColor: Color = PocketFinancerTheme.colors.inkPrimary,
    accentColor: Color = PocketFinancerTheme.colors.vermilion,
    contentDescription: String? = "Pocket Financer"
) {
    val upperArmPath = remember {
        PathParser().parsePathString(RamsCounterbalanceGeometry.UPPER_ARM_PATH_DATA).toPath()
    }
    val lowerArmPath = remember {
        PathParser().parsePathString(RamsCounterbalanceGeometry.LOWER_ARM_PATH_DATA).toPath()
    }

    val accessibilityModifier = if (contentDescription != null) {
        Modifier.semantics {
            this.contentDescription = contentDescription
            this.role = Role.Image
        }
    } else {
        Modifier
    }

    val shapeModifier = if (cornerRadius > 0.dp) {
        Modifier.clip(RoundedCornerShape(cornerRadius))
    } else {
        Modifier
    }

    Canvas(
        modifier = modifier
            .size(size)
            .then(shapeModifier)
            .then(accessibilityModifier)
    ) {
        val scaleX = this.size.width / RamsCounterbalanceGeometry.VIEWBOX_SIZE
        val scaleY = this.size.height / RamsCounterbalanceGeometry.VIEWBOX_SIZE
        scale(scaleX = scaleX, scaleY = scaleY, pivot = Offset.Zero) {
            if (showBackground) {
                drawRect(
                    color = canvasColor,
                    size = Size(
                        RamsCounterbalanceGeometry.VIEWBOX_SIZE,
                        RamsCounterbalanceGeometry.VIEWBOX_SIZE
                    )
                )
            }
            drawPath(path = upperArmPath, color = inkColor)
            drawPath(path = lowerArmPath, color = inkColor)
            drawCircle(
                color = accentColor,
                radius = RamsCounterbalanceGeometry.CENTER_DOT_RADIUS,
                center = Offset(
                    RamsCounterbalanceGeometry.CENTER_DOT_X,
                    RamsCounterbalanceGeometry.CENTER_DOT_Y
                )
            )
        }
    }
}

@Preview(name = "Rams Counterbalance · Paper Light")
@Composable
private fun RamsCounterbalanceMarkLightPreview() {
    PocketFinancerTheme(appearanceMode = AppearanceMode.LIGHT) {
        RamsCounterbalanceMark(size = 48.dp)
    }
}

@Preview(name = "Rams Counterbalance · Carbon Dark")
@Composable
private fun RamsCounterbalanceMarkDarkPreview() {
    PocketFinancerTheme(appearanceMode = AppearanceMode.DARK) {
        RamsCounterbalanceMark(size = 48.dp)
    }
}
