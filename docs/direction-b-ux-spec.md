# Pocket Financer — Direction B ("Rams Counterbalance") UX & UI Design Specification

> **Canonical Cross-Platform Blueprint** for `pocket-financer-android` (Jetpack Compose) and `pocket-financer-ios` (SwiftUI).  
> **Interactive Behavioral Reference:** `docs/design/direction-b-ux-prototype.html` (open in browser or inspect directly — every screen, interaction, state transition, and visual proportion in the HTML prototype is the approved behavioral target).  
> **Brand Mark SVG:** `docs/design/brand-b-rams-counterbalance.svg`

---

## 1. Design Philosophy & First Principles

- **Direction B (*Rams Counterbalance*) — Swiss Precision Editorial:** Inspired by Dieter Rams / Braun industrial instruments (*"Less, but better"*).
- **Materiality:** Flat warm gallery paper (Light) and machined carbon (Dark), crisp `1px` structural hairlines, disciplined `12–16dp/pt` corner radii, generous breathing room, zero decorative gradients, zero drop shadows, zero fake glassmorphism bloat.
- **Color as Signal Only:** Neutral paper/carbon carries 90% of the interface. Color carries exact semantic meaning:
  - **Signal Vermilion** = Outflow intensity, Needs Review / attention, Amount grounded highlight, destructive actions.
  - **Ledger Green** = Inflow intensity, positive net, Account grounded highlight, healthy / verified states.
  - **Warm Amber** = Direction grounded highlight (`debited` / `credited` / `Sent` / `Spent`).
- **True Cross-Platform Parity with Honest OS Forks:** Same 3 tabs, same tokens, same Cash-Flow Heatmap, same Vertical Timeline, same 4-field Tap-Word Grounded Editor for Review & Edit, same Settings hierarchy. Differences exist *only* where OS capabilities genuinely differ (Android SMS permissions + `llama.cpp` live token stream vs. iOS Shortcuts automation + Apple Foundation Models stage transitions).
- **Theme Default:** **Follow System** (`Auto`), with an explicit in-app `Auto / Light / Dark` override in Settings.

---

## 2. Shared Design Tokens (Exact Values)

### 2.1 Color Palette

| Token | Paper Light (`Auto` Day / `Light`) | Carbon Dark (`Auto` Night / `Dark`) | Usage |
| :--- | :---: | :---: | :--- |
| `canvas` | `#F4F1EA` | `#121315` | Screen background & timeline time-badge mask |
| `surface` | `#FAF8F4` | `#1B1C1F` | Cards, bottom navigation bar, modal sheets |
| `surfaceRecessed` | `#EAE5DA` | `#24262B` | Empty heatmap cells, segmented control wells, timeline date header bands |
| `inkPrimary` | `#121315` | `#F4F1EA` | Primary text, active filter pills, Merchant highlight |
| `inkMuted` | `#68635B` | `#9A958B` | Secondary text, captions, inactive icons/labels |
| `rule` | `#DDD7CB` | `#2B2D32` | `1px` card borders and internal list dividers |
| `ruleStrong` | `#C5BEB0` | `#3E4148` | Vertical timeline spine, month dividers, switch outlines |
| `vermilion` | `#DF4926` | `#E85B3A` | Outflow peak, review dot/badge, Amount highlight, destructive button |
| `vermilionSoft` | `rgba(223,73,38,0.12)` | `rgba(232,91,58,0.18)` | Tinted pill/banner backgrounds (Needs Review header, jump highlight, erase fill) |
| `green` | `#1A7A4C` | `#2CA56A` | Inflow peak, positive net, Account highlight, healthy permission/model status |
| `greenSoft` | `rgba(26,122,76,0.12)` | `rgba(44,165,106,0.18)` | Verified / positive pill tint |
| `amber` | `#B4691E` | `#E09B4B` | Direction grounded token highlight |
| `amberSoft` | `rgba(180,105,30,0.14)` | `rgba(224,155,75,0.20)` | Direction badge tint |

