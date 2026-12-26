"""Paired 4 KiB synchronous probes on Windows and an anonymous Docker volume.
Only use with a random disposable SportTutor lab. No application data is read.
"""
import csv
import ctypes
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import time
import threading

PYTHON = "python@sha256:2d44738ebf4ce5f63b9d9ea871e9c7cfdc0426f7b0c97cac915fd88ded1d86bb"
VDISK = Path(os.environ.get("LOCALAPPDATA", ".")) / "Docker/wsl/disk/docker_data.vhdx"


class PhysicalDisk:
    """English counter paths also work on non-English Windows. Single disk host."""
    def __init__(self):
        self.lib = ctypes.WinDLL("pdh")
        self.query = ctypes.c_void_p()
        self.handles = {}
        self.check(self.lib.PdhOpenQueryW(None, 0, ctypes.byref(self.query)))
        for key, suffix in [
            ("winWriteMs", "Avg. Disk sec/Write"), ("winReadMs", "Avg. Disk sec/Read"),
            ("winQueue", "Avg. Disk Queue Length"), ("winWrites", "Disk Writes/sec"),
            ("winMB", "Disk Write Bytes/sec"), ("winBusy", "% Idle Time"),
        ]:
            h = ctypes.c_void_p()
            path = "\\PhysicalDisk(_Total)\\" + suffix
            self.check(self.lib.PdhAddEnglishCounterW(self.query, path, 0, ctypes.byref(h)))
            self.handles[key] = h
        self.check(self.lib.PdhCollectQueryData(self.query))

    @staticmethod
    def check(status):
        if status:
            raise OSError("PDH status %08x" % (status & 0xffffffff))

    def read(self):
        self.check(self.lib.PdhCollectQueryData(self.query))
        values = {}
        for key, h in self.handles.items():
            buf = (ctypes.c_double * 2)()
            status = self.lib.PdhGetFormattedCounterValue(h, 0x8200, None, ctypes.byref(buf))
            if status:
                values[key] = None
                continue
            v = buf[1]
            if key.endswith("Ms"):
                v *= 1000
            elif key == "winMB":
                v /= 1048576
            elif key == "winBusy":
                v = 100 - v
            values[key] = round(v, 4)
        values["vhdBytes"] = VDISK.stat().st_size if VDISK.exists() else None
        return values


def diskstat():
    info = Path("/proc/self/mountinfo").read_text().splitlines()
    dev = next(x.split()[2] for x in info if x.split()[4] == "/probe")
    disk = next(x.split() for x in Path("/proc/diskstats").read_text().splitlines()
                if ":".join(x.split()[:2]) == dev)
    return dict(device=dev, vmWrites=disk[7], vmWriteMs=disk[10], vmQueueMs=disk[13],
                vmFlushes=disk[18], vmFlushMs=disk[19])


def probe(folder, end, stream, windows):
    meter = PhysicalDisk() if windows else None
    if windows and VDISK.is_file() and Path(tempfile.gettempdir()).drive.lower()!=VDISK.drive.lower():
        raise ValueError("Place the Windows temporary directory on the VHDX drive")
    at = time.perf_counter()
    writer = None
    block = bytearray(os.urandom(4096))
    with tempfile.TemporaryFile(dir=folder, buffering=0) as file:
        while time.time() < end:
            now = time.perf_counter()
            data = meter.read() if meter else diskstat()
            before = time.time_ns() // 1000000
            begin = time.perf_counter()
            file.seek(0)
            block[0] = (block[0] + 1) % 256
            if file.write(block) != 4096:
                raise IOError("short write")
            written = time.perf_counter()
            os.fsync(file.fileno())
            done = time.perf_counter()
            row = dict(ms=before, lateMs=round((now-at)*1000, 3),
                       writeMs=round((written-begin)*1000, 4),
                       syncMs=round((done-written)*1000, 4), **data)
            if writer is None:
                writer = csv.DictWriter(stream, list(row))
                writer.writeheader()
            writer.writerow(row)
            stream.flush()
            at = max(at+.25, time.perf_counter())
            time.sleep(max(0, at-time.perf_counter()))


# Read runqueue delay of dedicated log threads and pressure of this MySQL cgroup.
SCHED = r"""
set -eu
read -r pidname < /proc/1/comm
[ "$pidname" = mysqld ]
while read -r a b dev root path rest; do
 if [ "$path" = /var/lib/mysql ]; then device=$dev; break; fi
done < /proc/self/mountinfo
for task in /proc/1/task/*; do
 read -r name < "$task/comm" || continue
 case "$name" in
  ib_log_flush) flush=$task;;
  ib_log_writer) writer=$task;;
 esac
done
echo "ms,device,flushCpuNs,flushRunNs,writerCpuNs,writerRunNs,ioUs,cpuUs,memUs,throttleUs"
while [ "$(date +%s)" -lt FINISH ]; do
 read -r fc fw rest < "$flush/schedstat"
 read -r wc ww rest < "$writer/schedstat"
 read -r io < /sys/fs/cgroup/io.pressure
 read -r cpu < /sys/fs/cgroup/cpu.pressure
 read -r mem < /sys/fs/cgroup/memory.pressure
 while read -r name value; do if [ "$name" = throttled_usec ]; then throttle=$value; break; fi; done < /sys/fs/cgroup/cpu.stat
 echo "$(date +%s%3N),$device,$fc,$fw,$wc,$ww,${io##*=},${cpu##*=},${mem##*=},$throttle"
 sleep 0.5
done
"""

