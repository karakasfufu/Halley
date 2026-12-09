# Halley Android Native Port Plan

Status: **debug beta — unit tests and debug APK build verified in CI; not yet exercised on a physical device.**
Target branch: `android-native-port` · Repository: `karakasfufu/Halley` · App version `0.6.2-beta` (versionCode 9)

> The Android port is a native Kotlin/Jetpack Compose application. The Python `regime.py` classifier is deterministic
> trend/volatility/breadth logic, not an HMM; the Android implementation follows that deterministic design.

## Verification status (what is proven, and how)

| Area | Evidence | Physical device |
|---|---|---|
| Unit tests (`gradle -p android testDebugUnitTest`) | GitHub Actions `Android CI` — see "CI record" below | n/a |
| Debug APK (`gradle -p android assembleDebug`) | Built and uploaded as artifact `halley-android-debug-apk` | installed on the user's phone; scan + notification seen (see Known issues) |
| Room migrations 1→16 and 10→16 with data | Robolectric `DatabaseMigrationTest` (Room schema validation runs after migration) | not yet |
| Portfolio, advice, scan slots, notifications | `PortfolioTest`, `ScanSlotsTest`, `ScanAftermathTest` (one notification per pick, de-duplicated across scans), `DatabaseMigrationTest` (history de-duplication) | **not verified** |
| TP1 model (tp1_v1) parity with Python | `Tp1ModelTest`: 12 feature sets and a BIST 100 series computed by `bist_haber/tp1_model.py` (1e-12 tolerance) | n/a |
| Pick outcome tracking | `PickOutcomeTest` (entry at next open, no-entry, entry-day stop, TP1 half + break-even, TP2 gap, 30-session timeout, R after costs), `DatabaseMigrationTest` | **not verified** |
| Indicator parity with Python | `PythonParityTest`: 3 fixtures generated from `bist_haber/technical.py` (40+ fields each, 1e-6 tolerance) | n/a |
| Scan engine | Robolectric `ScanEngineTest`: coverage, partial runs, stale data, old news, ready picks, rate-limit pause/resume, cache reuse, universe fallback | not yet |
| UI flows | Compiled; state handling reviewed in code. **No instrumented/UI test and no device run yet.** | not yet |
| WorkManager timing (09:40 / 13:30 / 18:40), Android notifications | Code reviewed; slot calculation unit-tested; real timing depends on device/OS | **not verified** |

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

### News
- KAP disclosure list + 6 RSS feeds; items older than 3 days are dropped.
- `TickerMatcher`: upper-case code tokens only, ambiguous upper-case words require `#CODE`/`(CODE)`, simplified Turkish-folded company names.
- News supports a ready pick only if it was **published** within the last 3 days.
- AI (OpenAI) news analysis was **removed in 0.5.0** at the user's request; old AI rows already stored are left as they are.

### Free news analysis (no API key) — Android addition, not in Python
- `KeywordNewsAnalyzer`: weighted Turkish phrase lexicon (≈40 rule groups: distress, regulatory measures, losses, cancellations, new contracts, tenders, orders, bonus issues, dividends, buybacks, earnings, ratings…). Specific phrases consume their text first ("zararı azaldı" is not also "zarar"), negated verbs ("imzalanmadı") are not counted, distress/regulatory wording dominates positive wording, routine KAP subjects / market bulletins / price-move headlines are neutral (same lines as Python `prefilter.py` and the AI rules). Confidence capped at 0.7; score formula identical to the AI analyzer.
- Every scan analyses fetched news for free (`method = "kural"`).
- Manual per-stock check ("Haber analizi yap" on ready-pick cards and stock detail, and a ticker search on the Haberler page): Google News RSS search + KAP, keyword analysis, tone (olumlu / nötr / olumsuz / haber yok over 7 days, fresh = 3 days) and plain-language guidance combining tone with the technical plan. Information only; no orders.
- Not validated: the lexicon and thresholds are hand-built and unit-tested on example sentences only; their predictive value on real BIST news is unknown.

