# Changelog

All notable changes to StillCent are recorded here by Release Please.

## [2.0.0](https://github.com/stillcent/stillcent-android/compare/v1.3.0...v2.0.0) (2026-12-16)


### ⚠ BREAKING CHANGES

* rebrand to StillCent ([#69](https://github.com/stillcent/stillcent-android/issues/69))

### Features

* add 3-mode SMS processing and scheduled daily sync prompt ([#63](https://github.com/stillcent/stillcent-android/issues/63)) ([2dc69d0](https://github.com/stillcent/stillcent-android/commit/2dc69d04287f27e4cdefa2702c4d9a7feb8c3dd7))
* add flexible evidence grounding in SMS validator ([#66](https://github.com/stillcent/stillcent-android/issues/66)) ([7003dd0](https://github.com/stillcent/stillcent-android/commit/7003dd05a5c7268d0e896ff417a31534ef45205f))
* **alert-pipeline:** implement alert-pipeline/2 across :notifications, :data, :pipeline, :hardware, and :app ([#67](https://github.com/stillcent/stillcent-android/issues/67)) ([06b9814](https://github.com/stillcent/stillcent-android/commit/06b9814aff368591ed254e4a47a3ab8c04f26064))
* Direction B (Rams Counterbalance) UX redesign (Phases 1-5) ([#60](https://github.com/stillcent/stillcent-android/issues/60)) ([1d99985](https://github.com/stillcent/stillcent-android/commit/1d99985d0e267f7462b25e146bfd409b8e210449))
* rebrand to StillCent ([#69](https://github.com/stillcent/stillcent-android/issues/69)) ([f018edb](https://github.com/stillcent/stillcent-android/commit/f018edbe79f5ad56d3962bc36809fd027db569b4))


### Bug Fixes

* harden 3-mode SMS processing, daily sync prompt, and Home Sync UX ([#65](https://github.com/stillcent/stillcent-android/issues/65)) ([de41f10](https://github.com/stillcent/stillcent-android/commit/de41f103d02342c19eb72648159af99040baa929))
* resolve remaining cleanup audit issues across pipeline, native, and UI ([#59](https://github.com/stillcent/stillcent-android/issues/59)) ([8bb5b88](https://github.com/stillcent/stillcent-android/commit/8bb5b88993800586ce7e80bf0191e2165ef4878f))

## [1.3.0](https://github.com/stillcent/stillcent-android/compare/v1.2.0...v1.3.0) (2026-12-02)


### Features

* add optional strict span-coordinate verification ([#56](https://github.com/stillcent/stillcent-android/issues/56)) ([62b6e6a](https://github.com/stillcent/stillcent-android/commit/62b6e6abeabe5068e2acdf3a6979e355bba9a0ff))
* consolidate SMS processing pipeline ([#53](https://github.com/stillcent/stillcent-android/issues/53)) ([59a8efb](https://github.com/stillcent/stillcent-android/commit/59a8efb7619c6ac3f88f192db1bb86d0e1baf62f))


### Bug Fixes

* **ci:** inject SettingsViewModel IO dispatcher and cache Robolectric jars ([#58](https://github.com/stillcent/stillcent-android/issues/58)) ([a03cc26](https://github.com/stillcent/stillcent-android/commit/a03cc263fb91661010b0152207618bea1a5a6653))

## [1.2.0](https://github.com/stillcent/stillcent-android/compare/v1.1.0...v1.2.0) (2026-08-14)


### Features

* unify on-device SMS processing details ([49b5cb0](https://github.com/stillcent/stillcent-android/commit/49b5cb0850074e7499841866c735b9ae40dddcf9))


### Bug Fixes

* show automatic SMS processing activity ([#36](https://github.com/stillcent/stillcent-android/issues/36)) ([3e1e6f5](https://github.com/stillcent/stillcent-android/commit/3e1e6f58af513f345b4ff8fff7a08f2ddbd055de))

## [1.1.0](https://github.com/stillcent/stillcent-android/compare/v1.0.1...v1.1.0) (2026-08-04)


### Features

* add cancellable SMS processing ([e2df3d9](https://github.com/stillcent/stillcent-android/commit/e2df3d9cee0ebe461107ce3adbaa65c8afb14eeb))
* surface model download progress and upgrades ([#24](https://github.com/stillcent/stillcent-android/issues/24)) ([390abf6](https://github.com/stillcent/stillcent-android/commit/390abf663b70a87c950739e28e5cff180cb28c4e))


### Bug Fixes

* improve model download throughput ([#25](https://github.com/stillcent/stillcent-android/issues/25)) ([04e58ea](https://github.com/stillcent/stillcent-android/commit/04e58ea00b2a19d52ea6e400fd822e541c24ca5b))

## [1.0.1](https://github.com/stillcent/stillcent-android/compare/v1.0.0...v1.0.1) (2026-07-29)


### Bug Fixes

* **ci:** accept v2 apksigner certificate labels ([#16](https://github.com/stillcent/stillcent-android/issues/16)) ([bfa61b9](https://github.com/stillcent/stillcent-android/commit/bfa61b904682bc626bc24d16db4cbb57cdbe8137))
* close trustworthy first-run integrity gaps ([#21](https://github.com/stillcent/stillcent-android/issues/21)) ([d569a4d](https://github.com/stillcent/stillcent-android/commit/d569a4d23226aedc2066462312a64bb12b255bfb))

## [1.0.0](https://github.com/stillcent/stillcent-android/compare/v0.1.0...v1.0.0) (2026-07-27)


### Features

* **data:** add SLM telemetry columns and Room DB migration version 3 ([a88d680](https://github.com/stillcent/stillcent-android/commit/a88d68086ce0aec64cad813269e7a3fbf5ca8bf5))
* make first-run ingestion trustworthy ([81bccf8](https://github.com/stillcent/stillcent-android/commit/81bccf89b19b72dc78cca166daad5b56aee3e8a6))
* **telemetry:** record and display SLM execution metrics in transactions detail view ([5b98d1a](https://github.com/stillcent/stillcent-android/commit/5b98d1aee9c300ca47e38de4712f9242ce54efdb))


### Continuous Integration

* automate stable Android releases ([3aef332](https://github.com/stillcent/stillcent-android/commit/3aef332012de5e72b7d87b56fba25ed616c813b8))

## 0.1.0 (2026-06-08)

### Features

- Published the initial development preview.
