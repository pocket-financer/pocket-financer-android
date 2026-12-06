package com.pocketfinancer.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight

/**
 * App-specific semantic typography aliases for Pocket Financer (Rams Counterbalance).
 *
 * All financial amounts, timestamps, dates, account suffixes, source evidence,
 * and decoded-token telemetry styles enforce Monospace with tabular numerals
 * (`fontFeatureSettings = "tnum"`).
 */
object AppTypography {

    // ── FINANCIAL AMOUNTS ───────────────────────────────────────────────

    /**
     * Hero financial amount — large tabular monospaced number for primary balances.
     * Backed by M3 headlineLarge (32sp / 40sp) + Monospace + Bold + tabular digits.
     */
    val amountHero: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.headlineLarge.copy(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontFeatureSettings = TABULAR_NUMERALS_FEATURE
        )

    /**
     * Medium financial amount — for secondary totals and monthly summary cards.
     * Backed by M3 titleLarge (22sp / 28sp) + Monospace + Medium + tabular digits.
     */
    val amountMedium: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.titleLarge.copy(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Medium,
            fontFeatureSettings = TABULAR_NUMERALS_FEATURE
        )

    /**
     * Small financial amount — for inline amounts in lists and cards.
     * Backed by M3 titleMedium (16sp / 24sp) + Monospace + tabular digits.
     */
    val amountSmall: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.titleMedium.copy(
            fontFamily = FontFamily.Monospace,
            fontFeatureSettings = TABULAR_NUMERALS_FEATURE
        )

    /**
     * Compact financial amount — for amounts in dense layouts and arrow readouts.
     * Backed by M3 bodyMedium (14sp / 20sp) + Monospace + SemiBold + tabular digits.
     */
    val amountCompact: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.bodyMedium.copy(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.SemiBold,
            fontFeatureSettings = TABULAR_NUMERALS_FEATURE
        )

    // ── FINANCIAL METADATA ──────────────────────────────────────────────

    /**
     * Account code / identifier — tabular monospaced label for account info.
     * Backed by labelMedium (Monospace, 12sp / 16sp, tnum).
     */
    val accountCode: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.labelMedium.copy(
            fontFeatureSettings = TABULAR_NUMERALS_FEATURE
        )

    /**
     * Timestamp / metadata tag — smallest tabular monospaced text for HH:MM and dates.
     * Backed by labelSmall (Monospace, 11sp / 16sp, tnum).
     */
    val timestamp: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.labelSmall.copy(
            fontFeatureSettings = TABULAR_NUMERALS_FEATURE
        )

    /**
     * Monospaced body — for source SMS evidence, reference codes, and decoded tokens.
     * Backed by M3 bodySmall (12sp / 16sp) + Monospace + tabular digits.
     */
    val monoBody: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.bodySmall.copy(
            fontFamily = FontFamily.Monospace,
            fontFeatureSettings = TABULAR_NUMERALS_FEATURE
        )

    /**
     * Monospaced body bold — for emphasized monospaced metrics and live readouts.
     * Backed by M3 bodySmall (12sp / 16sp) + Monospace + Bold + tabular digits.
     */
    val monoBodyBold: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.bodySmall.copy(
            fontFamily = FontFamily.Monospace,
            fontWeight = FontWeight.Bold,
            fontFeatureSettings = TABULAR_NUMERALS_FEATURE
        )

    // ── LABELS & EYEBROWS ────────────────────────────────────────────────

    /**
     * Eyebrow label — smallest text for uppercase section labels and status badges.
     * Backed by labelSmall (Monospace, 11sp / 16sp / Medium, tnum).
     */
    val eyebrow: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.labelSmall.copy(
            fontFeatureSettings = TABULAR_NUMERALS_FEATURE
        )

    /**
     * Eyebrow bold — for emphasized section labels, month labels, and prominent badges.
     * Backed by labelSmall (11sp / 16sp / Monospace) + Bold + tabular digits.
     */
    val eyebrowBold: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.labelSmall.copy(
            fontWeight = FontWeight.Bold,
            fontFeatureSettings = TABULAR_NUMERALS_FEATURE
        )

    // ── BODY EMPHASIS ───────────────────────────────────────────────────

    val bodySmallBold: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.bodySmall.copy(
            fontWeight = FontWeight.Bold
        )

    val bodyMediumBold: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.bodyMedium.copy(
            fontWeight = FontWeight.Bold
        )

    // ── NAVIGATION & STRUCTURE ──────────────────────────────────────────

    val screenHeader: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.titleLarge.copy(
            fontWeight = FontWeight.Bold
        )

    val sectionHeading: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.titleMedium

    val sectionHeadingBold: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.titleMedium.copy(
            fontWeight = FontWeight.Bold
        )

    val titleSmallBold: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.titleSmall.copy(
            fontWeight = FontWeight.Bold
        )

    val headlineLargeBold: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.headlineLarge.copy(
            fontWeight = FontWeight.Bold
        )

    val headlineMediumBold: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.headlineMedium.copy(
            fontWeight = FontWeight.Bold
        )

    val headlineSmallBold: TextStyle
        @Composable @ReadOnlyComposable
        get() = MaterialTheme.typography.headlineSmall.copy(
            fontWeight = FontWeight.Bold
        )
}
