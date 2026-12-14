#!/usr/bin/env python3
"""Host-side self-test of the lab. Starts the lab's own servers on ephemeral ports, drives them with independent
Python clients, and asserts. Each major check also runs once with a PLANTED DEFECT and must fail then: a check
that cannot fail proves nothing. Usage: python tools/lab/selftest.py [-k substring]"""
import hashlib
import os
import select
import socket
import sys
import time
import traceback

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import logging
import paramiko  # noqa: E402
logging.getLogger("paramiko").setLevel(logging.CRITICAL)
from lablib import gen, servers  # noqa: E402
from lablib.labcore import Lab, LabLog, sha  # noqa: E402

REPO = os.path.abspath(os.path.join(HERE, "..", ".."))
SCRATCH = os.environ.get("RIPLEY_LAB_SCRATCH", "build/scratch/ripley-lab")
STATE = os.path.join(SCRATCH, "selftest-state")
IAC, DO, DONT, WILL, WONT, SB, SE = 255, 253, 254, 251, 252, 250, 240
ESC = b"\x1b"
RIP_REPLY = b"RIPSCRIP015410\n"


class Fail(AssertionError):
    pass


def need(cond, msg):
    if not cond:
        raise Fail(msg)


# ------------------------------------------------------------------ harness
class Harness:
    def __init__(self, scenario=None, params=None, rotate=False, ssh_ports=(0, 0), keytype="ed25519"):
        os.makedirs(STATE, exist_ok=True)
        self.log = LabLog(None, echo=False)
        self.lab = Lab(self.log, params=params, scenario=scenario, repo_root=REPO, rip_wait=1.0)
        self.keya = servers.load_or_create_key(STATE, "a", keytype)
        self.keyb = servers.load_or_create_key(STATE, "rotated", keytype)
        key, label = (self.keyb, "rotated") if rotate else (self.keya, "a")
        self.fp_a, self.fp_b = servers.fingerprint(self.keya), servers.fingerprint(self.keyb)
        self.tport, _ = servers.start_telnet(self.lab, "127.0.0.1", 0)
        self.sports = [servers.start_ssh(self.lab, "127.0.0.1", p, key, label)[0] for p in ssh_ports]
        self.cport, _ = servers.start_control(self.lab, "127.0.0.1", 0)

    def __enter__(self):
        return self

    def __exit__(self, *a):
        self.lab.stop.set()
        time.sleep(0.7)

    def events(self, ev=None, since=0, **match):
        out = []
        for r in self.log.since(since):
            if (ev is None or r["ev"] == ev) and all(r.get(k) == v for k, v in match.items()):
                out.append(r)
        return out

    def wait_event(self, ev, timeout=10, since=0, **match):
        end = time.time() + timeout
        while time.time() < end:
            e = self.events(ev, since, **match)
            if e:
                return e
            time.sleep(0.05)
        raise Fail("timed out waiting for log event %s %s" % (ev, match))


