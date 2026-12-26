"""Generate an offline paired comparison. Abort if the binaries, driver or controls differ."""
import csv
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1] / "docs" / "verification" / "performance" / "io161"


def load(folder):
    def read(name):
        return json.loads((folder/name).read_text(encoding="utf8"))

    test, layers, app, sql = [read(n+".json") for n in ("load","layers","analysis","sql-check")]
    stage = test["stages"][0]
    assert test["profile"] == {"seconds":900,"thinkMs":350,"stages":[120]}
    assert stage["pool"]["size"] == 12 and len(stage["windows"]) == 15
    assert stage["requests"] == sum(w["requests"] for w in stage["windows"])
    assert test["passed"] and test["invariants"]["violations"] == sql["mismatch"] == 0
    assert test["invariants"]["checked"] == sql["orders"] == sql["paid"]+sql["closed"]
    assert sql["passes"] == sql["paid"] == sql["cash"] == test["invariants"]["issued"]
    assert sql["net"] == 1300*sql["paid"] and sql["orders"]*4 == stage["requests"]
    assert layers["windows"] >= 830
    with (folder/"layers.csv").open(encoding="utf8") as f:
        rows = [{k:float(v) if v else None for k,v in row.items()} for row in csv.DictReader(f)]
    assert len(rows)==layers["windows"]
    diagnostics = app["diagnostic"]
    metrics = dict(requests=stage["requests"], errors=stage["errors"], rps=stage["rps"], p95=stage["p95"],
                   p99=stage["p99"], max=stage["max"], worstMinute=max(w["p95"] for w in stage["windows"]),
                   secondsOver1s=diagnostics["secondsOver1s"],orders=sql["orders"],
                   meanCommitMs=app["total"]["commitAvgMs"],meanAcquireMs=app["total"]["meanAcquireMs"],meanHoldMs=app["total"]["meanHoldMs"],
                   meanPending=app["total"]["meanPending"],peakPending=app["total"]["peakPending"],
                   poolTimeouts=app["total"]["timeouts"],slowCommits=layers["slow"]["windows"],
                   pagesPerOrder=round(layers["pagesWritten"]/sql["orders"],2),
                   hostWrittenMiB=round(layers["hostWrittenMiB"]),checkpointMaxMB=layers["checkpointMaxMB"],
                   bufferWaits=layers["bufferWaits"], dirtyEnd=layers["dirtyEnd"])
    return dict(binary=test["binary"],driver=test["driver"],config=layers["config"],node=test["node"],
                metrics=metrics,rows=rows)


if __name__ == "__main__":
    base = Path(sys.argv[1]) if len(sys.argv)>1 else ROOT
    items = [load(base/r) for r in ("before","after")]
    a,b = items
    assert a["binary"] == b["binary"] == "3BFE5111DE4EC37C612372786DAFE171E6C87CA67CE4905D2DD903DE6C79C694"
    assert a["driver"] == b["driver"] == "27a08e7f269aab89e0d88bde5cdc1239d076b27b9e7ec7e4826e928fff49f868"
    assert a["node"] == b["node"] and a["config"][:5] == b["config"][:5] == ["1","1","0","0","104857600"]
    assert a["config"][7:] == b["config"][7:] and a["config"][5:7] == ["10000","20000"]
    assert b["config"][5:7] == ["200","400"]
    # The bands are diagnostic, not an SLO. Use unpooled counts for independent verification.
    def coincident(group):
        return dict(windows=len(group), hostSync20=sum(p["hostSyncMs"]>=20 for p in group),
                    volumeSync20=sum(p["volumeSyncMs"]>=20 for p in group),
                    hostReadOrWrite5=sum(max(p["winReadMs"] or 0,p["winWriteMs"] or 0)>=5 for p in group),
                    logSyncHits=int(sum(p["activeSync"] for p in group)),
                    samples=int(sum(p["samples"] for p in group)))
    evidence = {}
    for name, rows in (("before",a["rows"]),("after",b["rows"]),("both",a["rows"]+b["rows"])):
        evidence[name] = dict(normal=coincident([r for r in rows if r["commitMs"]<5]),
                              moderate=coincident([r for r in rows if 5<=r["commitMs"]<20]),
                              slow=coincident([r for r in rows if r["commitMs"]>=20]))
    (base/"coincidence.json").write_text(json.dumps(evidence,indent=2)+"\n",encoding="utf8")
    page = Path(__file__).with_name("layers-view.html").read_text(encoding="utf8")
    keys = ["second","p95Ms","commitMs","poolMs","hostSyncMs","volumeSyncMs","winWriteMs","vmFlushMs",
            "ioPressurePct","cpuPressurePct","flushRunMs","pagesFlushed","winQueue","mutexWaitMs","winReadMs"]
    for item in items:
        item["rows"] = [[row[key] for key in keys] for row in item["rows"]]
    (base/"index.html").write_text(page.replace("/*DATA*/[]",json.dumps(items,separators=(",",":"))),encoding="utf8")
    totals = {k:[a["metrics"][k],b["metrics"][k]] for k in a["metrics"]}
    (base/"summary.json").write_text(json.dumps(totals,indent=2)+"\n",encoding="utf8")
    print(totals)
