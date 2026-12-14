"""Telnet and SSH listeners, host keys, control port."""
import base64
import hashlib
import os
import socket
import threading
import time

import logging
import paramiko
logging.getLogger("paramiko").setLevel(logging.CRITICAL)

from .scen import run_lab_session
from .session import SshSession, TelnetSession


def serve_socket(bind, port, handler, lab, name):
    ls = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    ls.setsockopt(socket.SOL_SOCKET, socket.SO_REUSEADDR, 1)
    ls.bind((bind, port))
    ls.listen(64)
    ls.settimeout(0.5)
    lab.log.event("listen", server=name, bind=bind, port=ls.getsockname()[1])

    def loop():
        while not lab.stop.is_set():
            try:
                c, addr = ls.accept()
            except socket.timeout:
                continue
            except OSError:
                break
            threading.Thread(target=handler, args=(c, addr), daemon=True).start()
        ls.close()

    t = threading.Thread(target=loop, daemon=True, name=name)
    t.start()
    return ls.getsockname()[1], t


# ------------------------------------------------------------------ telnet
def start_telnet(lab, bind, port):
    def handle(sock, addr):
        cid = lab.new_cid()
        s = TelnetSession(lab, cid, sock, addr)
        s.ev("accept", peer="%s:%d" % addr[:2], port=sock.getsockname()[1])
        try:
            if lab.scenario != "e.rst":
                s.offer()
                s.settle(0.6)
            run_lab_session(s)
        except Exception as e:
            s.ev("lab_error", err=repr(e))
        finally:
            s.ev("conn_end", rx_total=s.rx_total, tx_total=s.tx_total)
            try:
                sock.close()
            except OSError:
                pass

    return serve_socket(bind, port, handle, lab, "telnet")


# ------------------------------------------------------------------ SSH keys
def fingerprint(key):
    return "SHA256:" + base64.b64encode(hashlib.sha256(key.asbytes()).digest()).decode().rstrip("=")


def load_or_create_key(state_dir, name, keytype="ed25519"):
    """Host key `name` (e.g. "a", "rotated"), created on first use and kept. Ed25519 is written in OpenSSH format
    through the `cryptography` package (a paramiko dependency); RSA and ECDSA through paramiko."""
    os.makedirs(state_dir, exist_ok=True)
    path = os.path.join(state_dir, "host_%s_%s" % (keytype, name))
    if not os.path.exists(path):
        if keytype == "ed25519":
            from cryptography.hazmat.primitives import serialization
            from cryptography.hazmat.primitives.asymmetric import ed25519
            k = ed25519.Ed25519PrivateKey.generate()
            data = k.private_bytes(serialization.Encoding.PEM, serialization.PrivateFormat.OpenSSH, serialization.NoEncryption())
            with open(path, "wb") as f:
                f.write(data)
        elif keytype == "rsa":
            paramiko.RSAKey.generate(2048).write_private_key_file(path)
        elif keytype == "ecdsa":
            paramiko.ECDSAKey.generate().write_private_key_file(path)
        else:
            raise ValueError(keytype)
    cls = {"ed25519": paramiko.Ed25519Key, "rsa": paramiko.RSAKey, "ecdsa": paramiko.ECDSAKey}[keytype]
    return cls.from_private_key_file(path)


class LabSshInterface(paramiko.ServerInterface):
    def __init__(self, lab, cid):
        self.lab, self.cid = lab, cid
        self.shell = threading.Event()
        self.attempts = 0
        self.authed = False
        self.term = None
        self.size = (80, 25)
        self.session = None  # set once the shell session exists, so window-change can update it

    def ev(self, _ev, **kw):
        self.lab.log.event(_ev, conn=self.cid, proto="ssh", **kw)

    def get_allowed_auths(self, username):
        return "password"

    def check_auth_none(self, username):
        self.attempts += 1
        self.ev("auth_attempt", method="none", user=username, ok=False)
        return paramiko.AUTH_FAILED

    def check_auth_password(self, username, password):
        # The password value is never logged (a real one could be typed by mistake); only its length and whether it matched.
        self.attempts += 1
        ok = username == self.lab.user and password == self.lab.password
        self.ev("auth_attempt", method="password", user=username, password_len=len(password), ok=ok)
        if ok:
            self.authed = True
            return paramiko.AUTH_SUCCESSFUL
        return paramiko.AUTH_FAILED

    def check_auth_publickey(self, username, key):
        self.ev("auth_attempt", method="publickey", user=username, ok=False)
        return paramiko.AUTH_FAILED

    def check_channel_request(self, kind, chanid):
        self.ev("channel_request", kind=kind)
        return paramiko.OPEN_SUCCEEDED if kind == "session" else paramiko.OPEN_FAILED_ADMINISTRATIVELY_PROHIBITED

    def check_channel_pty_request(self, channel, term, width, height, pixelwidth, pixelheight, modes):
        self.term = term.decode() if isinstance(term, bytes) else term
        self.size = (width, height)
        self.ev("pty_request", term=self.term, cols=width, rows=height)
        return True

    def check_channel_shell_request(self, channel):
        self.shell.set()
        return True

    def check_channel_exec_request(self, channel, command):
        self.ev("exec_request_refused", command_len=len(command))
        return False

    def check_channel_env_request(self, channel, name, value):
        self.ev("env_request", name=name.decode() if isinstance(name, bytes) else name)
        return True

    def check_channel_window_change_request(self, channel, width, height, pixelwidth, pixelheight):
        self.size = (width, height)
        if self.session:
            self.session.cols, self.session.rows = width, height
        self.ev("window_change", cols=width, rows=height)
        return True


