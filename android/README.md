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
- Room/SQLite local OHLCV, technical snapshots, news, AI analysis, real-trade journal and virtual-trade ledger, with sequential schema migrations through version 10.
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
- Room-backed virtual-trade ledger with automatic creation from the latest fresh positive AI news analysis and the best eligible trade-plan scenario; each subsequent daily scan reevaluates open virtual trades against OHLC bars. Signal IDs enforce one virtual signal per ticker per trading date, regardless of scenario label changes.
- Virtual-trade lifecycle includes limit and confirmed-breakout entries, validity expiry, partial TP1, breakeven stop, TP2, 30-bar time exit, gap-aware stop exits, conservative same-candle handling and estimated transaction costs. An append-only `paper_trade_events` table records signal creation, entry, status changes, cancellation and closure separately from the mutable current-state row. The dashboard shows the complete virtual-trade history, latest lifecycle events and full-history closed-trade summary separately from the real manual journal.
- JUnit coverage for indicator behavior, historical backtest, risk limits and virtual-trade entry/exit lifecycle.

## Virtual-trade workflow

1. Run the initial/full BIST scan so the local universe, prices and news are populated.
2. Add the user's OpenAI API key and manually run news analysis. AI analysis is optional and may incur API charges.
3. Run a new full scan after the latest ticker-level news analysis is saved. A new virtual record is created only if the newest analysis is positive, has a score of at least 1.5, is at most three days old, and the technical trade-plan engine finds an eligible scenario.
4. Later daily scans reevaluate open virtual records against the fetched OHLC bars. Refresh the dashboard to view the separate virtual-trade section and summary.

A virtual trade is a simulation, not an exchange order. Historical OHLC bars cannot establish the exact intraday order of fills; the evaluator uses conservative assumptions and a configurable default estimated round-trip cost of 0.30%. The real trade journal remains separate and manual.

## Current limitations

- This is a development build, not a production release. Each branch update must pass the GitHub Actions unit-test and debug-APK build before it is considered verified.
- The Android CI workflow uses JDK 17, Android SDK 35 and Gradle 8.9. It runs unit tests and assembles a debug APK, then uploads the APK as a temporary workflow artifact.
- Full-universe scanning depends on KAP's Excel endpoint being reachable and Yahoo Finance accepting sequential symbol requests. Yahoo rate limits or delisted symbols can still leave partial scan coverage; the app retains cached tickers and bars.
- The Python project's current `regime.py` is a deterministic trend/volatility/breadth classifier, not a Hidden Markov Model; that current classifier is ported. A separate HMM model is not present in the current Python `main` implementation.
- Risk controls and conditional breakout/pullback/support entry scenarios are ported, but they require a positive news context. A manual on-device trade journal records entry, quantity, optional SL/TP, exit and gross P/L. KAP/RSS ingestion, AI news scoring/second opinion, corporate-event and macro-calendar risk enrichment are not yet ported.
- The SMA 20/50 backtest is a generic baseline, not a parity port of the Python KAP event pilot or the full Halley strategy. Virtual signals are created only after the newest ticker-level AI news analysis is positive, sufficiently scored and no older than three days; a later negative/neutral analysis prevents a new signal. The append-only event log preserves virtual-trade lifecycle changes, but it is not yet a full immutable prediction ledger with source-data snapshots, portfolio-level calibration or strategy-segmented performance reporting. The real-trade journal remains manual and is separate from virtual evaluation.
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
