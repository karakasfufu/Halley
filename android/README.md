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
| `ScanScheduler.kt` | WorkManager worker; 3 daily scan slots (09:40/13:30/18:40), manual scan, batch chain |
| `MarketNotification.kt` | `NotificationCenter` (history + de-duplicated notifications), `ScanAftermath` (per-pick and portfolio notifications) |
| `Portfolio.kt` | Manual positions (average cost), sell/hold/add advice, post-scan portfolio check |
| `MarketDataGuard.kt` | OHLCV validation, unsettled-session filter, freshness gate, split re-adjustment detection |
| `TechnicalAnalysis.kt` | Indicators and data-quality checks (Python `technical.py` parity) |
| `TradePlan.kt`, `MarketRegime.kt` | Trade-plan scenarios and market regime |
| `NewsFeedClient.kt`, `KapDisclosureClient.kt`, `TickerMatcher.kt` | RSS/KAP ingestion and ticker matching |
| `KeywordNewsAnalyzer.kt`, `TickerNewsCheck.kt` | Free keyword news analysis, per-stock news check, news tone + advice |
| `AppSettings.kt` | Preferences (automatic scans on/off) |
| `Tp1Model.kt`, `Tp1ModelData.kt` | Python tp1_v1 "TP1 before stop" model (generated data), used to choose and order ready picks |
| `PickOutcome.kt` | What happened to each ready pick (entry, TP1/TP2/stop/timeout, R) and the 90-day summary |
| `HalleyDatabase.kt` | Room schema v16, migrations, append-only triggers |
| `HalleyViewModel.kt`, `Screens*.kt`, `UiComponents.kt`, `MainActivity.kt` | Compose UI |

## Python parity fixtures

`tools/generate_python_parity_fixtures.py` runs the Python reference (`bist_haber/technical.py`) on deterministic
series and writes `app/src/test/resources/python_parity/*.txt`; `PythonParityTest` compares the Kotlin engine
against them. Regenerate after changing either implementation:

```bash
python android/tools/generate_python_parity_fixtures.py
```

`tools/export_tp1_model.py` regenerates `Tp1ModelData.kt` from `bist_haber/modeller/tp1_v1.json` and writes the
fixtures used in `Tp1ModelTest` (predictions from `bist_haber/tp1_model.py`):

```bash
python -X utf8 android/tools/export_tp1_model.py . android/app/src/main/java/com/halley/mobile/Tp1ModelData.kt fixtures.json
```

## Safety rules

- Never generate a ready pick from stale, unsettled, inconsistent or critical price data.
- News supports a pick only if it was published within the last three days.
- News analysis is free and offline (keyword rules); no AI, no API keys.
- Opening the app never starts a scan; automatic scans run three times per trading day.
- No broker integration, no real-money execution, no automatic orders. Portfolio advice and ready picks are
  information only, not investment advice.