### 2.2 Heatmap 4-Step Intensity Scales

| Level | Outflow (Light) | Outflow (Dark) | Inflow (Light) | Inflow (Dark) |
| :---: | :---: | :---: | :---: | :---: |
| `0` (empty) | `#EAE5DA` | `#24262B` | `#EAE5DA` | `#24262B` |
| `1` | `#F2D2C7` | `#3E241E` | `#CFE4D7` | `#1B3327` |
| `2` | `#EBAA95` | `#6B3224` | `#9AC8AD` | `#205239` |
| `3` | `#E47A5A` | `#A8442C` | `#57A37B` | `#257A50` |
| `4` (peak) | `#DF4926` | `#E85B3A` | `#1A7A4C` | `#2CA56A` |

### 2.3 Typography & Layout Rules
- **UI Text:** Native sans (`SF Pro` on iOS, clean system sans on Android).
- **Numeric / Technical Text:** Monospace with **tabular digits** (`fontFeatureSettings = "tnum"` in Compose; `.monospacedDigit()` / `.monospaced()` in SwiftUI) for all amounts, timestamps, dates, account suffixes (`··4821`), source evidence, and live decoded tokens.
- **No Wrapping on Compact Arrow Readouts:** Directional arrows (`↑`, `↓`) and figures (`₹1.5L`, `₹71.9k`) must always stay on a single line (`maxLines = 1` / `.fixedSize()`).
- **Corner Radii:** Cards & sheets `16dp/pt`; inner rows/buttons/inputs `12dp/pt`; chips/pills full capsule or `8dp/pt`; heatmap cells `3dp/pt`.

---

## 3. Information Architecture (3 Tabs — Full Parity)

Retire Android's standalone `Insights` tab (`Screen.Insights` / `InsightsScreen`). Both Android and iOS standardize on **3 tabs**:

| Tab | Android / iOS Role | Active Indicator |
| :--- | :--- | :--- |
| **Home** | Cash-Flow Heatmap instrument, contextual readout, single quiet engine strip (when active), Needs Review strip (when `> 0`), Recent / Selected-Day activity | Icon + label in `inkPrimary` + `4dp` Vermilion dot underneath |
| **Transactions** | Vertical Chronological Timeline, Search + Direction/Account filters, single deduplicated live processing row, pinned Needs Review queue | Same + Vermilion count badge when `reviewCount > 0` |
| **Settings** | Real, grounded currency, appearance, ingestion/permissions, on-device AI, privacy/erase, and collapsed diagnostics | Same |

---

## 4. Detailed Feature & Interaction Specifications

### 4.1 Home Screen & Cash-Flow Heatmap

1. **Header Bar:**
   - Left: Rams Counterbalance brand mark (`24dp/pt`) + `Pocket Financer` + subtle mono eyebrow `ON-DEVICE · <PRIMARY_CURRENCY>`.
   - Right:
     - **Android:** Compact `Sync` button (triggers 7-day recent SMS scan, or opens Live Engine Inspector if already running).
     - **iOS:** Compact `+ Alert` button (opens Manual Alert Import).
2. **Blocking Setup / Attention Conditions (Only when required):**
   - Unconfirmed primary currency banner (both platforms) or Initial Model Setup / broken SMS permission card (Android) still surface cleanly when blocking action is genuinely required.
   - When healthy & idle, **zero operational banners appear** above the Heatmap.