# Enable point-in-time waits only inside the disposable lab. Do not record SQL or file names.
WAITS = """
update performance_schema.setup_consumers set enabled='YES' where name='events_waits_current';
select 'config',@@sync_binlog,@@innodb_flush_log_at_trx_commit,@@binlog_group_commit_sync_delay,
@@binlog_group_commit_sync_no_delay_count,@@innodb_redo_log_capacity,@@innodb_io_capacity,
@@innodb_io_capacity_max,@@innodb_flush_method,@@innodb_buffer_pool_size,@@innodb_log_writer_threads;
"""
SAMPLE = """
select 'sample',unix_timestamp(now(3)),
coalesce(sum(event_name='wait/io/file/sql/binlog' and operation='sync'),0),
coalesce(sum(event_name='wait/io/file/innodb/innodb_log_file' and operation='sync'),0),
coalesce(sum(event_name='wait/io/file/innodb/innodb_data_file' and operation='sync'),0),
coalesce(sum(event_name like 'wait/synch/mutex/%'),0),
coalesce(sum(event_name like 'wait/io/file/%' and operation='write'),0),
(select count(*) from performance_schema.threads where processlist_state like '%commit%')
from performance_schema.events_waits_current where end_event_id is null;
"""
COUNTERS = """
select 'db',unix_timestamp(now(3)),
sum(if(variable_name='Innodb_buffer_pool_pages_dirty',variable_value,0)),
sum(if(variable_name='Innodb_buffer_pool_pages_flushed',variable_value,0)),
sum(if(variable_name='Innodb_redo_log_current_lsn',variable_value,0)),
sum(if(variable_name='Innodb_redo_log_checkpoint_lsn',variable_value,0)),
sum(if(variable_name='Innodb_buffer_pool_wait_free',variable_value,0)),
sum(if(variable_name='Threads_running',variable_value,0))
from performance_schema.global_status;
select 'mutex',unix_timestamp(now(3)),sum(count_star),round(sum(sum_timer_wait)/1e9,3)
from performance_schema.events_waits_summary_global_by_event_name
where event_name like 'wait/synch/mutex/sql/MYSQL_BIN_LOG%' or event_name like 'wait/synch/mutex/innodb/log%';
"""


def monitor(project, out, end):
    if not re.fullmatch("sporttutor-lab-[a-f0-9]{32}", project):
        raise ValueError("Only temporary lab instances are supported")
    cid = subprocess.check_output(["docker", "ps", "--no-trunc", "--filter",
            "label=com.docker.compose.project="+project, "--filter",
            "label=com.docker.compose.service=mysql", "--format", "{{.ID}}"], text=True).strip()
    if not re.fullmatch("[a-f0-9]{64}", cid):
        raise RuntimeError("No unique lab database")
    errs = []

    def staff(key, args, script):
        try:
            with (out/key).open("wb") as f:
                subprocess.run(["docker", *args], input=script.encode(), stdout=f, check=True,
                               timeout=max(10, end-time.time()+15))
        except Exception as e:
            errs.append((key, str(e)))

    sql = (SAMPLE + "select sleep(0.2);\n") * 4 + SAMPLE + COUNTERS + "select sleep(0.2);\n"
    # Performance Schema timestamps need not align with host second boundaries.
    n = max(1, int((end-time.time())/1.02))
    jobs = [
        ("volume.csv", ["run","--rm","-i","--pull=never","--network","none","--cap-drop","ALL",
            "--read-only","--memory","64m","--volume","/probe",PYTHON,"python","-B","-u","-","volume",str(end)],
            Path(__file__).read_text(encoding="utf8")),
        ("sched.csv", ["exec","-i",cid,"bash","-s"], SCHED.replace("FINISH",str(int(end)))),
        ("waits.tsv", ["exec","-i",cid,"sh","-c",'MYSQL_PWD=$(cat /run/secrets/db_root) mysql -uroot --unbuffered -NB'],
            WAITS + sql*n),
    ]
    threads = [threading.Thread(target=staff, args=job) for job in jobs]
    for t in threads:
        t.start()
    with (out/"host.csv").open("w", newline="") as f:
        probe(None, end, f, True)
    for t in threads:
        t.join()
    if errs:
        raise RuntimeError(errs)


if __name__ == "__main__":
    if sys.argv[1] == "volume":
        probe("/probe", float(sys.argv[2]), sys.stdout, False)
    elif sys.argv[1] == "host":
        probe(None, time.time()+2, sys.stdout, True)
    else:
        monitor(sys.argv[1], Path(sys.argv[2]), float(sys.argv[3]))
