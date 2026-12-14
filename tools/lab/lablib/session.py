"""Transport-neutral session: the scenarios talk to this, not to sockets."""
import copy
import select
import socket
import struct
import time

from . import telnetcodec as tc
from .labcore import hx, sha


class Gone(Exception):
    """The peer is gone (closed, reset, or we closed). Scenarios let it propagate."""


class Session:
    kind = "?"

    def __init__(self, lab, cid, peer):
        self.lab = copy.copy(lab)  # per-session parameter overlay: a scenario's setdefault never leaks to other connections
        self.lab.params = dict(lab.params)
        self.cid, self.peer = cid, peer
        self.cols, self.rows = 80, 25
        self.ttype = None
        self.pending = b""
        self.closed = False
        self.rx_total = 0
        self.tx_total = 0
        self.rip = None  # None unknown, True/False after detection
        self.t0 = time.monotonic()

    def ev(self, _ev, **kw):
        return self.lab.log.event(_ev, conn=self.cid, proto=self.kind, **kw)

    # -- subclass hooks
    def _wire_send(self, b):  # bytes already framed for the wire
        raise NotImplementedError

    def _recv_raw(self, timeout):  # -> bytes (maybe empty) or None at EOF
        raise NotImplementedError

    def _close(self):
        raise NotImplementedError

    def _reset(self):
        raise NotImplementedError

    def _frame(self, data):  # app data -> wire bytes
        return bytes(data)

    # -- public API
    def send(self, data, sizes=None, delay=0.0, log=True, label=""):
        """Send application data. `sizes` is an optional list of write sizes over the WIRE bytes
        (for telnet that is after IAC doubling); `delay` seconds between writes, or a callable(size)->seconds."""
        wire = self._frame(data)
        if self.closed:
            raise Gone()
        try:
            if sizes is None:
                self._wire_send(wire)
            else:
                off = 0
                for n in sizes:
                    if self.closed or self.lab.stop.is_set():
                        raise Gone()
                    self._wire_send(wire[off:off + n])
                    off += n
                    d = delay(n) if callable(delay) else delay
                    if d:
                        time.sleep(d)
                if off < len(wire):
                    self._wire_send(wire[off:])
        except (OSError, EOFError) as e:
            self.closed = True
            self.ev("tx_failed", err=type(e).__name__)
            raise Gone() from e
        self.tx_total += len(data)
        if log:
            self.ev("tx", label=label, app_len=len(data), wire_len=len(wire), sha256=sha(data),
                    writes=(len(sizes) if sizes is not None else 1))

    def recv(self, timeout=1.0, log=True):
        """Application bytes from the client. b'' on timeout, None at EOF."""
        if self.pending:
            d, self.pending = self.pending, b""
            return d
        if self.closed:
            return None
        try:
            d = self._recv_raw(timeout)
        except (OSError, EOFError):
            d = None
        if d is None:
            self.closed = True
            self.ev("eof")
            return None
        if d:
            self.rx_total += len(d)
            if log:
                self.ev("rx", len=len(d), hex=hx(d), ascii=d[:96].decode("latin-1").encode("ascii", "replace").decode())
        return d

    def drain(self, quiet=0.3, maxwait=3.0):
        """Collect everything the client sends until `quiet` seconds of silence (or maxwait)."""
        buf = b""
        end = time.monotonic() + maxwait
        last = time.monotonic()
        while time.monotonic() < end:
            d = self.recv(min(0.1, quiet), log=False)
            if d is None:
                break
            if d:
                buf += d
                last = time.monotonic()
            elif time.monotonic() - last >= quiet:
                break
        if buf:
            self.rx_total += len(buf)
        return buf

    def close(self):
        if not self.closed:
            self.closed = True
            self.ev("server_close")
            try:
                self._close()
            except OSError:
                pass

    def reset(self):
        if not self.closed:
            self.closed = True
            self.ev("server_reset")
            try:
                self._reset()
            except OSError:
                pass


def _linger_rst(sock):
    sock.setsockopt(socket.SOL_SOCKET, socket.SO_LINGER, struct.pack("ii", 1, 0))
    sock.close()