# ------------------------------------------------------------------ independent telnet client
class TClient:
    """A small Telnet terminal written separately from the lab's codec (different parsing method)."""

    def __init__(self, port, ttype=b"XTERM-TEST", size=(100, 30), naws=True, rip_reply=RIP_REPLY, host="127.0.0.1"):
        self.s = socket.create_connection((host, port), timeout=5)
        self.ttype, self.size, self.naws, self.rip_reply = ttype, size, naws, rip_reply
        self.buf = b""
        self.wire = bytearray()
        self.data = bytearray()
        self.seen = []  # (verb, opt) from the server
        self.sent_all = bytearray()
        self.rip_sent = bytearray()
        self.scan = 0
        self.eof = False
        self.err = None

    def send(self, b):
        self.sent_all += b
        self.s.sendall(b)

    def send_data(self, b):  # application data to wire: double 0xFF
        self.send(b.replace(b"\xff", b"\xff\xff"))

    def pump(self, timeout=0.2):
        r, _, _ = select.select([self.s], [], [], timeout)
        if not r:
            return True
        try:
            w = self.s.recv(65536)
        except (ConnectionResetError, ConnectionAbortedError) as e:
            self.eof, self.err = True, type(e).__name__
            return False
        if not w:
            self.eof = True
            return False
        self.wire += w
        self._parse(w)
        return True

    def _parse(self, w):
        b = self.buf + w
        i = 0
        out = bytearray()
        while i < len(b):
            if b[i] != IAC:
                j = b.find(b"\xff", i)
                j = len(b) if j < 0 else j
                out += b[i:j]
                i = j
                continue
            if i + 1 >= len(b):
                break
            c = b[i + 1]
            if c == IAC:
                out.append(255)
                i += 2
            elif c in (DO, DONT, WILL, WONT):
                if i + 2 >= len(b):
                    break
                self._neg(c, b[i + 2])
                i += 3
            elif c == SB:
                k = b.find(bytes([IAC, SE]), i + 2)
                if k < 0:
                    break
                self._sb(b[i + 2], b[i + 3:k])
                i = k + 2
            else:
                i += 2
        self.buf = b[i:]
        self.data += out
        # probes: every ESC [ ! in the decoded data gets one reply, exactly once
        text = bytes(self.data)
        n = 0
        while True:
            j = text.find(ESC + b"[!", self.scan)
            if j < 0:
                break
            self.scan = j + 3
            n += 1
        if n and self.rip_reply is not None:
            self.rip_sent += self.rip_reply * n
            self.send(self.rip_reply * n)

    def _neg(self, verb, opt):
        self.seen.append((verb, opt))
        if verb == DO and opt == 24:
            self.send(bytes([IAC, WILL, 24]))
        elif verb == DO and opt == 31:
            if self.naws:
                self.send(bytes([IAC, WILL, 31]))
                w, h = self.size
                self.send(bytes([IAC, SB, 31, w >> 8, w & 255, h >> 8, h & 255, IAC, SE]))
            else:
                self.send(bytes([IAC, WONT, 31]))
        elif verb == DO:
            self.send(bytes([IAC, WONT, opt]))
        elif verb == WILL and opt in (1, 3):
            self.send(bytes([IAC, DO, opt]))
        elif verb == WILL:
            self.send(bytes([IAC, DONT, opt]))

    def _sb(self, opt, payload):
        if opt == 24 and payload[:1] == b"\x01":
            self.send(bytes([IAC, SB, 24, 0]) + self.ttype + bytes([IAC, SE]))

    def run(self, secs=1.0):
        end = time.time() + secs
        while time.time() < end and self.pump(0.1):
            pass

    def until(self, needle, timeout=10):
        end = time.time() + timeout
        while time.time() < end:
            if needle in self.data:
                return True
            if not self.pump(0.1):
                break
        return needle in self.data

    def close(self):
        try:
            self.s.close()
        except OSError:
            pass


class SClient:
    """paramiko client that answers ESC[! like a RIP-capable terminal."""

    def __init__(self, port, user="lab", password="lab-throwaway-NOT-A-REAL-PASSWORD", size=(80, 25), rip_reply=RIP_REPLY, auth=True):
        self.sock = socket.create_connection(("127.0.0.1", port), timeout=5)
        self.t = paramiko.Transport(self.sock)
        self.t.start_client(timeout=10)
        self.hostkey = self.t.get_remote_server_key()
        self.fp = servers.fingerprint(self.hostkey)
        self.data = bytearray()
        self.scan = 0
        self.rip_reply = rip_reply
        self.chan = None
        self.eof = False
        if auth:
            self.t.auth_password(user, password)
            self.chan = self.t.open_session()
            self.chan.get_pty("xterm-test", size[0], size[1])
            self.chan.invoke_shell()

    def pump(self, timeout=0.2):
        self.chan.settimeout(timeout)
        try:
            d = self.chan.recv(65536)
        except socket.timeout:
            return True
        if not d:
            self.eof = True
            return False
        self.data += d
        text = bytes(self.data)
        n = 0
        while True:
            j = text.find(ESC + b"[!", self.scan)
            if j < 0:
                break
            self.scan = j + 3
            n += 1
        if n and self.rip_reply:
            self.chan.sendall(self.rip_reply * n)
        return True

    def until(self, needle, timeout=10):
        end = time.time() + timeout
        while time.time() < end:
            if needle in self.data:
                return True
            if not self.pump(0.1):
                break
        return needle in self.data

    def close(self):
        try:
            self.t.close()
        except Exception:
            pass