3. **Hero + Cash-Flow Heatmap Instrument Card:**
   - **Top Header Row:**
     - Left: Context label — defaults to current month (e.g. `DEC 2026 · THIS MONTH`). When a day tile is selected, changes to `<DAY_HEADING>` (e.g. `SAT 29 NOV`) + inline `Reset` button.
     - Right: 3-way segmented control **`Out` | `In` | `Net`** (**default: `Out`**).
     - Multi-currency rule: Pocket Financer never blends currencies without FX rates. If the user has transactions in `> 1` currency, display a compact currency selector pill (`INR ▾`) alongside the mode switch defaulting to primary currency.
   - **Hero Readout (Full Width Below Top Row):**
     - Large tabular mono headline amount matching the active mode (`Out` = outflow total, `In` = inflow total in green, `Net` = signed net).
     - Single-line breakdown beneath: mode label (`Outflow` / `Inflow` / `Net cash flow`) + inline `↑ <inflow>` (green, non-wrapping) + inline `↓ <outflow>` (vermilion, non-wrapping).
   - **Horizontally Scrollable Heatmap Grid:**
     - **7 rows** (Mon–Sun) with pinned left weekday rail (`M`, `W`, `F`, `S`).
     - **Scroll anchor:** Defaults scrolled all the way to the **right edge (Today)**, scrolling left into prior months. Today's tile has a crisp `1.5dp` inset border in `inkPrimary`.
     - **Clean Month-Column Breaks:** Each month begins on its own column aligned to its true weekday row (empty slots before the 1st of the month stay blank), separated from the preceding month by a straight `1px` vertical hairline (`ruleStrong`) with a breathing gutter and a clickable uppercase mono month header (`SEP ↗`, `OCT ↗`, `NOV ↗`, `DEC ↗`; include year on January crossings e.g. `JAN '26 ↗`).
     - **Intensity Scaling (Percentile Bucketing):** Never use linear max-scaling. Compute thresholds from non-zero daily values in the active currency across the loaded range at **P28 / P58 / P84** → levels `1..4`.
       - `Out` mode: `out1..out4` on daily debits.
       - `In` mode: `in1..in4` on daily credits.
       - `Net` mode: diverging `in1..in4` for `net > 0`, `out1..out4` for `net < 0`, `surfaceRecessed` for no activity, and `surfaceRecessed` with a subtle center ring/dot for non-zero balanced days (`in == out`).
     - **Empty / Day-1 State:** Render a clean trailing 12-week grid of recessed empty cells with Today framed so the instrument looks purposeful even with 0 transactions.
   - **Tap-a-Month → Monthly Statement Sheet:**
     - Tapping any month label opens a modal bottom sheet displaying:
       1. 3-up Cash Flow cards (`Outflow`, `Inflow`, `Net`).
       2. `Top Outflow Merchants` (ranked horizontal progress bars using real grounded merchant names — no speculative AI categories).
       3. `By Account` split (entry count, outflow, inflow per account).
   - **Tap-a-Day → Coupled Activity Feed + Contextual Timeline Jump:**
     - Tapping any day tile locks a `inkPrimary` selection ring onto that tile (tapping again clears selection), updates the Hero Readout to that day, and filters the Activity Feed below to that day's transactions.
     - **Activity Feed Header Action (`Timeline ›`):**
       - **No day selected:** Enabled `Timeline ›` → switches to `Transactions` at the top (latest).
       - **Selected day has ≥ 1 entry:** Enabled `Timeline (<d MMM>) ›` → switches to `Transactions`, clears conflicting search/direction/account filters so the day is guaranteed visible, scrolls directly to that date's section header, and highlights that header band with a `vermilionSoft` tint + `3dp` Vermilion left bar.
       - **Selected day has 0 entries:** Disabled & muted (`~35%` opacity, non-clickable) right next to `"No verified entries on this day"`.
4. **Compact Needs Review Strip:**
   - Rendered **only when `openReviewCount > 0`**. Single card with Vermilion dot, `"<N> alert(s) need review"`, and `"Review ›"` action opening the review flow.

---

### 4.2 Transactions Screen — Vertical Chronological Timeline