class TelnetSession(Session):
    kind = "telnet"

    def __init__(self, lab, cid, sock, peer):
        super().__init__(lab, cid, peer)
        self.sock = sock
        sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
        self.dec = tc.Decoder()
        self.client_will, self.client_wont, self.client_do, self.client_dont = set(), set(), set(), set()
        self.we_will = {tc.ECHO, tc.SGA}
        self.asked_do = {tc.TTYPE, tc.NAWS}
        self.answered = set()

    def _frame(self, data):
        return tc.escape(data)

    def _wire_send(self, b):
        self.sock.sendall(b)

    def _close(self):
        try:
            self.sock.shutdown(socket.SHUT_WR)
        except OSError:
            pass
        self.sock.close()

    def _reset(self):
        _linger_rst(self.sock)

    def offer(self):
        """Server's opening negotiation. Logged; the client's answers are logged as they arrive."""
        wire = b"".join([tc.cmd(tc.WILL, tc.ECHO), tc.cmd(tc.WILL, tc.SGA), tc.cmd(tc.DO, tc.TTYPE), tc.cmd(tc.DO, tc.NAWS)])
        self.sock.sendall(wire)
        self.ev("telnet_offer", hex=wire.hex(), text="WILL ECHO, WILL SGA, DO TTYPE, DO NAWS")

    def _recv_raw(self, timeout):
        r, _, _ = select.select([self.sock], [], [], timeout)
        if not r:
            return b""
        try:
            wire = self.sock.recv(4096)
        except ConnectionResetError:
            self.ev("peer_reset")
            return None
        if not wire:
            return None
        data, events = self.dec.feed(wire)
        for e in events:
            self._event(e)
        return data

    def _event(self, e):
        if e[0] == "neg":
            verb, opt = e[1], e[2]
            self.ev("telnet_rx_neg", verb=verb, opt=tc.optname(opt), opt_num=opt)
            if verb == "WILL":
                self.client_will.add(opt)
                if opt not in self.answered:
                    self.answered.add(opt)
                    if opt in self.asked_do:
                        if opt == tc.TTYPE:
                            self.sock.sendall(tc.sb(tc.TTYPE, bytes([tc.TTYPE_SEND])))
                    else:
                        self.sock.sendall(tc.cmd(tc.DONT, opt))
            elif verb == "WONT":
                self.client_wont.add(opt)
            elif verb == "DO":
                self.client_do.add(opt)
                if opt not in self.we_will and ("do", opt) not in self.answered:
                    self.answered.add(("do", opt))
                    self.sock.sendall(tc.cmd(tc.WONT, opt))
            elif verb == "DONT":
                self.client_dont.add(opt)
        elif e[0] == "sb":
            opt, pl = e[1], e[2]
            if opt == tc.NAWS and len(pl) == 4:
                self.cols, self.rows = (pl[0] << 8) | pl[1], (pl[2] << 8) | pl[3]
                self.ev("naws", cols=self.cols, rows=self.rows, hex=pl.hex())
            elif opt == tc.TTYPE and pl[:1] == bytes([tc.TTYPE_IS]):
                self.ttype = pl[1:].decode("latin-1")
                self.ev("ttype", ttype=self.ttype)
            else:
                self.ev("telnet_rx_sb", opt=tc.optname(opt), hex=pl.hex())
        else:
            self.ev("telnet_rx_iac", code=e[1])

    def settle(self, secs=0.6):
        """Let the opening negotiation complete; application bytes that arrive meanwhile are kept."""
        end = time.monotonic() + secs
        while time.monotonic() < end:
            d = self.recv(0.1)
            if d is None:
                raise Gone()
            if d:
                self.pending += d
        self.ev("telnet_offered_summary", will=sorted(tc.optname(o) for o in self.client_will),
                wont=sorted(tc.optname(o) for o in self.client_wont), do=sorted(tc.optname(o) for o in self.client_do),
                dont=sorted(tc.optname(o) for o in self.client_dont), ttype=self.ttype, cols=self.cols, rows=self.rows)


class SshSession(Session):
    kind = "ssh"

    def __init__(self, lab, cid, chan, transport, peer):
        super().__init__(lab, cid, peer)
        self.chan, self.transport = chan, transport

    def _wire_send(self, b):
        self.chan.sendall(b)

    def _recv_raw(self, timeout):
        if self.chan.closed or self.chan.eof_received and not self.chan.recv_ready():
            return None
        self.chan.settimeout(timeout)
        try:
            d = self.chan.recv(4096)
        except socket.timeout:
            return b""
        return d if d else None

    def _close(self):
        try:
            self.chan.close()
        finally:
            self.transport.close()

    def _reset(self):
        sock = self.transport.sock
        try:
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_LINGER, struct.pack("ii", 1, 0))
        finally:
            sock.close()
            self.transport.active = False

    def settle(self, secs=0.0):
        pass
