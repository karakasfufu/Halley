# Halley Android (native port)

This directory contains the first native Android implementation scaffold for the Halley BIST swing-analysis project.

## Open in Android Studio

1. Open the repository's `android/` directory in Android Studio.
2. Use JDK 17.
3. Install Android SDK Platform 35 and let Gradle sync.
4. Run the `app` configuration on an Android 8.0+ device or emulator.

## Implemented in the current branch

- Kotlin + Jetpack Compose dark dashboard.
- Yahoo Finance daily chart adapter for BIST `.IS` symbols.
- Room/SQLite local OHLCV and technical-snapshot storage, including a v2-to-v3 migration for expanded analysis fields.
- SMA, EMA, Wilder RSI, MACD, ATR, ADX, Bollinger Bands and squeeze detection.
- Volume ratio, OBV direction, estimated average daily traded value (close × volume), 20/60-day support and resistance, prior support levels, 52-week high/low, swing low, and benchmark-relative strength.
- Basic data-quality checks for stale weekday data, large price gaps, unusual daily moves, missing OHLC, zero-volume days and locked daily candles.
- A network-constrained daily WorkManager scan that stores sample-universe analysis snapshots.
- Initial sample universe: THYAO, ASELS, TUPRS, GARAN, AKBNK, plus XU100 when Yahoo returns it.
- JUnit tests for RSI behavior, minimum history, core indicators, expanded snapshot fields and locked candles.

## Current limitations

- This is an early scaffold, not a release APK.
- The first GitHub Actions attempt stopped during Android SDK setup because the setup action requested the removed legacy `tools` package; it did not reach Gradle or compile the app. The workflow was corrected to install `platform-tools` only, then SDK 35. A new successful run is still required before treating the project as build-verified.
- The scanner currently downloads a small sample universe; the full BIST/KAP universe is not ported. The XU100 benchmark is optional and relative-strength values remain unavailable when its data is missing.
- HMM/regime detection, news ingestion/scoring, trade-plan risk engine, backtest and journal engines are not ported yet.
- Python uses the BIST trading calendar for stale-data checks; the current Android check counts weekdays and does not yet account for exchange holidays. Exact Python/Kotlin parity is therefore not yet certified.
- Continuous foreground watch mode and notification UX are not implemented yet. Android may restrict indefinite background execution; the app must not promise uninterrupted 24/7 work.
- Yahoo Finance's chart endpoint is unofficial and can change, rate-limit, delay or deny access. Validate data freshness and source health before using any analysis output.
- The app does not submit broker orders.

## Architecture direction

- UI: Jetpack Compose
- Language: Kotlin
- Local database: Room / SQLite
- Daily scheduling: WorkManager
- Network: OkHttp
- Market data: isolated Yahoo Finance adapter

All analysis and stored records are intended to remain on-device. Internet is still needed to retrieve market and news data. If remote AI news analysis is retained, selected text and an API credential would be sent to that external API; that feature is not part of this initial scaffold.

## Safety/data integrity rules

- Never generate a fresh signal from stale, incomplete or invalid price data.
- Keep source timestamp and last successful scan visible.
- Store raw daily bars before deriving indicators.
- Port deterministic calculations against Python reference fixtures before enabling signal output.
- No automatic trading.
