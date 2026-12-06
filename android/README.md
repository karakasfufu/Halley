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
- A network-constrained daily WorkManager scan that refreshes the KAP company Excel list weekly, stores the ticker universe locally, and scans it in sequential 25-symbol batches to reduce single-worker timeouts.
- Multi-source RSS collection (BloombergHT, Uzmanpara, Dünya, Habertürk, NTV and TRT Haber), three-day freshness filter and ticker/company-name matching.
- KAP disclosure-list headline collection for recent disclosures, matched to the locally cached company universe. Full KAP disclosure body/PDF extraction and the Python reader's retry/backfill/coverage system are not yet ported.
- Optional manual gpt-5-mini headline analysis. The user supplies their own API key; it is encrypted with Android Keystore. Analysis results and estimated token cost are stored locally, with a default $10/month guard.
- If KAP's company list cannot be reached and no cached universe exists, the scanner falls back to THYAO, ASELS, TUPRS, GARAN and AKBNK. XU100 is fetched as the benchmark.
- Deterministic historical SMA 20/50 backtest with next-session-open entries, ATR stops, 2R targets, conservative same-candle stop/target handling, position sizing, commission/slippage, max drawdown, win rate, profit factor and expectancy.
- Dashboard backtest summary for THYAO using locally fetched Yahoo daily bars, with last five closed trades.
- JUnit tests for RSI behavior, minimum history, core indicators, expanded snapshot fields, locked candles, backtest determinism, minimum history and risk-setting limits.

## Current limitations

- This is a development build, not a production release. The GitHub Actions workflow has successfully run unit tests and assembled a debug APK for commit `2cd0f399c98d75dc67cb64a1a76105b58718d290`; later backtest changes require their own green CI run before they are considered verified.
- The Android CI workflow uses JDK 17, Android SDK 35 and Gradle 8.9. It runs unit tests and assembles a debug APK, then uploads the APK as a temporary workflow artifact.
- Full-universe scanning depends on KAP's Excel endpoint being reachable and Yahoo Finance accepting sequential symbol requests. Yahoo rate limits or delisted symbols can still leave partial scan coverage; the app retains cached tickers and bars.
- The Python project's current `regime.py` is a deterministic trend/volatility/breadth classifier, not a Hidden Markov Model; that current classifier is ported. A separate HMM model is not present in the current Python `main` implementation.
- Risk controls and conditional breakout/pullback/support entry scenarios are ported, but they require a positive news context. A manual on-device trade journal records entry, quantity, optional SL/TP, exit and gross P/L. KAP/RSS ingestion, AI news scoring/second opinion, corporate-event and macro-calendar risk enrichment are not yet ported.
- A first generic SMA 20/50 historical backtest is now ported and shown for THYAO. It is not yet a parity port of the Python KAP event pilot or the full Halley strategy. Automatic virtual trade evaluation, immutable prediction ledger, calibration and portfolio-level performance reporting remain outstanding. The real-trade journal is manual and does not automatically evaluate open positions against daily bars.
- The Android BIST calendar contains configured holidays and half-day/session rules, but its coverage beyond the currently encoded dates is incomplete. Exact Python/Kotlin calendar parity is not yet certified.
- Local scan-complete notifications are implemented. Continuous foreground watch mode is not implemented. Android may restrict indefinite background execution; the app must not promise uninterrupted 24/7 work.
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
