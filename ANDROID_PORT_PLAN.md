# Halley Android Native Port Plan

Status: **debug beta — unit tests and debug APK build verified in CI; not yet exercised on a physical device.**
Target branch: `android-native-port` · Repository: `karakasfufu/Halley` · App version `0.4.0-beta` (versionCode 4)

> The Android port is a native Kotlin/Jetpack Compose application. The Python `regime.py` classifier is deterministic
> trend/volatility/breadth logic, not an HMM; the Android implementation follows that deterministic design.

## Verification status (what is proven, and how)

| Area | Evidence | Physical device |
|---|---|---|
| Unit tests (`gradle -p android testDebugUnitTest`) | GitHub Actions `Android CI` — see "CI record" below | n/a |
| Debug APK (`gradle -p android assembleDebug`) | Built and uploaded as artifact `halley-android-debug-apk` | installed on the user's phone; scan + notification seen (see Known issues) |
| Room migrations 1→14 and 10→14 with data | Robolectric `DatabaseMigrationTest` (Room schema validation runs after migration) | not yet |
| Append-only ledger | SQLite triggers; tests prove UPDATE/DELETE are rejected | not yet |
| Indicator parity with Python | `PythonParityTest`: 3 fixtures generated from `bist_haber/technical.py` (40+ fields each, 1e-6 tolerance) | n/a |
| Scan engine | Robolectric `ScanEngineTest`: coverage, partial runs, stale data, old news, signal evidence, rate-limit pause/resume, cache reuse, universe fallback | not yet |
| UI flows | Compiled; state handling reviewed in code. **No instrumented/UI test and no device run yet.** | not yet |
| WorkManager background behaviour, notifications, Keystore | Code reviewed; depends on device/OS | **not verified** |

## Implemented

### Data and scanning
- Yahoo Finance daily OHLCV adapter (`.IS`), typed errors (`RateLimitedException`, `SymbolUnavailableException`), bounded retries with backoff.
- `MarketDataGuard`: drops today's candle until the session settles (18:20, half days 13:00 Istanbul), rejects inconsistent OHLC/volume, de-duplicates dates, detects re-adjusted history (split/bonus) and replaces the cache instead of mixing prices, and decides whether data is fresh enough for a **new** signal (must be the latest settled session).
- `ScanEngine` (WorkManager-independent, unit tested) + `DailyScanWorker`:
  - one active run at a time (45-minute heartbeat; abandoned runs are closed honestly);
  - 25-symbol batches chained with `APPEND_OR_REPLACE`; progress, coverage, cache hits, failures, stale/critical counts and signals persisted per batch in `scan_runs`;
  - completed only if ≥90% of the universe was analysed, otherwise **PARTIAL** with an explicit message;
  - Yahoo 429 pauses the run and resumes from the same ticker after 10 minutes;
  - cache-aware downloads: settled cached candles are reused, long histories only need a 1-month refresh;
  - KAP universe refresh is atomic (transaction) and never empties a working list;
  - cache pruning (prices > ~800 days, snapshots > 400 days, scan history > 60 days).
- Technical indicators: SMA/EMA, Wilder RSI, MACD, ATR, ADX/DI, Bollinger + squeeze, volume ratio, OBV trend, turnover, support/resistance, prior supports, 52-week range, swing low, relative strength — verified against Python fixtures.
- Data-quality checks (Python parity incl. the 252-change daily-limit window) plus an Android-only check: inconsistent OHLC in the last 60 bars is critical.
- Market regime (trend, volatility percentile, breadth). Fixed: breadth previously received a single bar per stock and was always empty.
- BIST calendar with 2026 holidays/half days and fixed 2027 national holidays (same data as Python `market_calendar.py`).

### News and AI
- KAP disclosure list + 6 RSS feeds; items older than 3 days are dropped.
- `TickerMatcher`: upper-case code tokens only, ambiguous upper-case words require `#CODE`/`(CODE)`, simplified Turkish-folded company names.
- A signal can only be supported by news **published** within the last 3 days (previously the analysis time was used, so an old headline analysed today could trigger a signal).
- OpenAI analysis is user-triggered only, key stored with Android Keystore (AES-GCM), configurable monthly budget checked before each request, real request cost recorded even if nothing usable is returned, error messages redacted.

