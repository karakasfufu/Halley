# Halley Android (native port)

Native Kotlin/Jetpack Compose version of the Halley BIST swing-analysis tool. Status, verification evidence,
known issues and the device checklist live in [`../ANDROID_PORT_PLAN.md`](../ANDROID_PORT_PLAN.md).

## Build

Requirements: JDK 17, Android SDK Platform 35 (build-tools 35.0.0), Gradle 8.9.

```bash
gradle -p android testDebugUnitTest   # JVM + Robolectric unit tests
gradle -p android assembleDebug       # android/app/build/outputs/apk/debug/app-debug.apk
```

GitHub Actions (`.github/workflows/android-ci.yml`) runs both on every push to `android-native-port` and uploads
the APK as the `halley-android-debug-apk` artifact (14 days). Failing compile errors and tests are published as
check annotations; full reports are uploaded as `halley-android-test-reports`.

To install the CI build: download the artifact from the workflow run, unzip, then
`adb install -r app-debug.apk` (or open the APK on the phone and allow installation from that source).

## Code map

| File | Responsibility |
|---|---|
| `ScanEngine.kt` | Testable market scan: batches, progress (`scan_runs`), cache-aware downloads, signals |
| `ScanScheduler.kt` | WorkManager worker + scheduling (daily, manual, batch chain) |
| `MarketDataGuard.kt` | OHLCV validation, unsettled-session filter, freshness gate, split re-adjustment detection |
| `TechnicalAnalysis.kt` | Indicators and data-quality checks (Python `technical.py` parity) |
| `TradePlan.kt`, `MarketRegime.kt` | Trade-plan scenarios and market regime |
| `PaperTradeEvaluator.kt`, `PaperTradePerformance.kt` | Virtual-trade lifecycle and performance report |
| `PredictionSnapshot.kt` | Immutable signal evidence |
| `NewsFeedClient.kt`, `KapDisclosureClient.kt`, `TickerMatcher.kt` | RSS/KAP ingestion and ticker matching |
| `KeywordNewsAnalyzer.kt`, `TickerNewsCheck.kt` | Free keyword news analysis, per-stock news check, news tone + advice |
| `OpenAiNewsAnalyzer.kt`, `NewsAiService.kt`, `AppSettings.kt`, `ApiKeyStore.kt` | User-triggered AI analysis, budget, encrypted key |
| `HalleyDatabase.kt` | Room schema v14, migrations, append-only triggers |
| `HalleyViewModel.kt`, `Screens*.kt`, `UiComponents.kt`, `MainActivity.kt` | Compose UI |

## Python parity fixtures

`tools/generate_python_parity_fixtures.py` runs the Python reference (`bist_haber/technical.py`) on deterministic
series and writes `app/src/test/resources/python_parity/*.txt`; `PythonParityTest` compares the Kotlin engine
against them. Regenerate after changing either implementation:

```bash
python android/tools/generate_python_parity_fixtures.py
```

## Safety rules

- Never generate a fresh signal from stale, unsettled, inconsistent or critical price data.
- News supports a signal only if it was published within the last three days.
- Prediction evidence and lifecycle events are append-only (enforced by SQLite triggers).
- Keyword news analysis is free and offline; AI analysis runs only when the user asks, within a monthly budget; the key is encrypted with Android Keystore.
- No broker integration, no real-money execution, no automatic orders. Past or virtual performance is not a
  guarantee of future returns.
