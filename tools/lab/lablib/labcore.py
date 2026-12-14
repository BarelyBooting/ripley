"""Shared pieces: structured log, parameters, the Lab object."""
import hashlib
import json
import sys
import threading
import time
from datetime import datetime, timezone


def hx(b, limit=256):
    """Hex of at most `limit` bytes, with the true length kept separately by the caller."""
    return bytes(b[:limit]).hex()


def sha(b):
    return hashlib.sha256(bytes(b)).hexdigest()


class LabLog:
    """JSON-lines log. Every record has a monotonically increasing index `i` and a UTC timestamp `ts`.
    Records are kept in memory (for the control port and the self-test) and appended to a file."""

    def __init__(self, path=None, echo=True, keep=200000):
        self.lock = threading.Lock()
        self.recs = []
        self.base = 0
        self.keep = keep
        self.n = 0
        self.echo = echo
        self.fh = open(path, "a", encoding="utf-8", buffering=1) if path else None

    def event(self, _ev, **kw):
        with self.lock:
            rec = {"i": self.n, "ts": datetime.now(timezone.utc).isoformat(timespec="milliseconds"), "ev": _ev}
            rec.update(kw)
            self.n += 1
            self.recs.append(rec)
            if len(self.recs) > self.keep:
                drop = len(self.recs) - self.keep
                del self.recs[:drop]
                self.base += drop
            line = json.dumps(rec, sort_keys=False)
            if self.fh:
                self.fh.write(line + "\n")
            if self.echo:
                try:
                    print(line, file=sys.stderr, flush=True)
                except Exception:
                    pass
        return rec

    def since(self, i=0):
        with self.lock:
            return [r for r in self.recs if r["i"] >= i]

    def next_index(self):
        with self.lock:
            return self.n


class Lab:
    """Run-wide state: log, parameters, selected scenario, credentials, stop flag."""

    def __init__(self, log, params=None, scenario=None, user="lab", password="lab-throwaway-NOT-A-REAL-PASSWORD",
                 repo_root=None, rip_wait=1.5):
        self.log = log
        self.params = dict(params or {})
        self.scenario = scenario
        self.user = user
        self.password = password
        self.repo_root = repo_root
        self.rip_wait = rip_wait
        self.stop = threading.Event()
        self._cid = 0
        self._lock = threading.Lock()

    def new_cid(self):
        with self._lock:
            self._cid += 1
            return self._cid

    def p(self, name, default):
        """Parameter with the type of its default. `--param name=value` overrides."""
        if name not in self.params:
            return default
        v = self.params[name]
        if isinstance(default, bool):
            return str(v).lower() in ("1", "true", "yes", "on")
        if isinstance(default, int):
            return int(float(v))
        if isinstance(default, float):
            return float(v)
        return str(v)


def now():
    return time.monotonic()