### Free news analysis (no API key) — Android addition, not in Python
- `KeywordNewsAnalyzer`: weighted Turkish phrase lexicon (≈40 rule groups: distress, regulatory measures, losses, cancellations, new contracts, tenders, orders, bonus issues, dividends, buybacks, earnings, ratings…). Specific phrases consume their text first ("zararı azaldı" is not also "zarar"), negated verbs ("imzalanmadı") are not counted, distress/regulatory wording dominates positive wording, routine KAP subjects / market bulletins / price-move headlines are neutral (same lines as Python `prefilter.py` and the AI rules). Confidence capped at 0.7; score formula identical to the AI analyzer.
- Every scan analyses fetched news for free (`method = "kural"`, schema 14). A user-requested AI analysis of the same news replaces the keyword row; a keyword row never overwrites an AI row. Signals and ready picks backed by keyword analysis get a `-kural` strategy-version suffix so their performance is measured separately.
- Manual per-stock check ("Haberleri tara" on ready-pick cards and stock detail): Google News RSS search + KAP, keyword analysis, tone (olumlu / nötr / olumsuz / haber yok over 7 days, fresh = 3 days) and plain-language guidance combining tone with the technical plan. Information only; no orders.
- Not validated: the lexicon and thresholds are hand-built and unit-tested on example sentences only; their predictive value on real BIST news is unknown until the separately segmented virtual-trade results accumulate.

