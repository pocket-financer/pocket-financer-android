# Design System — Direction B ("Rams Counterbalance")

Pocket Financer uses the **Direction B ("Rams Counterbalance")** visual language:
warm tactile surfaces, 1dp hairlines, zero drop shadows or gradients, tabular
monospace figures (`tnum`), and full **Paper Light** + **Carbon Dark** support
with an in-app `Auto / Light / Dark` appearance preference (default `Auto`,
following system theme).

See [direction-b-ux-spec.md](direction-b-ux-spec.md) for full screen-by-screen
interaction specs across Android and iOS.

Centralized definitions live in:

- [Color.kt](../app/src/main/java/com/pocketfinancer/ui/theme/Color.kt) —
  `DirectionBColors` (`LightDirectionBColors`, `DarkDirectionBColors`), 4-step
  heatmap outflow/inflow scales, and `DirectionBRadii`.
- [Theme.kt](../app/src/main/java/com/pocketfinancer/ui/theme/Theme.kt) —
  `PocketFinancerTheme` and `PocketFinancerTheme.colors` composition local.
- [AppearancePreferences.kt](../app/src/main/java/com/pocketfinancer/ui/theme/AppearancePreferences.kt) —
  persisted `AppearanceMode` (`AUTO`, `LIGHT`, `DARK`) in `.app_settings`.
- [RamsCounterbalanceMark.kt](../app/src/main/java/com/pocketfinancer/ui/theme/RamsCounterbalanceMark.kt) —
  adaptive vector brand mark (`#121315` / `#FAF8F4` with `#DF4926` / `#E85B3A` vermilion pivot).
- [Type.kt](../app/src/main/java/com/pocketfinancer/ui/theme/Type.kt) —
  Material 3 typography baseline (`PocketFinancerTypography`) with `tnum`.
- [AppTypography.kt](../app/src/main/java/com/pocketfinancer/ui/theme/AppTypography.kt) —
  domain-specific semantic aliases.

## 1. Dual-Font Pairing Rule

- **Sans-Serif (`FontFamily.SansSerif`)**: Descriptions, labels, navigation,
  headings, merchant names, and body copy.
- **Monospace (`FontFamily.Monospace`, `fontFeatureSettings = "tnum"`)**:
  Currency amounts, counts, account codes, timestamps, dates, section eyebrows,
  heatmap metrics, and technical metadata tags.

Keep this pairing consistent across **Home**, **Transactions**, **Review / Edit**,
**Onboarding**, and **Settings**.

## 2. Core Surface & Color Rules

1. **Zero legacy `M3_*` constants**: Always read colors from
   `PocketFinancerTheme.colors` (`canvas`, `surface`, `surfaceRecessed`,
   `inkPrimary`, `inkMuted`, `rule`, `ruleStrong`, `vermilion`, `vermilionSoft`,
   `green`, `greenSoft`, `amber`, `amberSoft`, `heatmap*`).
2. **Hairline hierarchy, zero elevation**: Cards (`16.dp` radius) and rows
   (`12.dp` radius) sit on `surface` with `1.dp` `rule` borders and `0.dp`
   tonal/shadow elevation.
3. **Adaptive edge-to-edge system bars**: `MainActivity` dynamically switches
   light vs. dark system bar styles based on the resolved `AppearanceMode`.
4. **3-Tab Shell**: Bottom navigation exposes exactly **Home**, **Transactions**,
   and **Settings** (with vermilion review count badge on Transactions when
   `openReviewCount > 0`).

## 3. Semantic Aliases (`AppTypography`)

| Alias | Size / Line Height | Weight | Font | Typical Usage |
| :--- | :--- | :--- | :--- | :--- |
| `amountHero` | `32.sp` / `40.sp` | Bold | Monospace (`tnum`) | Heatmap hero total, Verified Ledger Receipt hero |
| `amountMedium` | `22.sp` / `28.sp` | Medium | Monospace (`tnum`) | Statement metrics, summary totals |
| `amountSmall` | `16.sp` / `24.sp` | Medium | Monospace (`tnum`) | Prominent row totals |
| `amountCompact` | `14.sp` / `20.sp` | SemiBold | Monospace (`tnum`) | Timeline & Home activity amounts, statement cards |
| `accountCode` | `12.sp` / `16.sp` | Medium | Monospace (`tnum`) | Account chips (`HDFC ··4821`), filter pills |
| `timestamp` | `11.sp` / `16.sp` | Medium | Monospace (`tnum`) | Timeline `HH:MM` nodes, dates, status stamps |
| `monoBody` | `12.sp` / `16.sp` | Normal | Monospace (`tnum`) | Raw SMS evidence, word-selection chips, diagnostics |
| `monoBodyBold` | `12.sp` / `16.sp` | Bold | Monospace (`tnum`) | Emphasized metrics and status readouts |
| `eyebrow` | `11.sp` / `16.sp` | Medium | Monospace (`tnum`) | Uppercase section eyebrows |
| `eyebrowBold` | `11.sp` / `16.sp` | Bold | Monospace (`tnum`) | Active badges, date headers, heatmap month labels |
| `bodySmallBold` | `12.sp` / `16.sp` | Bold | Sans-Serif | Sender names, emphasized captions |
| `bodyMediumBold` | `14.sp` / `20.sp` | Bold | Sans-Serif | Emphasized body lines |
| `titleSmallBold` | `14.sp` / `20.sp` | Bold | Sans-Serif | Screen headers and sheet titles |

## 4. Spacing Grid (8dp System)

- **Outer screen horizontal margin**: `16.dp` on all top-level columns, lists,
  and headers.
- **Between major sections**: `16.dp`–`20.dp`.
- **Card internal padding**: `14.dp`–`16.dp`.
- **Heatmap tiles**: `14.dp` squares (`3.dp` radius), `3.dp` gaps, `1.dp`
  `ruleStrong` vertical month dividers, `1.5.dp` `inkPrimary` Today inset border.
- **Vertical Timeline rail**: `1.dp` `ruleStrong` day-bounded spine at `42.dp`
  from leading edge, never crossing Date Header bands.
