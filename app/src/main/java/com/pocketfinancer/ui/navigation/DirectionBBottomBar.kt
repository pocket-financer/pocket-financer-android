package com.pocketfinancer.ui.navigation

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pocketfinancer.ui.theme.AppTypography
import com.pocketfinancer.ui.theme.DirectionBRadii
import com.pocketfinancer.ui.theme.PocketFinancerTheme

/**
 * Direction B ("Rams Counterbalance") 3-tab bottom navigation bar.
 *
 * Flat materiality (`surface` background, `1dp` top `rule` hairline, zero
 * elevation shadow), `inkPrimary` active icon + label + `4dp` Vermilion dot
 * underneath, `inkMuted` inactive, and a Vermilion count badge on Transactions
 * whenever [reviewCount] > 0.
 */
@Composable
fun DirectionBBottomBar(
    currentRoute: String?,
    reviewCount: Int,
    onSelectTab: (Screen) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = PocketFinancerTheme.colors

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("direction-b-bottom-bar"),
        color = colors.surface,
        tonalElevation = 0.dp,
        shadowElevation = 0.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(
                thickness = DirectionBRadii.hairline,
                color = colors.rule
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp)
                    .selectableGroup(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Screen.tabs.forEach { screen ->
                    val selected = currentRoute == screen.route
                    val showBadge = screen == Screen.Transactions && reviewCount > 0
                    val tint = if (selected) colors.inkPrimary else colors.inkMuted
                    val tabAccessibility = if (showBadge) {
                        "${screen.label}, $reviewCount alerts need review"
                    } else {
                        screen.label
                    }

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("tab-${screen.route}")
                            .semantics { contentDescription = tabAccessibility }
                            .selectable(
                                selected = selected,
                                role = Role.Tab,
                                onClick = { onSelectTab(screen) }
                            )
                            .padding(vertical = 4.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Box(contentAlignment = Alignment.TopEnd) {
                            Icon(
                                imageVector = if (selected) {
                                    screen.selectedIcon
                                } else {
                                    screen.unselectedIcon
                                },
                                contentDescription = null,
                                tint = tint,
                                modifier = Modifier.size(22.dp)
                            )
                            if (showBadge) {
                                Box(
                                    modifier = Modifier
                                        .offset(x = 8.dp, y = (-4).dp)
                                        .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                                        .background(colors.vermilion, CircleShape)
                                        .padding(horizontal = 4.dp)
                                        .testTag("transactions-review-badge"),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = if (reviewCount > 99) "99+" else reviewCount.toString(),
                                        color = Color.White,
                                        style = AppTypography.eyebrowBold.copy(
                                            fontSize = 9.sp,
                                            lineHeight = 11.sp
                                        ),
                                        maxLines = 1
                                    )
                                }
                            }
                        }

                        Text(
                            text = screen.label,
                            color = tint,
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )

                        if (selected) {
                            Box(
                                modifier = Modifier
                                    .size(4.dp)
                                    .background(colors.vermilion, CircleShape)
                                    .testTag("tab-indicator-${screen.route}")
                            )
                        } else {
                            Spacer(modifier = Modifier.height(4.dp))
                        }
                    }
                }
            }
        }
    }
}
