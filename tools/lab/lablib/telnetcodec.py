"""Telnet framing (RFC 854/855) written for the lab: own decoder, own escaping."""

IAC, DONT, DO, WONT, WILL, SB, SE = 255, 254, 253, 252, 251, 250, 240
NOP, GA = 241, 249
ECHO, SGA, TTYPE, NAWS, LINEMODE = 1, 3, 24, 31, 34
TTYPE_IS, TTYPE_SEND = 0, 1
VERBS = {DO: "DO", DONT: "DONT", WILL: "WILL", WONT: "WONT"}
OPTS = {1: "ECHO", 3: "SGA", 24: "TTYPE", 31: "NAWS", 34: "LINEMODE", 0: "BINARY", 5: "STATUS",
        32: "TSPEED", 33: "LFLOW", 35: "XDISPLOC", 36: "ENVIRON", 39: "NEWENVIRON", 37: "AUTH", 38: "ENCRYPT"}


def optname(o):
    return OPTS.get(o, str(o))


def escape(data):
    """Application data to wire: every 0xFF doubled."""
    return bytes(data).replace(b"\xff", b"\xff\xff")


def cmd(verb, opt):
    return bytes([IAC, verb, opt])


def sb(opt, payload):
    return bytes([IAC, SB, opt]) + escape(payload) + bytes([IAC, SE])


class Decoder:
    """Incremental wire-to-data decoder. feed() returns (data, events). Events:
    ("neg", verb_name, option_number), ("sb", option_number, payload_bytes), ("iac", code)."""

    def __init__(self):
        self.state = "data"
        self.verb = None
        self.sbbuf = bytearray()
        self.sbopt = None

    def feed(self, wire):
        out = bytearray()
        ev = []
        for b in wire:
            s = self.state
            if s == "data":
                if b == IAC:
                    self.state = "iac"
                else:
                    out.append(b)
            elif s == "iac":
                if b == IAC:
                    out.append(255)
                    self.state = "data"
                elif b in VERBS:
                    self.verb = b
                    self.state = "verb"
                elif b == SB:
                    self.state = "sbopt"
                else:
                    ev.append(("iac", b))
                    self.state = "data"
            elif s == "verb":
                ev.append(("neg", VERBS[self.verb], b))
                self.state = "data"
            elif s == "sbopt":
                self.sbopt = b
                self.sbbuf = bytearray()
                self.state = "sb"
            elif s == "sb":
                if b == IAC:
                    self.state = "sbiac"
                else:
                    self.sbbuf.append(b)
            elif s == "sbiac":
                if b == IAC:
                    self.sbbuf.append(255)
                    self.state = "sb"
                elif b == SE:
                    ev.append(("sb", self.sbopt, bytes(self.sbbuf)))
                    self.state = "data"
                else:  # malformed: treat as end of subnegotiation and process the byte as a command
                    ev.append(("sb", self.sbopt, bytes(self.sbbuf)))
                    self.state = "data"
        return bytes(out), ev