# ------------------------------------------------------------------ checks (each takes defect=False)
def chk_telnet_negotiation(defect=False):
    with Harness() as h:
        c = TClient(h.tport, naws=not defect)  # planted: the client never sends NAWS
        c.run(1.6)
        wire_seen = set(c.seen)
        for opt in (1, 3):
            need((WILL, opt) in wire_seen, "server did not send WILL %d (client saw %s)" % (opt, sorted(wire_seen)))
        need((DO, 24) in wire_seen and (DO, 31) in wire_seen, "server did not ask for TTYPE and NAWS")
        s = h.wait_event("telnet_offered_summary")[0]
        need("TTYPE" in s["will"] and "NAWS" in s["will"], "log lacks client WILL TTYPE/NAWS: %s" % s["will"])
        need("ECHO" in s["do"] or "SGA" in s["do"], "log lacks the client's DO ECHO/SGA")
        need(s["ttype"] == "XTERM-TEST", "ttype not recorded: %r" % s["ttype"])
        nw = h.events("naws")
        need(nw and (nw[0]["cols"], nw[0]["rows"]) == (100, 30), "NAWS 100x30 not recorded: %s" % nw)
        c.close()


def chk_rip_detect(defect=False):
    with Harness() as h:
        # planted: the client does not answer the probe; the log must then say supported=False and the check must notice
        c = TClient(h.tport, rip_reply=None if defect else RIP_REPLY)
        c.run(2.2)
        d = h.wait_event("rip_detect")[0]
        need(bytes(c.data).count(ESC + b"[!") >= 1, "server never sent ESC[!")
        need(bytes.fromhex(d["reply_hex"]) == RIP_REPLY, "logged reply %s != bytes the client sent %s" % (d["reply_hex"], RIP_REPLY.hex()))
        need(d["supported"] is True, "supported flag false")
        c.close()
    with Harness() as h:  # ANSI-only client: silence must be logged as not supported
        c = TClient(h.tport, rip_reply=None)
        c.run(2.2)
        d = h.wait_event("rip_detect")[0]
        need(d["reply_len"] == 0 and d["supported"] is False, "silent client not logged as no-RIP: %s" % d)
        c.close()


