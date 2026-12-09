"""Generates android Tp1ModelData.kt from bist_haber/modeller/tp1_v1.json, plus parity fixtures computed by the
Python model (bist_haber.tp1_model), used to build android/app/src/test/.../Tp1ModelTest.kt.

Usage: python -X utf8 android/tools/export_tp1_model.py <repo> <out Tp1ModelData.kt> <out fixtures.json>
"""
import json, sys, random, types
repo = sys.argv[1]
sys.path.insert(0, repo)
try:
    import dotenv  # noqa: F401  (bist_haber.config imports it; not needed for the model)
except ImportError:
    sys.modules["dotenv"] = types.SimpleNamespace(load_dotenv=lambda *a, **k: False)
from bist_haber import tp1_model as tm, technical
m = json.load(open(repo + "/bist_haber/modeller/tp1_v1.json", encoding="utf-8"))
tb, lg = m["tablo"], m["lojistik"]
def f(x): return repr(float(x))
def smap(d, conv): return "mapOf(\n" + ",\n".join(f'        "{k}" to {conv(v)}' for k, v in sorted(d.items())) + "\n    )"
out = []
out.append("package com.halley.mobile\n")
out.append("// GENERATED from bist_haber/modeller/tp1_v1.json by android/tools/export_tp1_model.py; do not edit by hand.")
out.append(f"// Model {m['surum']} trained {m['egitildi']} on {m['egitim']['plan']} closed plans ({m['egitim']['ilk']}..{m['egitim']['son']}).")
out.append("internal object Tp1ModelData {")
out.append(f'    const val VERSION = "{m["surum"]}"')
out.append(f"    val ATR_EDGES = doubleArrayOf({', '.join(f(x) for x in tb['atr_sinir'])})")
out.append(f"    const val ATR_MEDIAN = {f(tb['atr_ortanca'])}")
out.append(f"    const val OVERALL = {f(tb['genel'])}")
out.append(f"    val TYPE_RATE: Map<String, Double> = {smap(tb['tur_orani'], f)}")
out.append(f"    val RATE: Map<String, Double> = {smap(tb['oran'], f)}")
out.append(f"    val COUNT: Map<String, Int> = {smap(tb['sayi'], lambda v: str(int(v)))}")
out.append(f"    val RAW: Map<String, Double> = {smap({k: v for k, v in tb['ham'].items() if v is not None}, f)}")
out.append(f"    const val INTERCEPT = {f(lg['sabit'])}")
out.append("    val INPUTS = listOf(" + ", ".join(f'"{x}"' for x in lg["girdiler"]) + ")")
for key, name in (("agirlik", "WEIGHT"), ("ortanca", "MEDIAN"), ("alt", "LOW"), ("ust", "HIGH"), ("ort", "MEAN"), ("sd", "SD")):
    out.append(f"    val {name} = doubleArrayOf({', '.join(f(x) for x in lg[key])})")
out.append(f"    const val BAND_LOW = {f(m['bantlar'][0])}")
out.append(f"    const val BAND_HIGH = {f(m['bantlar'][1])}")
out.append("}\n")
open(sys.argv[2], "w", encoding="utf-8", newline="\n").write("\n".join(out))

# parity fixtures
random.seed(7)
cases = []
for i in range(12):
    tur = random.choice(tm.TURLER + ("mevcut_fiyat",))
    trend = random.choice(["Yükseliş", "Düşüş", "Yatay", "Yatay / kararsız"])
    ft = {"tur_" + k: 1.0 if tur == k else 0.0 for k in tm.TURLER}
    ft.update(trend_yuk=1.0 if trend.startswith("Yükseliş") else 0.0, trend_dus=1.0 if trend == "Düşüş" else 0.0)
    for k, lo, hi in (("atr_%", 1.5, 9), ("rsi", 25, 85), ("skor", 3, 10), ("tp1_atr", 0.5, 8), ("stop_atr", 0.3, 4),
                      ("rs20", -25, 30), ("perf20", -30, 40), ("x_trend", -1, 1), ("x_perf20", -15, 15)):
        v = random.uniform(lo, hi)
        if k in ("skor", "x_trend"): v = float(round(v))
        ft[k] = None if random.random() < 0.12 else v
    p = tm.predict(ft, m)
    s = tm.similar(ft, m)
    cases.append({"tur": tur, "trend": trend, "f": ft, "p": p, "band": tm.band(p, m), "n": s["n"], "raw": s["gercek"]})
# market features parity on a synthetic random walk
random.seed(11)
px, bars = 100.0, []
for i in range(300):
    px *= 1 + random.gauss(0.0008, 0.015)
    bars.append({"date": f"d{i:04d}", "close": px, "high": px * 1.01, "low": px * 0.99, "open": px})
mk = tm.market_features(bars)
json.dump({"cases": cases, "closes": [b["close"] for b in bars], "market": mk}, open(sys.argv[3], "w"), indent=0)
print("ok", len(cases), mk)