def start_ssh(lab, bind, port, hostkey, label):
    fp = fingerprint(hostkey)

    def handle(sock, addr):
        cid = lab.new_cid()
        lab.log.event("accept", conn=cid, proto="ssh", peer="%s:%d" % addr[:2], port=sock.getsockname()[1])
        if lab.scenario == "e.rst":
            lab.log.event("scenario", conn=cid, proto="ssh", name="e.rst", phase="start")
            import struct
            sock.setsockopt(socket.SOL_SOCKET, socket.SO_LINGER, struct.pack("ii", 1, 0))
            sock.close()
            lab.log.event("server_reset", conn=cid, proto="ssh")
            return
        iface = LabSshInterface(lab, cid)
        t = paramiko.Transport(sock)
        t.add_server_key(hostkey)
        t.local_version = "SSH-2.0-RIPleyLab_1"
        sess = None
        try:
            lab.log.event("ssh_hostkey_offered", conn=cid, proto="ssh", fp=fp, key=label, keytype=hostkey.get_name(), port=sock.getsockname()[1])
            try:
                t.start_server(server=iface)
            except (paramiko.SSHException, EOFError, OSError) as e:
                lab.log.event("ssh_negotiation_failed", conn=cid, proto="ssh", err=type(e).__name__, detail=str(e)[:120],
                              auth_attempts=iface.attempts)
                return
            lab.log.event("ssh_negotiated", conn=cid, proto="ssh", client_version=t.remote_version)
            chan = t.accept(timeout=30)
            if chan is None:
                lab.log.event("ssh_no_channel", conn=cid, proto="ssh", auth_attempts=iface.attempts)
                return
            if not iface.shell.wait(15):
                lab.log.event("ssh_no_shell", conn=cid, proto="ssh")
                return
            sess = SshSession(lab, cid, chan, t, addr)
            sess.cols, sess.rows = iface.size
            sess.ttype = iface.term
            iface.session = sess
            run_lab_session(sess)
        except Exception as e:
            lab.log.event("lab_error", conn=cid, proto="ssh", err=repr(e))
        finally:
            lab.log.event("conn_end", conn=cid, proto="ssh", auth_attempts=iface.attempts, authed=iface.authed,
                          rx_total=sess.rx_total if sess else 0, tx_total=sess.tx_total if sess else 0)
            try:
                t.close()
            except Exception:
                pass

    return serve_socket(bind, port, handle, lab, "ssh")


# ------------------------------------------------------------------ control port (raw line protocol)
def start_control(lab, bind, port):
    """Line protocol so a test (including the instrumented app tests, which use plain sockets) can read the log:
    PING | NEXT | LOG <from-index> | COUNT <event> | MARK <text>. Replies end with a line `.END`."""
    import json

    def handle(sock, addr):
        f = sock.makefile("rwb", buffering=0)
        try:
            for raw in f:
                parts = raw.decode("utf-8", "replace").strip().split(" ", 1)
                cmd, arg = parts[0].upper(), (parts[1] if len(parts) > 1 else "")
                out = []
                if cmd == "PING":
                    out = ["PONG"]
                elif cmd == "NEXT":
                    out = [str(lab.log.next_index())]
                elif cmd == "LOG":
                    out = [json.dumps(r) for r in lab.log.since(int(arg or 0))]
                elif cmd == "COUNT":
                    out = [str(sum(1 for r in lab.log.since(0) if r["ev"] == arg))]
                elif cmd == "MARK":
                    out = [str(lab.log.event("mark", text=arg[:200])["i"])]
                else:
                    out = ["ERR unknown command"]
                f.write(("\n".join(out) + "\n.END\n").encode())
        except OSError:
            pass
        finally:
            sock.close()

    return serve_socket(bind, port, handle, lab, "control")