def chk_frag_identity(defect=False, transport="telnet"):
    modes = [("d.frag-1byte", {"stream": "mixed"}), ("d.frag-random", {"seed": "7"}), ("d.frag-4096", {}), ("d.frag-8191", {}),
             ("d.frag-8192", {}), ("d.frag-8193", {})]
    for scen, params in modes:
        params = dict(params, delay="0")
        with Harness(scenario=scen, params=params) as h:
            if transport == "telnet":
                c = TClient(h.tport)
            else:
                c = SClient(h.sports[0])
            stream = gen.stream_by_name(params.get("stream", "all"), REPO)
            ok = c.until(b"FRAG-DONE", timeout=60)
            need(ok, "%s: no FRAG-DONE marker" % scen)
            got = bytes(c.data)
            body = got[got.index(stream[:40]):] if stream[:40] in got else b""
            body = body[:len(stream)]
            if defect:  # planted: one flipped byte in what the client received
                body = body[:100] + bytes([body[100] ^ 1]) + body[101:]
            need(sha(body) == sha(stream) and len(body) == len(stream), "%s: received stream differs (len %d vs %d)" % (scen, len(body), len(stream)))
            fp = h.wait_event("frag_plan")[0]
            need(fp["sha256"] == sha(stream), "logged stream hash differs from generator")
            expect_n = len(gen.plan_sizes(fp["wire_len"], fp["mode"], n=fp["n"], seed=fp["seed"], lo=1, hi=64))
            need(fp["writes"] == expect_n, "logged write count %s != recomputed %s" % (fp["writes"], expect_n))
            need(fp["plan_sha"] == gen.plan_digest(gen.plan_sizes(fp["wire_len"], fp["mode"], n=fp["n"], seed=fp["seed"], lo=1, hi=64)), "plan digest")
            if scen in ("d.frag-4096", "d.frag-8193"):
                need(fp["writes"] == -(-fp["wire_len"] // int(scen.split("-")[-1])), "write count for fixed size")
            c.close()


def chk_iac_wire(defect=False):
    """0xFF in application data is doubled on the wire (server to client) and undoubled by the client."""
    with Harness(scenario="a.ansi") as h:
        c = TClient(h.tport)
        c.until(b"END-OF-ANSI-PAGE", 10)
        need(b"test (0xFF x3, then 'ok'): " + b"\xff" * 6 + b"ok" in bytes(c.wire), "wire lacks the doubled 0xFF run")
        need(b"test (0xFF x3, then 'ok'): " + b"\xff" * 3 + b"ok" in bytes(c.data), "decoded data lacks exactly three 0xFF")
        c.close()
    # client to server: a 0xFF the user types is doubled on the wire and arrives as ONE byte
    with Harness(scenario="g.door", params={"secs": "5"}) as h:
        c = TClient(h.tport)
        c.until(b"DOOR TEST", 10)
        c.send_data(b"\xffq")
        need(bytes([IAC, IAC]) + b"q" in bytes(c.sent_all), "test client did not double 0xFF")
        h.wait_event("key", timeout=5, name="BYTE-FF", hex="ff")
        c.close()


def chk_key_rotation(defect=False):
    port = socket.socket()
    port.bind(("127.0.0.1", 0))
    p = port.getsockname()[1]
    port.close()
    with Harness(ssh_ports=(p,)) as h1:
        c1 = SClient(p, auth=False)
        fp1 = c1.fp
        c1.close()
        need(fp1 == h1.fp_a, "first start did not present key A")
    time.sleep(0.5)
    with Harness(ssh_ports=(p,), rotate=not defect) as h2:  # planted: no --rotate-key
        c2 = SClient(p, auth=False)
        fp2 = c2.fp
        c2.close()
        need(fp2 != fp1, "key did not change on the same port")
        need(fp2 == h2.fp_b, "rotated key is not the logged rotated fingerprint")
        need(h2.wait_event("ssh_hostkey_offered")[0]["fp"] == fp2, "offered-key log differs from key seen")
    # the key is persistent across restarts (A stays A)
    with Harness(ssh_ports=(0,)) as h3:
        c3 = SClient(h3.sports[0], auth=False)
        need(c3.fp == fp1, "key A not stable across restarts")
        c3.close()


def chk_second_port(defect=False):
    with Harness(ssh_ports=(0, 0)) as h:
        a, b = SClient(h.sports[0], auth=False), SClient(h.sports[1], auth=False)
        need(h.sports[0] != h.sports[1], "ports equal")
        same = a.fp == b.fp
        if defect:
            same = not same  # planted: invert expectation
        need(same, "same host, different port must present the same key")
        a.close(); b.close()


def chk_auth_log(defect=False):
    with Harness() as h:
        # refused connection: client sees the key, then leaves without authenticating
        i0 = h.log.next_index()
        c = SClient(h.sports[0], auth=False)
        if defect:  # planted: this connection does authenticate, so "no password arrived" must fail
            try:
                c.t.auth_password("lab", "nope-not-real")
            except paramiko.AuthenticationException:
                pass
        c.close()
        end = h.wait_event("conn_end", since=i0)[0]
        cid = end["conn"]
        need(end["auth_attempts"] == 0, "refused connection shows %s auth attempts" % end["auth_attempts"])
        need(not h.events("auth_attempt", since=i0, conn=cid), "auth_attempt logged on a connection that never authenticated")
        # wrong then right
        i1 = h.log.next_index()
        c = SClient(h.sports[0], auth=False)
        try:
            c.t.auth_password("lab", "wrong-lab-password")
            raise Fail("wrong password accepted")
        except paramiko.AuthenticationException:
            pass
        c.t.auth_password("lab", h.lab.password)
        c.close()
        att = h.wait_event("auth_attempt", since=i1)
        h.wait_event("conn_end", since=i1)
        att = h.events("auth_attempt", since=i1)
        need([a["ok"] for a in att] == [False, True], "attempts not logged in order wrong,right: %s" % [a["ok"] for a in att])
        need(all("ts" in a and a["user"] == "lab" and a["method"] == "password" for a in att), "auth records lack ts/user/method")
        need("wrong-lab-password" not in str(h.log.since(0)), "a typed password value reached the log")


def chk_ssh_scenarios(defect=False):
    with Harness(scenario="a.resize", params={"resize_secs": "6"}) as h:
        c = SClient(h.sports[0], size=(80, 25))
        c.until(b"80x25", 8)
        need(b"80x25" in bytes(c.data), "initial frame for 80x25 missing")
        c.chan.resize_pty(100, 30)
        need(c.until(b"100x30", 6), "no redraw after window-change")
        wc = h.wait_event("window_change")[0]
        need((wc["cols"], wc["rows"]) == ((100, 30) if not defect else (0, 0)), "window_change not logged as 100x30: %s" % wc)
        c.close()
    with Harness(scenario="a.resize", params={"resize_secs": "6"}) as h:  # telnet NAWS resize
        c = TClient(h.tport, size=(80, 25))
        c.until(b"80x25", 8)
        w, hh = 132, 43
        c.send(bytes([IAC, SB, 31, w >> 8, w & 255, hh >> 8, hh & 255, IAC, SE]))
        need(c.until(b"132x43", 6), "no redraw after NAWS")
        c.close()


def chk_door_keys(defect=False):
    keys = [(b"\x1b[A", "UP"), (b"\x1b[B", "DOWN"), (b"\x1b[C", "RIGHT"), (b"\x1b[D", "LEFT"), (b"\x1bOP", "F1"), (b"\x1b[15~", "F5"),
            (b"\t", "TAB"), (b"\x03", "CTRL-C"), (b"x", "'x'"), (b"\x1b", "ESC")]
    for mk in ("telnet", "ssh"):
        with Harness(scenario="g.door", params={"secs": "20"}) as h:
            c = TClient(h.tport) if mk == "telnet" else SClient(h.sports[0])
            c.until(b"DOOR TEST", 10)
            for raw, _ in keys:
                (c.send_data if mk == "telnet" else c.chan.sendall)(raw)
                time.sleep(0.45)  # a lone ESC needs the server's quiet gap to be told from a sequence start
            time.sleep(0.4)
            got = [(e["name"], e["hex"]) for e in h.events("key")]
            want = [(n, r.hex()) for r, n in keys]
            if defect:
                want[4] = ("F2", want[4][1])  # planted: wrong expected name
            need(got == want, "door keys logged %s expected %s" % (got, want))
            c.close()


def chk_rip_tap(defect=False):
    with Harness(scenario="b.rip", params={"watch_secs": "5"}) as h:
        c = TClient(h.tport)
        c.until(b"bottom text line", 10)
        lay = h.wait_event("rip_layout")[0]
        need(len(lay["regions"]) == len(gen.REGIONS), "layout event lacks regions")
        c.send_data(b"RGN-A" if not defect else b"RGN-X")
        time.sleep(0.5)
        rx = [bytes.fromhex(e["hex"]) for e in h.events("rx")]
        need(b"RGN-A" in b"".join(rx), "tap bytes RGN-A not found in log rx: %s" % rx)
        need(b"!|1M" in bytes(c.data), "mouse region commands not sent")
        c.close()


def chk_mixed_and_files(defect=False):
    with Harness(scenario="c.mixed") as h:
        c = TClient(h.tport)
        c.until(b"END-OF-MIXED", 10)
        m = gen.mixed_stream()
        need(m in bytes(c.data), "mixed stream not delivered byte-identically")
        need(b"text then RIP mid-line: !|" in bytes(c.data), "RIP does not start mid-line")
        c.close()
    with Harness(scenario="b.synthetic", params={"file_gap": "0.05"}) as h:
        c = TClient(h.tport)
        c.run(3.0)
        fl = h.wait_event("file_list", timeout=10)[0]
        names = set(os.listdir(os.path.join(REPO, "tests/native-host/synthetic")))
        need(len([f for f in fl["files"] if f.endswith(".rip")]) == len([n for n in names if n.endswith(".rip")]), "file list differs from the directory")
        need(open(os.path.join(REPO, "tests/native-host/synthetic/text.rip"), "rb").read() in bytes(c.data), "text.rip not delivered")
        c.close()


def chk_interrupts(defect=False):
    with Harness(scenario="e.close-mid-rip") as h:
        c = TClient(h.tport)
        c.until(b"before-cut", 8)
        c.run(1.5)
        tail = bytes(c.data)[-len(gen.partial_rip()):]
        need(tail == gen.partial_rip(), "stream does not end with the partial RIP command: %r" % tail)
        need(c.eof, "no EOF after mid-RIP close")
        c.close()
    with Harness(scenario="e.close-mid-esc") as h:
        c = TClient(h.tport)
        c.until(ESC + b"[1;3", 8)
        c.run(1.5)
        need(bytes(c.data).endswith(gen.partial_esc()) and c.eof, "mid-ESC close not delivered")
        c.close()
    for tr in ("telnet", "ssh"):
        with Harness(scenario="e.rst") as h:
            try:
                c = TClient(h.tport) if tr == "telnet" else SClient(h.sports[0], auth=False)
                if tr == "telnet":
                    c.run(1.5)
                    need(c.eof and len(c.data) == 0 and not c.wire, "RST at accept: client got bytes %r eof=%s" % (bytes(c.wire[:20]), c.eof))
                    need(c.err in ("ConnectionResetError", "ConnectionAbortedError", None), "unexpected error " + str(c.err))
                else:
                    raise Fail("ssh handshake succeeded against an RST-on-accept server")
            except (paramiko.SSHException, EOFError, OSError):
                pass  # ssh: handshake must fail
            h.wait_event("server_reset")
    with Harness(scenario="e.half-open", params={"secs": "3"}) as h:
        c = TClient(h.tport)
        c.until(b"server goes silent", 8)
        t0 = time.time()
        c.run(2.0)
        need(not c.eof, "server closed during the half-open window")
        h.wait_event("watch_end", timeout=6)
        c.close()
    with Harness(scenario="e.idle-timeout", params={"idle": "1"}) as h:
        c = TClient(h.tport)
        c.until(b"idle test", 8)
        t0 = time.time()
        c.run(4.0)
        need(c.eof, "idle timeout did not close the connection")
        h.wait_event("idle_timeout_fired")
        c.close()
    with Harness(scenario="e.disconnect-after", params={"secs": "1"}) as h:
        c = TClient(h.tport)
        c.run(4.0)
        need(c.eof and b"." in bytes(c.data), "server-initiated disconnect did not happen")
        h.wait_event("disconnect_after_fired")
        c.close()
    with Harness(scenario="e.rst-mid-rip") as h:
        c = TClient(h.tport)
        c.run(2.0)
        need(c.eof and bytes(c.data).endswith(gen.partial_rip()), "RST mid-RIP: partial bytes missing or no teardown")
        h.wait_event("server_reset")
        c.close()


def chk_long(defect=False):
    with Harness(scenario="f.long", params={"hours": "0.0006", "period": "0.3", "hb": "0.5"}) as h:
        c = TClient(h.tport)
        c.run(3.2)
        hb = h.events("heartbeat")
        need(len(hb) >= 2, "heartbeats: %d" % len(hb))
        need(bytes(c.data).count(b"tick ") >= 4, "ticks missing")
        h.wait_event("long_done", timeout=5)
        c.close()


def chk_hostile(defect=False):
    a, b = gen.hostile_cases(5, 0.1), gen.hostile_cases(5, 0.1)
    need(a == b, "generators are not deterministic")
    need(gen.hostile_cases(6, 0.1) != a or defect, "different seed gave identical output")
    need(len(a) == 9 and all(len(x[1]) > 0 for x in a), "case set changed")
    with Harness(scenario="h.all", params={"scale": "0.05", "seed": "5", "quiet": "0.3", "maxwait": "3"}) as h:
        c = TClient(h.tport)
        end = time.time() + 120
        while time.time() < end and not h.events("hostile_done"):
            c.pump(0.05)  # the client must keep reading and answering while the lab sends
        need(h.events("hostile_done"), "hostile run did not finish")
        done = h.events("hostile_done")[0]
        need(done["probes"] == 9 and done["probes_answered"] == 9, "liveness probes: %s" % done)
        cases = {e["case"]: e for e in h.events("hostile_case")}
        expect = dict(gen.hostile_cases(5, 0.05))
        for name, data in expect.items():
            need(cases[name]["sent_sha256"] == sha(data), "%s: logged hash differs from generator" % name)
        # replies: this client answers exactly the bare ESC[! probes, 15 bytes each
        for name in ("h5-esc-cursor-and-queries", "h9-esc-bang-flood"):
            n = expect[name].count(ESC + b"[!")
            want = 15 * n if not defect else 15 * n + 1
            need(cases[name]["reply_len"] == want, "%s: reply %d bytes, expected %d for %d probes" % (name, cases[name]["reply_len"], want, n))
        need(cases["h7-sound-input-markers"]["reply_len"] == 0, "h7: this client sent bytes it should not have")
        c.close()


def chk_control(defect=False):
    with Harness() as h:
        s = socket.create_connection(("127.0.0.1", h.cport), timeout=5)
        f = s.makefile("rwb", buffering=0)
        f.write(b"PING\n")
        need(f.readline().strip() == b"PONG" and f.readline().strip() == b".END", "PING")
        f.write(b"MARK hello\n")
        i = int(f.readline()); f.readline()
        f.write(("LOG %d\n" % i).encode())
        line = f.readline()
        need(b'"mark"' in line and b"hello" in line, "MARK not visible through LOG")
        s.close()


CHECKS = [
    ("telnet negotiation recorded", chk_telnet_negotiation, True),
    ("RIP detect reply bytes", chk_rip_detect, True),
    ("fragmentation byte identity (telnet)", chk_frag_identity, True),
    ("fragmentation byte identity (ssh)", lambda defect=False: chk_frag_identity(defect, "ssh"), False),
    ("IAC escaping both directions", chk_iac_wire, None),
    ("host key rotation changes fingerprint", chk_key_rotation, True),
    ("second port presents the same key", chk_second_port, True),
    ("auth attempts logged; none on refused connection", chk_auth_log, True),
    ("resize via window-change and NAWS", chk_ssh_scenarios, True),
    ("door keystrokes logged (telnet and ssh)", chk_door_keys, True),
    ("RIP hit screen and tap bytes logged", chk_rip_tap, True),
    ("mixed stream and synthetic files", chk_mixed_and_files, False),
    ("interrupted streams, RST, half-open, idle, disconnect", chk_interrupts, False),
    ("long session heartbeat", chk_long, False),
    ("hostile generators deterministic, replies logged", chk_hostile, True),
    ("control port", chk_control, False),
]


def main():
    import faulthandler
    faulthandler.dump_traceback_later(240, repeat=True)  # a hung check shows its stack instead of silence
    PLANT = {'telnet negotiation recorded': 'NAWS', 'RIP detect reply bytes': 'logged reply', 'fragmentation byte identity (telnet)': 'received stream differs', 'host key rotation changes fingerprint': 'did not change', 'second port presents the same key': 'same host, different port', 'auth attempts logged; none on refused connection': 'refused connection shows', 'resize via window-change and NAWS': 'window_change not logged', 'door keystrokes logged (telnet and ssh)': 'door keys logged', 'RIP hit screen and tap bytes logged': 'tap bytes RGN-A not found', 'hostile generators deterministic, replies logged': 'expected'}
    flt = sys.argv[2] if len(sys.argv) > 2 and sys.argv[1] == "-k" else None
    passed = failed = planted_ok = planted_missed = 0
    t0 = time.time()
    for name, fn, has_plant in CHECKS:
        if flt and flt not in name:
            continue
        try:
            fn()
            passed += 1
            print("PASS   %s" % name, flush=True)
        except Exception as e:
            failed += 1
            print("FAIL   %s: %s" % (name, e), flush=True)
            if not isinstance(e, Fail):
                traceback.print_exc()
        if has_plant:
            want = PLANT.get(name)
            try:
                fn(defect=True)
                planted_missed += 1
                print("MISSED planted defect not detected: %s" % name, flush=True)
            except Fail as e:
                if want and want not in str(e):
                    planted_missed += 1
                    print("MISSED planted defect failed for the WRONG reason (%s): %s" % (name, str(e)[:120]), flush=True)
                    continue
                planted_ok += 1
                print("  planted defect detected (%s): %s" % (name, str(e)[:90]), flush=True)
            except Exception as e:
                planted_missed += 1
                print("  planted run died with a non-assertion error (does not count as detected): %s: %r" % (name, e), flush=True)
    print("\nchecks passed %d, failed %d; planted defects detected %d, missed %d; %.1f s" % (passed, failed, planted_ok, planted_missed, time.time() - t0))
    return 0 if failed == 0 and planted_missed == 0 else 1


if __name__ == "__main__":
    sys.exit(main())