1. **Ordering (Locked):** **Monotonic Newest-First** — days ordered newest-first (`TODAY` → `YESTERDAY` → older) AND entries within each day ordered newest-first (`18:42` → `08:51`). Scrolling downward always moves continuously backward in time; freshly captured transactions appear at the very top of `TODAY`.
2. **Sticky Top Chrome (Unified Parity):**
   - Header: `Transactions` + eyebrow `CHRONOLOGICAL TIMELINE`, plus Search icon button and platform action (`Sync` on Android, `+ Import` on iOS). Expanding Search replaces the header inline with a crisp search bar (`Merchant, amount, account…`).
   - Horizontal filter strip: Direction pills (`All`, `Out`, `In`) `|` Account pills (`All Accounts`, each owned account e.g. `HDFC ··4821`, plus `Unassigned` if any exist). Active pills use inverted `inkPrimary` fill + `canvas` text.
3. **Pinned Active Sections Above Timeline (Only when non-empty):**
   - **Single Deduplicated Live Processing Row** (see §4.4).
   - **Pinned `Needs Review (N)` Card** with `vermilionSoft` header band; tapping any item opens the Unified 4-Field Grounded Editor in Review mode.
4. **Day-Bounded Vertical Timeline:**
   - **Date Header Band:** Full-width bar on `surfaceRecessed` bordered top & bottom by `rule`: left shows uppercase mono date (`TODAY · THU 04 DEC`, `YESTERDAY · WED 03 DEC`, `SAT 29 NOV`), right shows daily inflow (`+₹...` in green) and outflow (`−₹...` in muted/ink).
   - **Vertical Spine:** A `1px` line (`ruleStrong`) runs vertically through the left rail (`~42dp/pt` from leading edge), **starting cleanly beneath the Date Header and terminating at the day's last transaction** — breaking cleanly across date boundaries (never running through date headers).
   - **Overlapping Time Nodes:** Centered over the vertical rail for each entry is a `canvas`-filled pill bordered by `rule` containing a `6px` semantic dot (`vermilion` for debit, `green` for credit) + tabular mono `HH:MM`.
   - **Entry Row (Right of Rail):** Compact `surface` card bordered by `rule`: Merchant name + account label (`HDFC ··4821`) on left; signed tabular mono amount on right (`green` for credit, `inkPrimary` for debit).
5. **Verified Ledger Receipt (Tap any Transaction):**
   - Header: `VERIFIED LEDGER RECEIPT` + **`Edit`** button (enabled on **BOTH Android and iOS**) + Close button.
   - Body:
     - Hero card (Direction eyebrow, large tabular mono amount, Merchant).
     - Metadata card (`Account`, `Timestamp`, `Extraction / Audit`).
     - **Separate Local Evidence Card** (retained locally for saved transactions on both platforms):
       - **Android:** Header `SOURCE SMS · LOCAL EVIDENCE`, inner top bar `from <sender>`, monospace full raw SMS body.
       - **iOS:** Header `SOURCE ALERT · LOCAL EVIDENCE`, monospace full forwarded alert body (`InboxAlert.rawBody`), showing `from <sender>` *only* if `sender` is non-empty.
     - **`Delete Transaction`** button (destructive vermilion, with confirmation dialog).

---

### 4.3 Unified 4-Field Tap-Word Grounded Editor (Review & Edit — Both Platforms)

One reusable UI component powers **both** resolving `Needs Review` alerts **and** editing saved transactions across **both Android and iOS**:

1. **Context Banner:**
   - In **Review mode:** `"Why review: <reason>"`.
   - In **Edit mode:** `"Select a field below and tap words in the source SMS / alert to update this saved transaction."`
2. **Step 1 — 2×2 Field Selector Switches:**
   - **`Merchant`** (`inkPrimary` highlight, **multi-word** toggleable)
   - **`Amount`** (`vermilion` highlight, **multi-word** toggleable — e.g. `INR` + `1,450.00` or `Rs.` + `640.00`, sorted by token index and parsed cleanly to exact minor units)
   - **`Direction`** (`amber` highlight, word-grounded — tapping words like `debited` / `Spent` / `Sent` / `credited` / `received` auto-infers Debit/Credit — **plus** an explicit `Debit | Credit` segmented switch shown whenever `Direction` is active so ambiguous or wording-free alerts are always solvable!)
   - **`Account`** (`green` highlight, **multi-word** toggleable — e.g. `HDFC` + `Bank` + `A/c` + `*4821` or `ICICI` + `Card` + `XX9012`, sorted by token index with owned account matching/creation)
