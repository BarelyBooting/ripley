#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Finds RIPley's process and threads in a Perfetto trace of the device timing tests, by name and by the tests' own markers.

Take the trace (debug build; markers of a release build are not recorded), with the app not running when it starts:

    adb shell am force-stop com.barelybooting.rip
    adb push tools/trace/device-trace.pbtxt /data/local/tmp/
    adb shell "cat /data/local/tmp/device-trace.pbtxt | perfetto --txt -c - -o /data/misc/perfetto-traces/ripley.pftrace -d"
    adb shell am instrument -w -e class com.barelybooting.rip.device.HostileStreamFramesDeviceTest \\
        com.barelybooting.rip.test/androidx.test.runner.AndroidJUnitRunner
    adb pull /data/misc/perfetto-traces/ripley.pftrace        (after the 90 seconds of the config)

Then, with the pip package `perfetto` installed:

    python tools/trace/find_app.py ripley.pftrace
    python tools/trace/find_app.py --selftest [--config tools/trace/device-trace.pbtxt]

Exit 0: the process named com.barelybooting.rip is the one that wrote the markers, and it is named directly.
Exit 1: it has another name (such as zygote64), or the two lookups disagree.
Exit 2: could not tell, because the trace has no markers or cannot be read.
The self-test uses traces it makes itself, so it checks this script and the config's syntax, not a phone."""
import argparse
import os
import sys
import tempfile

APP = "com.barelybooting.rip"
MARKER = "ripley-step:"


def look(path):
    from perfetto.trace_processor import TraceProcessor
    with TraceProcessor(trace=path) as tp:
        named = {r.pid for r in tp.query(f"select pid from process where name = '{APP}'")}
        marked = {r.pid: r.name for r in tp.query(
            "select distinct p.pid as pid, p.name as name from slice s join process_track t on s.track_id = t.id "
            f"join process p using (upid) where s.name glob '{MARKER}*'")}
        threads = sorted((r.tid, r.name or "?") for r in tp.query(
            f"select tid, thread.name as name from thread join process using (upid) where process.name = '{APP}'"))
    return named, marked, threads


def verdict(named, marked):
    if not marked:
        return 2, f"COULD NOT TELL: no '{MARKER}' markers in the trace"
    if set(marked) != named:
        return 1, f"FAIL: pids named {APP}: {sorted(named) or 'none'}; pids with markers: {marked}"
    return 0, f"OK: pid {sorted(named)} is named {APP} and wrote the markers"


def synthetic(path, renamed, marker=True, marker_pid=200):
    """A phone in five packets: zygote64 forks pid 200, which is renamed to the app (or not) and writes one marker."""
    from perfetto.protos.perfetto.trace.perfetto_trace_pb2 import Trace
    t = Trace()

    def tree(ts, *procs):
        p = t.packet.add(timestamp=ts, trusted_packet_sequence_id=1)
        for pid, ppid, cmd in procs:
            p.process_tree.processes.add(pid=pid, ppid=ppid, cmdline=[cmd])

    tree(1000, (100, 1, "zygote64"), (300, 1, "other"))
    b = t.packet.add(trusted_packet_sequence_id=1).ftrace_events
    b.cpu = 0

    def event(ts, pid):
        return b.event.add(timestamp=ts, pid=pid)

    e = event(2000, 100).task_newtask
    e.pid, e.comm, e.clone_flags = 200, "main", 0
    if renamed:
        e = event(3000, 200).task_rename
        e.pid, e.oldcomm, e.newcomm = 200, "main", "elybooting.rip"
    if marker:
        getattr(event(4000, marker_pid), "print").buf = f"S|{marker_pid}|{MARKER}tools|1\n"
        getattr(event(5000, marker_pid), "print").buf = f"F|{marker_pid}|{MARKER}tools|1\n"
    # The rename is what makes Perfetto read the process's command line again.
    tree(6000, (200, 100, APP if renamed else "zygote64"))
    with open(path, "wb") as f:
        f.write(t.SerializeToString())


def selftest(config):
    from google.protobuf import text_format
    from perfetto.protos.perfetto.trace.perfetto_trace_pb2 import TraceConfig
    bad = 0
    with open(config, encoding="utf-8") as f:
        cfg = text_format.Parse(f.read(), TraceConfig())     # an unknown or misspelt field raises
    events = {e for d in cfg.data_sources for e in d.config.ftrace_config.ftrace_events}
    missing = {"task/task_newtask", "task/task_rename"} - events
    print("config:", "ok" if not missing else f"FAIL, missing {sorted(missing)}")
    bad += bool(missing)
    cases = [("renamed app", dict(renamed=True), 0), ("process still called zygote64", dict(renamed=False), 1),
             ("markers from another process", dict(renamed=True, marker_pid=300), 1),
             ("no markers", dict(renamed=True, marker=False), 2)]
    with tempfile.TemporaryDirectory() as d:
        for i, (name, args, want) in enumerate(cases):
            path = os.path.join(d, f"{i}.pftrace")
            synthetic(path, **args)
            named, marked, _ = look(path)
            got, text = verdict(named, marked)
            print(f"{'ok  ' if got == want else 'FAIL'} {name}: exit {got}, want {want} ({text})")
            bad += got != want
    return 1 if bad else 0


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("trace", nargs="?")
    ap.add_argument("--selftest", action="store_true")
    ap.add_argument("--config", default=os.path.join(os.path.dirname(os.path.abspath(__file__)), "device-trace.pbtxt"))
    a = ap.parse_args()
    if a.selftest:
        return selftest(a.config)
    if not a.trace:
        ap.error("give a trace file or --selftest")
    try:
        named, marked, threads = look(a.trace)
    except Exception as e:
        print(f"COULD NOT TELL: {type(e).__name__}: {e}")
        return 2
    code, text = verdict(named, marked)
    print(text)
    for tid, name in threads:
        print(f"  thread {tid} {name}")
    return code


if __name__ == "__main__":
    sys.exit(main())
