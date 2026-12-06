# Android Native Port Plan

Status: active implementation; first native Android milestone is in progress. Source parity, full backtest and device validation remain incomplete.
Target branch: android-native-port
Source project: Halley (BIST news radar and swing-trade analysis), currently Python 3.9 + Streamlit + SQLite.

## Current implementation status

Implemented in the current branch:
- Kotlin/Compose dashboard and Room database with migrations through schema v8.
- Yahoo daily OHLCV adapter and local cache.
- SMA/EMA, RSI, MACD, ATR, ADX, Bollinger/squeeze, volume ratio, OBV direction, average traded value, support/resistance, 52-week range, swing low and relative strength.
- Python reference-value tests for core indicator outputs.
- BIST 2026 holidays, known 2027 fixed holidays, half-days and effective trading-date logic.
- KAP company-list Excel import, cached local ticker universe, 25-symbol sequential scan batches.
- KAP disclosure-list headlines and six RSS sources with ticker matching.
- Optional manual gpt-5-mini news scoring using a user-provided API key encrypted by Android Keystore; local token/cost estimates and a default $10 monthly guard.
- First-pass BIST trend/ATR-percentile/breadth regime classifier matching the current Python regime.py design.
- Risk gates and breakout/pullback/support entry scenarios; positive news context is required before an entry plan is emitted.
- Manual on-device trade journal, local scan-complete notifications, and GitHub Actions debug-APK build/test workflow.

Not yet complete or validated:
- The Android build currently has a known earlier compile failure in the trade-plan module; fixes were committed after that failed run, but a fresh successful CI run is still pending.
- No APK artifact has yet been produced from the current head.
- Full KAP detail-page/PDF attachment extraction, Python's two-stage news filter/deep analysis, second opinion, alias-based RSS matching, corporate-event and macro-calendar risk enrichment are not ported.
- The Python event backtest/pilot, automatic virtual trade evaluation, immutable prediction ledger, opportunity ranking/ready screen, performance reports and calibration are not ported.
- Continuous foreground watch mode, boot recovery, scan progress/status history, import/export and encrypted backup are not ported.
- No Samsung device installation or real-network integration test has been performed.

## Product goal

A native Android app that runs its analysis locally on the device, stores its data locally, and does not require a user-operated VPS or backend. Network access is still required for market/news data and, if retained, remote AI analysis.

The app is an analysis and decision-support tool only. It does not place broker orders. The user continues to execute trades manually.

## Existing source capabilities to preserve

- KAP disclosure collection and issuer/ticker matching.
- RSS news collection and article extraction.
- Structured news analysis, scoring, confidence, persistence decay, duplicate handling, and second-opinion checks.
- Yahoo Finance daily OHLCV history.
- Technical indicators and BIST 100 relative strength.
- Market regime, trade plans, entry scenarios, SL/TP, liquidity and event-risk checks.
- Watchlist, Bekçi monitoring, ready opportunities, trade journal, immutable prediction ledger, backtest/pilot records, and performance views.
- Existing safeguards: stale/critical price data blocks plans; missing data is not treated as neutral; no automatic broker execution.

## Android architecture

- Kotlin + Jetpack Compose: screens and navigation.
- Room (SQLite): local persistence and versioned migrations.
- Repository layer: source-independent interfaces for prices, KAP, RSS, and local records.
- Yahoo data adapter: daily OHLCV retrieval for .IS symbols; cache, retry/backoff, rate-limit handling, freshness checks, and source-health status.
- Kotlin analysis modules: port deterministic calculations first (technical indicators, relative strength, regime inputs, risk/SL/TP, scoring).
- WorkManager: resilient once-daily scan and catch-up after app/device restart.
- User-started foreground service: optional continuous watch mode with a persistent notification; not a promise of uninterrupted execution under Android/OEM power management.
- Android NotificationManager: local alerts; no push-notification server needed for alerts generated on-device.
- Android Keystore: protect locally stored credentials/tokens.
- Export/import: encrypted database backup and CSV export.

## Important boundary: local processing vs external services

- Price and news retrieval require internet.
- Yahoo Finance is not a supported official public market-data API for this use. The existing Python project uses the community yfinance package. The Android adapter must be isolated and defensive; Yahoo access may change, be delayed, rate-limited, or disallowed by applicable terms. Never create a trade signal from stale or incomplete data.
- The current Halley news-analysis path uses OpenAI gpt-5-mini. Keeping that feature means sending selected news text to the OpenAI API and requires an API key and internet. This is not an on-device LLM and is not a user-operated backend. If strict offline/on-device AI is required, it is a separate scope and will not be feature-equivalent by default.
- KAP and RSS are external sources, even though collection and processing run on Android.
- No Firebase/FCM is required for locally generated notifications. No VPS, cloud database, or app-owned backend is planned.

## Android execution policy

- Daily full-universe scan: unique WorkManager job, network-connected constraint, optional charging/Wi-Fi preference.
- Continuous watch: explicit user opt-in foreground service, visible ongoing notification, adjustable watchlist/interval, pause/stop control, conservative polling and backoff.
- Android may delay or stop background work due to Doze, battery saver, force-stop, permissions, or OEM battery management. WorkManager is the reliable daily path; continuous mode is best-effort and must show last successful scan time and service state.
- Do not use exact alarms for repeated market polling.
- Handle boot/restart by re-enqueuing daily work; do not silently restart an indefinite foreground service without user action.

## Porting order

1. Audit and freeze source behavior with reference fixtures from the Python implementation.
2. Create Android Gradle project, navigation shell, theme, Room schema, and migration tests.
3. Implement Yahoo adapter and market-data validation/cache.
4. Port deterministic indicators and verify Kotlin outputs against Python fixtures.
5. Port trade planning, risk checks, regime logic, opportunity ranking, and journal.
6. Port KAP/RSS collection and optional AI analysis, with explicit consent, cost visibility, and secure key storage.
7. Add daily WorkManager scan, optional foreground watch mode, and local notifications.
8. Port backtest/prediction ledger/performance views; validate no look-ahead and no survivorship leakage.
9. Device testing on Samsung/Android, including battery optimization, reboot, offline, rate limits, and stale-data cases.

## Non-goals for the first Android milestone

- Automatic trading or broker integration.
- Cloud-hosted backend or database.
- Claiming 24/7 uninterrupted execution.
- Treating Yahoo data as real-time or exchange-authoritative.
- Recalibrating strategy thresholds without a separately reviewed, reproducible validation process.

## Acceptance criteria

- Daily scan completes on-device and records its start/end, data freshness, source errors, and scanned ticker count.
- A failed/partial Yahoo response cannot create a fresh signal.
- Kotlin indicator and risk outputs match approved Python reference fixtures within documented tolerances.
- Daily job survives normal app closure and device reboot; force-stop behavior is documented.
- Continuous watch is user-controlled, visibly active, stoppable, and reports interruptions.
- Notifications are deduplicated and traceable to a stored signal.
- No API keys, personal database, or user trading records are committed to Git.