3. **Step 2 — Tap-Word Source Evidence Box:**
   - Source SMS / Alert rendered as tappable monospace word chips inside a `surface` frame (`ruleStrong` border). Tapping a word assigns it to the currently selected field and highlights it in that field's semantic color (automatically unassigning it from any previous field).
4. **Optional Manual Fallback (Collapsed Disclosure):**
   - Subtle expandable `"Type custom value / Pick saved account"` section beneath the token box for edge cases where a merchant code is cryptic (e.g. `RAZORPAY*BLRTK` → `Blue Tokai`), the user wants to switch to a different owned account, or no source body is attached. Keeps box-tapping as the effortless 95% default.
5. **Footer Actions:**
   - **Review mode:** `Not a Transaction` (discards/scrubs to body-free tombstone) + `Save Grounded Entry`.
   - **Edit mode:** `Cancel` + `Save Corrections` (commits projection edit & preserves audit revision history).

---

### 4.4 Live Processing Transparency Architecture (Fixing Home/Transactions Redundancy)

Replaces the previous Android redundancy where `TransactionsScreen` could render *both* a generic unsettled Room `"Processing"` card and `SmsPipelineActivityCard` for the exact same SMS, while `HomeScreen` duplicated full telemetry cards and sheets.

1. **Single Root Sheet (`LiveEngineInspectorSheet`):**
   - Lifted to the app root (`PocketFinancerRoot` on Android; `AppRootView` on iOS).
   - **Android:** Displays Source SMS, 4-stage pipeline (`1 · Deterministic Prefilter` → `2 · Local Prompt & Context` → `3 · Grounded Selection` → `4 · Encrypted Persistence` with `DONE / LIVE / WAIT` statuses), **Live Decoded Tokens** streaming terminal box (`tok/s` + real-time token delta from `llama.cpp`), and `Stop Active Sync`.
   - **iOS:** Displays forwarded alert text and honest Apple Foundation Models stage transitions (no fake token streaming).
2. **Zero Duplicate Cards:**
   - **Home:** At most **one compact 40dp strip** while work is running (`pulsing vermilion dot` · `Local engine active` · `1/3 · Decoding` · `Inspect →`). Disappears completely when idle.
   - **Transactions:** **One single deduplicated live row** above `Needs Review` (`Processing · <sender>` · `Live Tokens →` on Android / `Details →` on iOS). Any in-flight operation currently represented by live telemetry **must suppress** its corresponding unsettled `sms_processing_operations` DB row so two cards never represent the same SMS.
   - Tapping `Inspect` / `Live Tokens →` from *either* tab opens the exact same root `LiveEngineInspectorSheet`.

---

### 4.5 Settings Screen (Grounded Android & iOS Parity)

Plain `Settings` title (no buzzword subtitles) grouped cleanly into 6 sections matching real codebase functionality:

1. **Currency & Appearance (Shared):**
   - Primary currency picker + explicit two-step `Confirm <CODE>` / `Confirmed <CODE>` button (with immutable-snapshot explanation).
   - `Appearance` 3-way segmented control: `Auto` (Follow System) · `Light` · `Dark`.
2. **SMS & Permissions (Android) / Shortcuts Ingestion (iOS):**
   - *Android:* `Automatic SMS processing` switch + 3 real permission health rows (`Read messages`, `Receive new alerts`, `Background progress notifications`) showing `Allowed` (green) vs `Needs attention` (vermilion) with inline recovery buttons (`Restore SMS access` / `Allow notifications` / `App settings`) only when needed.
   - *iOS:* `Automation Setup` navigation link, `ShortcutsLink` / Open Shortcuts, and `Retry Saved Alerts`.