### Hazır fırsatlar (port of Python `ready.py`)
- At the end of every scan the latest settled session is searched for plans whose condition is **already met at the close**: confirmed breakout above the 20-day high, price already in the EMA20 pullback zone, support bounce already started, or (news plans) buy at price.
- **Haberli**: fresh positive news (score ≥ 1.5), technical score ≥ 5/10. **Yalnız teknik**: no recent news, uptrend, technical score ≥ 7/10. Both: TP1 risk/reward ≥ 1:2, stop ≤ 15%, risk level not high, data/liquidity gates. At most 5 each; never padded.
- Maximum entry (≤ entry + 0.3 ATR, TP1 R/R still ≥ 1:1.5), entry band, horizon estimate, reasons; overall score 0–100 shown as information only (Python's 5-year test: no TP1 predictive power).
- Each pick is stored (`ready_picks`) and recorded as a virtual trade valid for the next session only, with its own strategy version (`halley-android-ready-news-v1` / `-tech-v1`) so its performance is measured separately. Shown on the Panel.
- Ported from Python `prices.py`: KAP codes with no Yahoo price at all (usually not traded) are remembered and retried weekly; they no longer count as failures, and coverage is measured on the tradable universe.

### Trade plans, virtual portfolio, performance
- Trade plan engine (breakout / pullback / support scenarios, R/R, risk points, liquidity and data gates).
- Virtual trades: limit and confirmed-breakout entries, expiry, TP1 half exit, breakeven stop, TP2, time exit, gap-aware stops, **conservative same-candle handling (stop first)**, 0.30% round-trip cost.
- Immutable evidence: `prediction_snapshots` (technical, regime, news incl. title/URL/publish time, plan, strategy version) and `paper_trade_events` are append-only, enforced by SQLite triggers.
- Performance: win rate, profit factor ("kayıp yok" when no losses), expectancy (R and %), average win/loss, compounded max drawdown, open/pending/cancelled counts, segmentation by scenario, **market regime at signal time** and **strategy version**; small-sample warnings (<20, <50) and "past performance is not a guarantee" notices.

### UI (Jetpack Compose, dark)
- Bottom navigation: Panel, Tarama, Hisseler (search, filters, detail), Haberler, Portföy (İşlem planları, Sanal işlemler, Performans, İşlem günlüğü); Ayarlar from the top bar.
- Loading, empty, error and offline states; scan progress with cancel; technical details hidden behind "Tüm göstergeler".
- `HalleyViewModel` with Room Flows; heavy calculations on `Dispatchers.Default/IO`; no network call at app launch.
- Diagnostics log (`app_events`, last 500 entries, redacted).

### Security
- Permissions: INTERNET, ACCESS_NETWORK_STATE, POST_NOTIFICATIONS only (unused foreground-service permissions removed).
- `allowBackup=false`, cleartext traffic disabled, API key never logged.
- No broker integration, no real-money execution, no automatic orders.

## Known issues and not yet verified on a device

- **Only one short device run so far (see below).** Notifications, Keystore behaviour, migration from an installed older build, migrations from an installed older build, notifications, Keystore behaviour, edge-to-edge layout on Samsung S24 Ultra and small screens must be checked manually.
- WorkManager timing after app close, reboot, battery saver and force-stop is OS-controlled and unverified. Force-stop cancels scheduled work until the app is opened again.
- Yahoo's chart endpoint is unofficial; throttling, schema changes or regional blocking can stop scans. KAP endpoints may change without notice.
- Religious-holiday closures for 2027 are not encoded (neither in Python); a warning is shown for dates after 2026.
- RSS/KAP parsing and Yahoo responses are tested with recorded samples only, not against the live services in CI.
- News-backed plans now work without an OpenAI key via keyword analysis (less precise than AI; not validated). Google News RSS search is an unofficial endpoint and may change or throttle. Technical-only ready-pick thresholds come from Python and are not yet validated on Android data.
- First device run (2026-12-06, user's phone): app installed and opened, full scan ran (630/761 analysed, 131 KAP codes without data), completion notification arrived, Panel showed no recommendations. That feedback led to the ready-pick port and the no-price handling above.
- Second device run (2026-12-06, 0.3.0-beta installed over 0.2.0): scan finished as **completed**, 630/631 tradable analysed, 130 KAP codes classified as no-price, 1 download failure, 4 critical data warnings, 0 news / 1 technical ready pick, regime "düşüş". Confirmed from the user's notification only; the Panel card layout and the virtual-trade record have not been seen yet.
- The SMA 20/50 backtest in the stock detail is a generic baseline, not the Python KAP event pilot.
- Strategy-level parity (trade plan, regime gates, Python event backtest) is not fixture-tested yet; only indicators and data checks are.

## Remaining work, in priority order
1. Install the CI debug APK on a physical device and run the smoke checklist below.
2. Instrumented Compose UI tests (navigation, dialogs, empty states) on an emulator in CI.
3. Python fixtures for trade-plan and regime outputs; port the event backtest without look-ahead.
4. KAP disclosure detail/body extraction, duplicate handling, second-opinion AI checks.
5. Encrypted export/restore, signed release build, privacy text.

## Device smoke checklist
1. Install `app-debug.apk`, open: Panel loads without network calls, no crash, dark theme.
2. Start a full scan; watch Tarama progress; close the app and reopen — progress continues.
3. Airplane mode: app shows offline banner, cached data stays visible, scan button explains why it cannot start.
4. Add an OpenAI key in Ayarlar, run analysis from Haberler, check the monthly spend figure.
5. Rotate the screen and use split screen; check S24 Ultra and a small (≤360dp) screen for overflow.
6. Check notification after scan completion (Android 13+: grant permission).

## Architecture and boundaries
- UI: Kotlin + Jetpack Compose; persistence: Room/SQLite; scheduling: WorkManager; network: OkHttp.
- Market/news retrieval requires internet; AI analysis sends selected news text to OpenAI with the user's own key.
- No backend, no broker integration, no automatic order execution.

## CI record
- 2026-12-06 · commit `1529dfd` (0.4.0-beta: free keyword news analysis, per-stock news check, schema 14) · run `47667407357` (https://github.com/karakasfufu/Halley/actions/runs/47667407357): tests (incl. `KeywordNewsAnalyzerTest`, `NewsVerdictEngineTest`, new scan test) and `assembleDebug` **passed**, APK artifact uploaded. Not yet run on a device.
- 2026-12-06 · commit `f570aea` (0.3.0-beta: hazır fırsatlar, no-price handling, schema 13) · run `47648146280` (https://github.com/karakasfufu/Halley/actions/runs/47648146280): tests and `assembleDebug` **passed**, APK artifact uploaded.
- 2026-12-06 · commit `b036dd8` · GitHub Actions run `47639602692` (https://github.com/karakasfufu/Halley/actions/runs/47639602692): `testDebugUnitTest` and `assembleDebug` **passed**; artifacts `halley-android-debug-apk` (~17 MB zip) and `halley-android-test-reports` uploaded.
- Earlier failures, for the record: run `47638538568` (Maven Central 429 while downloading Robolectric; CI now retries transient downloads) and run `47638959294` (6 `ScanEngineTest` cases ran against the fallback tickers because the 50-code universe guard rejected the test universes; guard threshold made configurable, production default unchanged).

## Non-goals
- Automatic trading or broker orders; a cloud backend; guaranteed 24/7 execution; treating Yahoo data as real-time exchange data; changing strategy thresholds without reproducible validation.
