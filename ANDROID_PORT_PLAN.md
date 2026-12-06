# Halley Android Native Port Plan

Status: **working debug beta builds successfully; device validation and strategy hardening remain.**
Target branch: `android-native-port`
Repository: `karakasfufu/Halley`

> The Android port is a native Kotlin/Jetpack Compose application. The current Python `regime.py` classifier is deterministic trend/volatility/breadth logic, not an HMM; the Android implementation follows that deterministic design.

## Verified implementation

The following are implemented in the Android branch:

- Kotlin + Jetpack Compose dashboard and Room/SQLite persistence with migrations through schema version 10.
- Yahoo Finance daily OHLCV adapter for BIST `.IS` symbols, local price cache, technical snapshots and XU100 benchmark retrieval.
- Technical indicators: SMA/EMA, Wilder RSI, MACD, ATR, ADX, Bollinger/squeeze, volume ratio, OBV trend, turnover estimate, support/resistance, 52-week range, swing low and relative strength.
- Data-quality checks for stale weekday data, large gaps, unusual daily moves, missing OHLC, zero volume and locked daily candles.
- BIST calendar rules for configured holidays, half-days and effective trading dates. Future calendar coverage still needs maintenance and parity validation.
- KAP company-universe Excel import and cached ticker list; sequential 25-symbol scan batches.
- KAP disclosure-list headlines and six RSS sources with freshness filtering and ticker/company matching.
- Optional manual `gpt-5-mini` news analysis using a user-provided API key encrypted with Android Keystore. Token/cost estimates and a default monthly spend guard are stored locally.
- Deterministic market-regime classification, risk/data gates, and breakout/pullback/support trade-plan scenarios.
- Manual real-trade journal, local scan-complete notifications and WorkManager daily/initial/manual scan scheduling.
- SMA 20/50 baseline historical backtest with next-session-open entries, ATR stops, 2R targets, costs, position sizing, drawdown, win rate, profit factor and expectancy.
- Virtual-trade lifecycle evaluation: limit and breakout entries, expiry, partial TP1, breakeven stop, TP2, time exit, gap-aware stops, conservative same-candle handling and estimated transaction costs.
- Separate append-only virtual-trade lifecycle event table and full-history virtual-trade dashboard summary.
- Unit tests for indicators, trade-plan/regime behavior, baseline backtest and virtual-trade lifecycle.
- GitHub Actions successfully ran unit tests and assembled/uploaded a **debug APK** from commit `120865fe7956e9fd30d0040e7c3b70bf2312c0cc` (workflow run 47614045448). This confirms CI compilation and tests, not installation or runtime behavior on a physical phone.

## Remaining work, in priority order

### P0: Device and scan reliability
- Install and exercise the debug APK on a physical Samsung/Android device.
- Verify first launch, Room migrations, permissions, API-key storage, offline behavior and network recovery.
- Test full-universe coverage, KAP refresh fallback, Yahoo throttling, missing symbols and partial batches.
- Persist and expose scan progress, last successful date, source failures and exact coverage; do not present a partial scan as a complete scan.
- Verify WorkManager behavior after app closure, reboot, battery saver and force-stop. Android may defer background work.

### P1: Prediction auditability and performance
- Upgrade the lifecycle event log into a true immutable prediction ledger: persist the source price/technical snapshot, regime, news-analysis reference, scenario, risk levels, data freshness and strategy version at signal creation.
- Add portfolio-level and segmented reporting: expectancy, profit factor, drawdown, exposure, win/loss distribution, ticker/scenario/regime breakdown and sample counts.
- Keep original prediction inputs immutable; later price updates must never rewrite the historical signal snapshot.

### P1: Python strategy parity
- Build approved Python reference fixtures for indicator, regime, trade-plan and risk outputs.
- Compare Kotlin results to fixtures with documented tolerances.
- Port and validate the Python event backtest/pilot without look-ahead or survivorship leakage. The current SMA 20/50 Android backtest is only a baseline, not full strategy parity.
- Add opportunity ranking/ready screen only after ranking rules and parity are testable.

### P2: News and event-risk completeness
- Add KAP disclosure detail/body/PDF extraction and robust retry/backfill/coverage tracking.
- Port the Python two-stage news filter/deep analysis, duplicate handling, alias matching and second-opinion checks.
- Add corporate-action and macro-calendar risk enrichment with source timestamps and explicit missing-data states.

### P2: Operational hardening and release
- Add encrypted export/restore and user-controlled data backup.
- Improve scan status/history and actionable source-health messages.
- Prepare signed release APK/AAB, app icon, privacy disclosures and Play Store materials.
- Run regression tests on supported Android versions and physical devices.

## Architecture and boundaries

- UI: Kotlin + Jetpack Compose.
- Local persistence: Room/SQLite.
- Scheduling: WorkManager for resilient daily work; continuous foreground watch mode is not implemented and must remain explicitly user-controlled if added.
- Market/news retrieval requires internet. Yahoo Finance chart access is unofficial, may be delayed, rate-limited or changed; never treat it as exchange-authoritative real-time data.
- Optional AI analysis sends selected news text to OpenAI and requires the user's own API key. It is not on-device AI and may incur API charges.
- No user-operated VPS/backend is required or planned.
- No broker integration or automatic order execution.

## Acceptance criteria for a dependable beta

- A physical-device install and smoke test passes.
- Scan completion reports scanned/expected tickers, date coverage, source errors and last successful run.
- Stale, incomplete or invalid market data cannot produce a fresh signal.
- Kotlin outputs match approved Python reference fixtures.
- Prediction records retain immutable, reproducible source snapshots and strategy versions.
- Virtual-trade and backtest reports disclose costs, assumptions, sample sizes and limitations.
- Daily scheduling, restart recovery, offline behavior and API-key protection are tested.
- CI unit tests and debug APK build pass on the latest branch head.

## Non-goals

- Automatic trading or broker orders.
- A cloud-hosted backend or database.
- Guaranteed uninterrupted 24/7 execution.
- Treating Yahoo Finance as real-time exchange data.
- Changing strategy thresholds without reproducible validation.