3. **On-Device AI:**
   - *Android:* Active selected model (`Qwen3-0.6B Q8_0`, etc.), live status (`Ready` / `Downloaded` / `Downloading` / `Not prepared`), download progress panel, and Recommended Model Upgrade section when applicable.
   - *iOS:* `Apple Foundation Models` availability status + `Strict span coordinate check` switch.
4. **Data & Privacy:**
   - Accurate plain-English copy: saved transactions retain original SMS/alert sender & body locally inside the encrypted database as audit evidence; rejected non-transactions are erased into body-free tombstones; no cloud sync.
   - *(iOS)* `How your data is handled` & `Show Onboarding Again`.
   - Destructive **`Erase all local financial data`** button (`vermilion` text & border on `vermilionSoft` fill), safely disabled while model/import work runs.
5. **Advanced Diagnostics (Collapsed Accordion by Default):**
   - *Android:* `Use GBNF grammar` switch, `Strict span coordinate check` switch, `Device Hardware` (`RAM`, `GPU`, `CPU` features, `Storage`), and `Llama Engine` (`Status`, artifact info, `Load / Unload`).
   - *iOS:* `Local Inbox Diagnostics` counts (`Waiting`, `Needs review`, `Imported`, `Rejected safely`, `Duplicates`).
6. **About:** App name, version, and local-first summary.

---

## 5. Phased Implementation Plan (Android + iOS)

Execute phase by phase, verifying builds and tests after every phase:

- **Phase 1 — Direction B Theme & Tokens Foundation**
  - Android: Update `ui/theme/{Color,Theme,Type,AppTypography}.kt`, add `Auto / Light / Dark` appearance preference store, add Rams Counterbalance vector logo composable.
  - iOS: Add `Shared/Theme/` Direction B token system (`Color`, `Typography`, `Surface` modifiers) + `Auto / Light / Dark` `@AppStorage` preference + Rams Counterbalance SwiftUI `Shape`/vector mark.
- **Phase 2 — 3-Tab Shell & Root Deduplicated Live Engine Inspector**
  - Android: Remove `Screen.Insights` from bottom tabs (`PocketFinancerRoot.kt`, `Screen.kt`), lift unified `LiveEngineInspectorSheet` to `PocketFinancerRoot`, deduplicate `processingOperations` against live telemetry in `TransactionsViewModel`/`TransactionsScreen`, and replace Home's stacked banners with the single compact active strip.
  - iOS: Style `MainTabView` to Direction B 3-tab bar with review badge, lift unified processing inspector sheet to `AppRootView`, and align Home's compact active strip + Transactions' single live row.
- **Phase 3 — Home & Cash-Flow Heatmap + Monthly Statement Sheet**
  - Android & iOS: Build the shared-math Cash-Flow Heatmap (`Out | In | Net` defaulting to `Out`, P28/P58/P84 percentile bucketing, clean month-column breaks with vertical hairlines, tap-a-day coupling, tap-a-month Monthly Statement Sheet, and Jump-to-Day navigation into Transactions with disabled button state on empty days).
- **Phase 4 — Vertical Timeline Ledger & Unified 4-Field Grounded Editor**
  - Android & iOS: Build the Monotonic Newest-First day-bounded Vertical Timeline with overlapping `HH:MM` nodes + unified Search/Direction/Account filter bar + Verified Ledger Receipt (separate Local Evidence card).
  - Android & iOS: Reskin 4-field tap-word Grounded Review (`Merchant`, `Amount`, `Direction` + fallback switch, `Account`) to Direction B and wire **Edit Transaction** on both platforms to reuse the exact same Grounded Word-Selection Editor (plus collapsible manual fallback).
- **Phase 5 — Settings Redesign, Onboarding Alignment & End-to-End Verification**
  - Android & iOS: Restyle `SettingsScreen.kt` and `SettingsView.swift` into the 6 clean Direction B groups (preserving every real control & safety boundary).
  - Run full Android unit + Compose UI tests (`./gradlew testDebugUnitTest` + visual verification on emulator) and iOS test suite (`./scripts/test.sh` where macOS/Xcode is available, plus strict Swift compilation/parity audit).
