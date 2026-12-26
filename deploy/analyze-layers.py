"""Match each DB interval to the independent probes. No access to a running service."""
import argparse
import csv
import json
import math
from pathlib import Path


def average(items):
    items = [v for v in items if v is not None]
    return sum(items)/len(items) if items else None


def pct(items, q=.95):
    items = sorted(v for v in items if v is not None)
    return items[math.ceil(len(items)*q)-1] if items else None


def clean(value):
    if isinstance(value, dict):
        return {k: clean(v) for k, v in value.items()}
    return round(value, 4) if isinstance(value, float) else value


def between(points, left, right):
    def locate(t):
        lo, hi = 0, len(points)
        while lo < hi:
            mid = (lo + hi)//2
            if points[mid]["t"] < t:
                lo = mid + 1
            else:
                hi = mid
        return lo
    return points[locate(left):locate(right)]


def counters(rows, names):
    for a, b in zip(rows, rows[1:]):
        diff = {k: b[k]-a[k] for k in names}
        if any(v < 0 for v in diff.values()):
            raise ValueError("Unexpected counter reset")
        yield dict(t=(a["t"]+b["t"])/2, dt=b["t"]-a["t"], **diff)


def analyze(folder, live):
    def lines(name):
        data = (folder/name).read_text(encoding="utf-8-sig").splitlines()
        return data[:-1] if live else data

    first = json.loads(lines("probes.jsonl")[0])
    start = first["ms"]/1000 if live else json.loads((folder/"load.json").read_text())["startMs"]/1000

    def table(file):
        for r in csv.DictReader(lines(file)):
            yield {k: (v if k == "device" else (float(v) if v else None)) for k, v in r.items()}

    def stream(file):
        return [dict(t=v["ms"]/1000-start, **v) for v in table(file)]

    host = stream("host.csv")
    volume = stream("volume.csv")
    sched = stream("sched.csv")
    devices = {p["device"] for p in volume+sched}
    if len(devices) != 1 or min(len(host), len(volume), len(sched)) < 8:
        raise ValueError("Need the paired probes on the same virtual device")
    vm = list(counters(volume, ["vmFlushMs","vmFlushes","vmWriteMs","vmWrites","vmQueueMs"]))
    cpu = list(counters(sched, ["flushRunNs","writerRunNs","ioUs","cpuUs","memUs","throttleUs"]))
    samples, db, mutex = [], [], []
    for line in lines("waits.tsv"):
        fields = line.split("\t")
        tag = fields[0]
        if tag == "config":
            config = fields[1:]
            continue
        if tag == "0" or not line:
            continue
        t, *v = map(float, fields[1:])
        if tag == "sample":
            samples.append(dict(t=t-start, binSync=v[0], redoSync=v[1], dataSync=v[2],
                                mutex=v[3], write=v[4], committing=v[5]))
        if tag == "db":
            db.append(dict(t=t-start, dirty=v[0], pages=v[1], checkpointMB=(v[2]-v[3])/1048576,
                           waitFree=v[4], threads=v[5]))
        if tag == "mutex":
            mutex.append(dict(t=t-start, calls=v[0], duration=v[1]))
    if not db or not mutex:
        raise ValueError("Missing MySQL counters")
    mutex_diff = list(counters(mutex, ["calls","duration"]))
    db_diff = list(counters(db, ["pages","waitFree"]))
    # The timestamp in each row precedes the canary write. Associate the operation
    # with its midpoint, and the cumulative virtual device counts with the prior interval.
    # The PDH write rate describes the preceding interval on the whole host.
    written_mib = sum(b["winMB"]*(b["t"]-a["t"]) for a,b in zip(host,host[1:]) if b["winMB"] is not None)
    for point in host+volume:
        point["t"] += (point["syncMs"]+point["writeMs"])/2000
    commits = []
    for line in lines("io.tsv"):
        parts = line.split("\t")
        if len(parts) == 6 and parts[1] == "commit":
            commits.append(dict(t=float(parts[0])-start, count=int(parts[2]), ms=float(parts[3])))
    latency = [] if live else [dict(t=p["second"]+.5,v=p["p95"]) for p in table("seconds.csv")]
    probes = [json.loads(x) for x in lines("probes.jsonl")]
    pool = []
    for a, b in zip(probes, probes[1:]):
        def delta(key):
            k = "hikaricp_connections_acquire_seconds_"+key
            return b[k]-a[k]
        pool.append(dict(t=(a["ms"]+b["ms"])/2000-start,acquireMs=1000*delta("sum")/max(1,delta("count")),
                         pending=b["hikaricp_connections_pending"]))
    def per_event(points, elapsed, count):
        n = sum(p[count] for p in points)
        return sum(p[elapsed] for p in points)/n if n else None

    rows = []
    for a, b in zip(commits, commits[1:]):
        left, right = a["t"], b["t"]
        count = b["count"]-a["count"]
        if not count or not .8 <= right-left <= 1.25:
            continue
        ho, vo, vm_io, sc, ps, pg, mx, dash, req = (
            between(x, left, right) for x in (host,volume,vm,cpu,samples,db_diff,mutex_diff,pool,latency))
        if not all([ho,vo,vm_io,sc,ps]):
            continue

        def peak(points,k):
            return max((p[k] for p in points if p[k] is not None), default=None)

        def total(points,k):
            return sum(p[k] for p in points)

        row = dict(second=left, end=right, commits=count, commitMs=(b["ms"]-a["ms"])/count,
                   p95Ms=peak(req,"v"), poolMs=peak(dash,"acquireMs"), pending=peak(dash,"pending"),
                   hostSyncMs=peak(ho,"syncMs"), volumeSyncMs=peak(vo,"syncMs"),
                   winWriteMs=peak(ho,"winWriteMs"), winReadMs=peak(ho,"winReadMs"), winQueue=peak(ho,"winQueue"), winMB=peak(ho,"winMB"),
                   hostLateMs=peak(ho,"lateMs"), volumeLateMs=peak(vo,"lateMs"),
                   vmFlushes=total(vm_io,"vmFlushes"), vmFlushMs=per_event(vm_io,"vmFlushMs","vmFlushes"),
                   vmWriteMs=per_event(vm_io,"vmWriteMs","vmWrites"),
                   ioPressurePct=total(sc,"ioUs")/10000/total(sc,"dt"),
                   cpuPressurePct=total(sc,"cpuUs")/10000/total(sc,"dt"),
                   flushRunMs=total(sc,"flushRunNs")/1e6, writerRunMs=total(sc,"writerRunNs")/1e6,
                   activeSync=sum(bool(p["binSync"]+p["redoSync"]) for p in ps),
                   samples=len(ps), committing=peak(ps,"committing"), mutexWaitMs=total(mx,"duration") if mx else None,
                   pagesFlushed=total(pg,"pages") if pg else None,
                   checkpointMB=peak(between(db,left,right),"checkpointMB"))
        rows.append(row)
    if not rows:
        raise ValueError("No overlapping snapshots")

    def group(items):
        result = dict(windows=len(items), over1s=sum((p["p95Ms"] or 0)>1000 for p in items),
                      hostOver20=sum(p["hostSyncMs"]>=20 for p in items),
                      volumeOver20=sum(p["volumeSyncMs"]>=20 for p in items),
                      logSyncHits=sum(p["activeSync"] for p in items), samples=sum(p["samples"] for p in items))
        for k in ("hostSyncMs","volumeSyncMs","winWriteMs","winReadMs","winQueue","vmFlushMs","vmWriteMs","cpuPressurePct",
                  "ioPressurePct","flushRunMs","writerRunMs","mutexWaitMs","pagesFlushed","checkpointMB","poolMs"):
            vals = [r[k] for r in items]
            result[k] = dict(median=pct(vals,.50),p95=pct(vals),mean=average(vals),peak=pct(vals,1))
        return result

    summary = clean(dict(config=config,hostWrittenMiB=written_mib,hostSamples=len(host),volumeSamples=len(volume),
            dbSeconds=db[-1]["t"]-db[0]["t"],pagesWritten=db[-1]["pages"]-db[0]["pages"],
            dirtyBegin=db[0]["dirty"],dirtyEnd=db[-1]["dirty"],dirtyMax=max(p["dirty"] for p in db),
            checkpointEndMB=db[-1]["checkpointMB"],checkpointMaxMB=max(p["checkpointMB"] for p in db),
            slowHostWrite=sum(p["winWriteMs"]>=10 for p in rows if p["winWriteMs"] is not None),
            vmFlushCount=sum(p["vmFlushes"] for p in vm),vmWriteCount=sum(p["vmWrites"] for p in vm),
            schedRuntimeSeconds=cpu[-1]["t"]-cpu[0]["t"], device=next(iter(devices)), windows=len(rows),
            first=rows[0]["second"],last=rows[-1]["end"],throttleUs=sum(p["throttleUs"] for p in cpu),
            memoryPressureUs=sum(p["memUs"] for p in cpu),bufferWaits=db[-1]["waitFree"]-db[0]["waitFree"],
            vhdGrowthBytes=host[-1]["vhdBytes"]-host[0]["vhdBytes"] if host[-1]["vhdBytes"] else None,
            peak= max(rows,key=lambda p:p["commitMs"]),
            normal=group([p for p in rows if p["commitMs"]<5]),
            moderate=group([p for p in rows if 5<=p["commitMs"]<20]),
            slow=group([p for p in rows if p["commitMs"]>=20])))
    print("windows",len(rows),"through",summary["last"],"config",config)
    print("peak",summary["peak"])
    for tag in ("normal","slow"):
        g = summary[tag]
        print(tag,g["windows"],"host/volume over 20ms",g["hostOver20"],g["volumeOver20"],
              "sync hits",g["logSyncHits"],"/",g["samples"])
    if live:
        return
    if len(rows)<830 or config[:2]!=["1","1"]:
        raise ValueError("Incomplete coverage or different durability")
    with (folder/"layers.csv").open("w",newline="",encoding="utf8") as f:
        writer = csv.DictWriter(f, list(rows[0]))
        writer.writeheader()
        writer.writerows(clean(r) for r in rows)
    (folder/"layers.json").write_text(json.dumps(summary, indent=2)+"\n",encoding="utf8")


if __name__ == "__main__":
    parser = argparse.ArgumentParser()
    parser.add_argument("folder",type=Path)
    parser.add_argument("--live",action="store_true")
    args = parser.parse_args()
    analyze(args.folder,args.live)
