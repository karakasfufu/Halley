# Halley Android (native port)

This directory contains the first native Android implementation scaffold for the Halley BIST swing-analysis project.

## Open in Android Studio

1. Open the repository's `android/` directory in Android Studio.
2. Use JDK 17.
3. Install Android SDK Platform 35 and let Gradle sync.
4. Run the `app` configuration on an Android 8.0+ device or emulator.

The first milestone includes:
- Kotlin + Jetpack Compose dark dashboard.
- Yahoo Finance daily chart adapter for BIST `.IS` symbols.
- Room/SQLite local OHLCV and technical-snapshot storage.
- Kotlin ports of SMA, EMA, Wilder RSI, MACD, ATR, ADX, Bollinger Bands, volume ratio, support/resistance, relative strength and basic data-quality checks.
- A network-constrained daily WorkManager scan that stores sample-universe analysis snapshots.
- Initial sample universe: THYAO, ASELS, TUPRS, GARAN, AKBNK, plus XU100 when Yahoo returns it.
- Initial JUnit tests for RSI behavior, minimum history and indicator availability.

## Current limitations

- This is an early scaffold, not a release APK.
- No Android build or device test has been run in this environment yet; JUnit tests are committed but not executed.
- The scanner currently downloads a small sample universe; the full BIST/KAP universe is not ported. The XU100 benchmark is optional and relative-strength values remain unavailable when its data is missing.
- Technical indicators and basic relative-strength calculations have an initial Kotlin port. HMM/regime detection, news ingestion/scoring, trade-plan risk engine, backtest and journal engines are not ported yet. Indicator parity still needs automated comparison against Python fixtures.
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