### Hazır fırsatlar (port of Python `ready.py`)
- At the end of every scan the latest settled session is searched for plans whose condition is **already met at the close**: confirmed breakout above the 20-day high, price already in the EMA20 pullback zone, or (news plans) buy at price. "Support bounce" plans are no longer offered since 0.6.0 (see below).
- **Haberli**: fresh positive news (score ≥ 1.5), technical score ≥ 5/10. **Yalnız teknik**: no recent news, uptrend, technical score ≥ 7/10. Both: TP1 risk/reward ≥ 1:2, stop ≤ 15%, risk level not high, data/liquidity gates. At most 5 each; never padded.
- Maximum entry (≤ entry + 0.3 ATR, TP1 R/R still ≥ 1:1.5), entry band, horizon estimate, reasons; overall score 0–100 shown as information only (Python's 5-year test: no TP1 predictive power).
- Each pick is stored (`ready_picks`), shown on the Fırsatlar page and sent as its own notification (once per pick).
- Ported from Python `prices.py`: KAP codes with no Yahoo price at all (usually not traded) are remembered and retried weekly; they no longer count as failures, and coverage is measured on the tradable universe.

### 0.6.2: install over the previous build, background reliability
- Device feedback 2026-12-09: a new APK would not install over the old one, and scans seemed not to run while the app was in the background.
- Install: each CI runner signed with its own random debug key, so Android refused the update. CI now restores a fixed debug-only PKCS12 key from the repository secrets `HALLEY_DEBUG_KEYSTORE_B64` and `HALLEY_DEBUG_KEYSTORE_PASSWORD` (neither in Git; the user adds them once in GitHub). Moving from ≤ 0.6.1 needs one last uninstall (old signature); after that updates install over each other and keep data.
- Background: every automatic slot (scans and hourly portfolio checks) now also gets an alarm allowed while idle (`USE_EXACT_ALARM`); it starts an expedited worker that runs as a `dataSync` foreground service with a "Piyasa taranıyor…" notification and runs all batches in one go. WorkManager's delayed request stays as a backup; `AppSettings.claimSlot` makes each slot run once. Alarms are re-armed after reboot and app update. Ayarlar shows whether Halley is exempt from battery restrictions and opens the system dialog. Not verified on a device.

### 0.6.1: kept picks, live portfolio, hourly portfolio checks
- Device feedback 2026-12-09: a pick notified by the morning scan vanished after the midday scan. Cause: every scan of the same settled session replaced that day's picks (`replaceDay`), so a pick the later scan no longer produced (the 0.6.0 rules drop support bounces; the 3-day news window can expire) was deleted, also from outcome tracking. Now `ReadyOpportunities.mergeDay` keeps every notified pick of the day, with a note that the later scan no longer confirmed it. The already-deleted pick cannot be restored.
- Portföy page: fresh delayed (Yahoo, ~15 min) prices when the page opens and every minute while BIST is open.
- Hourly background portfolio check (`PortfolioSlots`, `PortfolioCheckWorker`): 10:05–17:05 and 18:05 (half days 10:05, 11:05, 12:05, 12:45), only with automatic scans on; a SAT / AZALT / KÂR AL / EKLE alert is notified once per stock and action per day. WorkManager may delay a check under Doze; not verified on a device.

### Strengthened technical selection (0.6.0, user-approved; evidence: `ASAMA6_RAPOR.md`)
- Python's walk-forward test on 34,579 closed plans (632 stocks, 2022–2026, costs included): the rules alone were break-even over the last 12 months (−0.03 R); the technical score (AUC 0.53) and the overall score (0.49) did not separate winners; breakout was the best scenario (+0.09 R last 12 months), support bounce the worst (−0.40 R).
- **tp1_v1 model ported** (`Tp1Model.kt`, data generated into `Tp1ModelData.kt` by `android/tools/export_tp1_model.py`): similar-situations table + 10-input logistic regression, price data only, inputs computed on a 250-session window as in training. In Python's test its top fifth returned +0.17 R vs −0.08 R for the rest (last 12 months); weak discrimination (AUC ≈ 0.61) and percentages 2–6 points high, so only the band (düşük/orta/yüksek) and the "similar past plans" rate are shown.
- Use: among a stock's eligible plans the one with the highest TP1 probability is chosen; both lists are ordered by it (falls back to the previous order when the model cannot be computed). Thresholds and gates are unchanged.
- **Support bounce switched off** (`ReadyOpportunities.OFFER_SUPPORT_BOUNCE = false`).
- **Outcome tracking** (`PickOutcome.kt`, port of Python `ready.evaluate_all` + `journal.evaluate`): after each scan, open picks are evaluated from cached daily candles — entry at the next open (none if above the maximum entry), only the stop counts on the entry day, half at TP1 with the stop moved to entry, TP2, stop, 30 sessions; R after 0.3% costs. The Fırsatlar page shows the last 90 days (TP1 rate, average R, per-band TP1 rate) and warns below 30 closed picks. Bookkeeping only; nothing is traded.
- Not validated on Android: live picks have not accumulated yet; the model's value on new data is only known as they close.

### Automatic scans and notifications (0.5.0)
- Opening the app never starts a scan (earlier versions re-queued an "initial scan" on every start). Three automatic scans per trading day: 09:40 before the open, 13:30 midday, 18:40 after the 18:20 settlement; half days 09:40 and 13:20; none on weekends/holidays. Each slot is a unique WorkManager item (`halley_slot_<date>_<slot>`, KEEP); the next two are always queued.
- After every scan: one notification per new ready pick (de-duplication key `firsat_<day>_<source>_<ticker>`), portfolio advice (SAT / AZALT / KÂR AL / EKLE each as its own notification, KALSIN as one summary) and a low-priority scan summary. Everything is also written to an in-app history (`notification_log`, 90 days), visible on the Bildirimler page even without notification permission.

### Portfolio (manual, 0.5.0)
- The user enters buys and sells (ticker, quantity, price, date, optional stop/target, note); positions use the average-cost method, realised P/L is kept.
- `PortfolioAdvisor` (deterministic, explainable): price ≤ stop (user stop, else 20-day support − 0.5 ATR) → SAT; negative news → AZALT; target reached or RSI ≥ 75 in profit → KÂR AL; downtrend below EMA50 → AZALT; today's ready pick or uptrend + positive news while not at a loss → EKLE (never averages down); else KALSIN. Rules are hand-built and not validated; information only.
- The check after each scan downloads a fresh (delayed) Yahoo price per holding, so the midday check uses the intraday price; technical indicators use settled candles only.

### Second opinion: "Raporu kopyala" (0.5.1)
- Ready-pick cards, portfolio holdings and the stock detail copy a short report to the clipboard (`ReportBuilder`): Halley's recommendation and reasons, plan levels or position, technical data, market regime, Halley's keyword news reading, and a prompt asking ChatGPT to check the reasoning, research current news (last 7 days, with dates and sources) and give the final word (AL/BEKLE/ALMA or TUT/EKLE/AZALT/SAT). Nothing is sent anywhere by the app; the user pastes it.

### Removed in 0.5.0
- AI news analysis, virtual trades, virtual performance report, trade journal, SMA backtest. Their database tables (`paper_trades`, `paper_trade_events`, `prediction_snapshots`, `trade_journal`) are left untouched on upgraded phones so no data is deleted; the app no longer reads them.

### UI (Jetpack Compose, dark)
- Bottom navigation: **Fırsatlar** (scan status, next automatic scan, ready picks with per-pick news analysis), **Haberler** (ticker news search + feed with keyword analysis), **Portföy**, **Bildirimler** (history with filters); Ayarlar from the top bar. Tapping a card opens the stock detail (technicals, plan, news check).
- `HalleyViewModel` with Room Flows; heavy calculations on `Dispatchers.Default/IO`; no network call at app launch.
- Diagnostics log (`app_events`, last 500 entries, redacted).

### Security
- Permissions: INTERNET, ACCESS_NETWORK_STATE, POST_NOTIFICATIONS only (unused foreground-service permissions removed).
- `allowBackup=false`, cleartext traffic disabled; no API keys are used any more.
- No broker integration, no real-money execution, no automatic orders.

## Known issues and not yet verified on a device

- **0.5.0–0.6.0 have not run on a device yet.** Scan timing, notifications, portfolio entry, migration from the installed 0.4/0.3 build and layout on Samsung S24 Ultra must be checked manually.
- WorkManager timing after app close, reboot, battery saver and force-stop is OS-controlled and unverified. Force-stop cancels scheduled work until the app is opened again.
- Yahoo's chart endpoint is unofficial; throttling, schema changes or regional blocking can stop scans. KAP endpoints may change without notice.
- Religious-holiday closures for 2027 are not encoded (neither in Python); a warning is shown for dates after 2026.
- RSS/KAP parsing and Yahoo responses are tested with recorded samples only, not against the live services in CI.
- News analysis is keyword-based only (less precise than a careful reader; not validated). Google News RSS search is an unofficial endpoint and may change or throttle. Technical-only ready-pick thresholds come from Python and are not yet validated on Android data.
- First device run (2026-12-06, user's phone): app installed and opened, full scan ran (630/761 analysed, 131 KAP codes without data), completion notification arrived, Panel showed no recommendations. That feedback led to the ready-pick port and the no-price handling above.
- Second device run (2026-12-06, 0.3.0-beta installed over 0.2.0): scan finished as **completed**, 630/631 tradable analysed, 130 KAP codes classified as no-price, 1 download failure, 4 critical data warnings, 0 news / 1 technical ready pick, regime "düşüş". Confirmed from the user's notification only; the Panel card layout was not seen.
- Strategy-level parity (trade plan, regime gates, Python event backtest) is not fixture-tested yet; only indicators and data checks are.

## Remaining work, in priority order
1. Install the CI debug APK on a physical device and run the smoke checklist below.
2. Instrumented Compose UI tests (navigation, dialogs, empty states) on an emulator in CI.
3. Python fixtures for trade-plan and regime outputs; port the event backtest without look-ahead.
4. KAP disclosure detail/body extraction and duplicate handling to improve the keyword analysis.
5. Encrypted export/restore, signed release build, privacy text.

## Device smoke checklist
1. Install `app-debug.apk` over the old version, open: no scan starts, Fırsatlar shows the next automatic scan time, no crash.
2. Press "Şimdi tara"; close the app; a scan summary and one notification per ready pick arrive; Bildirimler lists them.
3. Portföy: add a buy, then "Şimdi kontrol et"; the advice label and reason appear. Add a sell larger than the position: it is refused.
4. Leave the phone over a trading day: notifications around 09:40, 13:30 and 18:40 (battery saver may delay them).
5. Airplane mode: offline banner, cached data visible, scan explains why it cannot start.
6. Check S24 Ultra and a small (≤360dp) screen for overflow.

## Architecture and boundaries
- UI: Kotlin + Jetpack Compose; persistence: Room/SQLite; scheduling: WorkManager; network: OkHttp.
- Market/news retrieval requires internet; AI analysis sends selected news text to OpenAI with the user's own key.
- No backend, no broker integration, no automatic order execution.

## CI record
- 2026-12-09 · commit `1d6e62d` (0.6.2-beta: slot alarms + foreground scans, battery exemption, CI signing from secrets; `BackgroundWorkTest`) · run `48319805209` (https://github.com/karakasfufu/Halley/actions/runs/48319805209): tests and `assembleDebug` **passed**; signing secrets not yet added, so this APK still uses a random debug key. Not yet run on a device.
- 2026-12-09 · commit `035807d` (0.6.1-beta: kept picks, live portfolio, hourly portfolio checks; `ReadyPickMergeTest`, new `ScanSlotsTest` and `ScanAftermathTest` cases) · run `48317966239` (https://github.com/karakasfufu/Halley/actions/runs/48317966239): tests and `assembleDebug` **passed**. Not yet run on a device.
- 2026-12-09 · commit `ed6d886` (0.6.0-beta: tp1_v1 model, no support-bounce picks, outcome tracking; `Tp1ModelTest`, `PickOutcomeTest`) · run `48273437616` (https://github.com/karakasfufu/Halley/actions/runs/48273437616): tests and `assembleDebug` **passed** (the first run `48272582882` failed on a Kotlin type error, fixed in `ed6d886`). Not yet run on a device.
- 2026-12-08 · commit `9cd545d` (0.5.1-beta: copy-report button, `ReportBuilderTest`) · run `48036883777` (https://github.com/karakasfufu/Halley/actions/runs/48036883777): tests and `assembleDebug` **passed**. Not yet run on a device.
- 2026-12-08 · commit `587cb15` (0.5.0-beta: simplified UI, AI and virtual trades removed, 3 daily scans, portfolio advice, notification history, schema 15) · run `48030483466` (https://github.com/karakasfufu/Halley/actions/runs/48030483466): tests and `assembleDebug` **passed**, APK artifact uploaded. Not yet run on a device.
- 2026-12-06 · commit `1529dfd` (0.4.0-beta: free keyword news analysis, per-stock news check, schema 14) · run `47667407357` (https://github.com/karakasfufu/Halley/actions/runs/47667407357): tests (incl. `KeywordNewsAnalyzerTest`, `NewsVerdictEngineTest`, new scan test) and `assembleDebug` **passed**, APK artifact uploaded. Not yet run on a device.
- 2026-12-06 · commit `f570aea` (0.3.0-beta: hazır fırsatlar, no-price handling, schema 13) · run `47648146280` (https://github.com/karakasfufu/Halley/actions/runs/47648146280): tests and `assembleDebug` **passed**, APK artifact uploaded.
- 2026-12-06 · commit `b036dd8` · GitHub Actions run `47639602692` (https://github.com/karakasfufu/Halley/actions/runs/47639602692): `testDebugUnitTest` and `assembleDebug` **passed**; artifacts `halley-android-debug-apk` (~17 MB zip) and `halley-android-test-reports` uploaded.
- Earlier failures, for the record: run `47638538568` (Maven Central 429 while downloading Robolectric; CI now retries transient downloads) and run `47638959294` (6 `ScanEngineTest` cases ran against the fallback tickers because the 50-code universe guard rejected the test universes; guard threshold made configurable, production default unchanged).

## Non-goals
- Automatic trading or broker orders (portfolio advice is information only); a cloud backend; guaranteed 24/7 execution; treating Yahoo data as real-time exchange data; changing strategy thresholds without reproducible validation.
