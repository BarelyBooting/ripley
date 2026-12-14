#!/usr/bin/env python3
"""RIPley interop lab server. See tools/lab/README.md. Binds 127.0.0.1 unless --bind-all is given."""
import argparse
import os
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from lablib.labcore import Lab, LabLog  # noqa: E402
from lablib import scen, servers  # noqa: E402

REPO = os.path.abspath(os.path.join(HERE, "..", ".."))


def parse_args(argv):
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--bind-all", action="store_true", help="bind 0.0.0.0 (reachable from the network). Default: 127.0.0.1 only")
    ap.add_argument("--telnet-port", type=int, default=2323, help="0 to disable (default 2323)")
    ap.add_argument("--ssh-ports", default="2222,2223", help="comma list; the same host key on every port (default 2222,2223)")
    ap.add_argument("--control-port", type=int, default=2300, help="0 to disable (default 2300)")
    ap.add_argument("--rotate-key", action="store_true", help="present the ROTATED host key instead of key A on every SSH port")
    ap.add_argument("--keytype", default="ed25519", choices=["ed25519", "rsa", "ecdsa"])
    ap.add_argument("--state-dir", default=os.path.join(HERE, ".lab-state"))
    ap.add_argument("--log", default=None, help="JSON-lines log file (default <state-dir>/lab.jsonl)")
    ap.add_argument("--scenario", default=None, help="run this scenario at once instead of the menu (see --list)")
    ap.add_argument("--param", action="append", default=[], metavar="K=V", help="scenario parameter, repeatable")
    ap.add_argument("--user", default="lab")
    ap.add_argument("--password", default="lab-throwaway-NOT-A-REAL-PASSWORD")
    ap.add_argument("--list", action="store_true", help="list scenario names and exit")
    return ap.parse_args(argv)


def build(args, echo=True):
    params = dict(kv.split("=", 1) for kv in args.param)
    os.makedirs(args.state_dir, exist_ok=True)
    log = LabLog(args.log or os.path.join(args.state_dir, "lab.jsonl"), echo=echo)
    lab = Lab(log, params=params, scenario=args.scenario, user=args.user, password=args.password, repo_root=REPO)
    bind = "0.0.0.0" if args.bind_all else "127.0.0.1"
    started = {"telnet": None, "ssh": [], "control": None, "lab": lab, "threads": []}
    keya = servers.load_or_create_key(args.state_dir, "a", args.keytype)
    keyb = servers.load_or_create_key(args.state_dir, "rotated", args.keytype)
    key, label = (keyb, "rotated") if args.rotate_key else (keya, "a")
    log.event("lab_start", bind=bind, scenario=args.scenario, params=params, user=args.user,
              password_note="throwaway lab credential: " + args.password, keytype=args.keytype,
              presented_key=label, fp_a=servers.fingerprint(keya), fp_rotated=servers.fingerprint(keyb))
    if args.telnet_port:
        p, t = servers.start_telnet(lab, bind, args.telnet_port)
        started["telnet"] = p
        started["threads"].append(t)
    for sp in [int(x) for x in args.ssh_ports.split(",") if x.strip()]:
        p, t = servers.start_ssh(lab, bind, sp, key, label)
        started["ssh"].append(p)
        started["threads"].append(t)
    if args.control_port:
        p, t = servers.start_control(lab, bind, args.control_port)
        started["control"] = p
        started["threads"].append(t)
    return started


def main(argv=None):
    args = parse_args(argv)
    if args.list:
        for n in sorted(scen.REGISTRY):
            print("%-22s %s" % (n, (scen.REGISTRY[n].__doc__ or "").strip().split("\n")[0]))
        return 0
    if args.scenario and args.scenario not in scen.REGISTRY:
        print("unknown scenario %r (see --list)" % args.scenario, file=sys.stderr)
        return 2
    st = build(args)
    lab = st["lab"]
    try:
        while True:
            time.sleep(1)
    except KeyboardInterrupt:
        lab.stop.set()
        lab.log.event("lab_stop")
    return 0


if __name__ == "__main__":
    sys.exit(main())
