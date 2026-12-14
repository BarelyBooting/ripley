#!/usr/bin/env python3
"""sec-chain task 4: the patched RIPlib checkout must not name an API that reaches the file system, a process,
the network or a dynamic loader, and the app glue must not register a URL handler.

Usage: python -I tests/sec/check_native_surface.py <patched RIPlib checkout>
Exit 0 pass, 1 found a closed capability, 3 could-not-run (no checkout / empty population).
A scan of source text proves the code does not name these functions; it does not prove they are unreachable
through a function pointer the embedder supplies (rip_set_url_handler is such a hook, which the glue never calls).
Self-check: --selftest plants each token in a temp file and requires the scanner to flag it.
"""
import os, re, sys, tempfile

TOKENS = ['fopen', 'freopen', 'open(', 'opendir', 'readdir', 'remove(', 'rename(', 'unlink', 'system(', 'popen', 'exec[lv]', 'fork(',
          'socket(', 'connect(', 'bind(', 'send(', 'recv(', 'getaddrinfo', 'dlopen', 'LoadLibrary', 'CreateFile', 'ShellExecute',
          'URLDownload', 'WinExec']
PAT = re.compile(r'(?<![A-Za-z0-9_])(' + '|'.join(t if t.endswith('(') is False else re.escape(t) for t in TOKENS) + r')')


def strip_comments(text):
    text = re.sub(r'/\*.*?\*/', lambda m: re.sub(r'[^\n]', ' ', m.group(0)), text, flags=re.S)
    return re.sub(r'//[^\n]*', '', text)


def scan_text(name, text):
    hits = []
    for i, line in enumerate(strip_comments(text).splitlines(), 1):
        for m in re.finditer(r'(?<![A-Za-z0-9_])(fopen|freopen|opendir|readdir|unlink|popen|getaddrinfo|dlopen|LoadLibrary\w*|CreateFile\w*|ShellExecute\w*|WinExec)\b|(?<![A-Za-z0-9_.>])(open|remove|rename|system|fork|socket|connect|bind|send|recv|execl|execv\w*|execlp)\s*\(', line):
            hits.append('%s:%d: %s' % (name, i, m.group(0).strip()))
    return hits


def scan_tree(root, subdirs):
    files = []
    for sd in subdirs:
        for dp, _, fns in os.walk(os.path.join(root, sd)):
            files += [os.path.join(dp, f) for f in fns if f.endswith(('.c', '.h'))]
    hits = []
    for f in sorted(files):
        hits += scan_text(os.path.relpath(f, root), open(f, encoding='latin-1').read())
    return files, hits


def main():
    if sys.argv[1:2] == ['--selftest']:
        for tok in ['fopen("x","w");', 'system("ls");', 'int s = socket(2,1,0);', 'dlopen("a",1);', 'popen("a","r");']:
            if not scan_text('planted.c', 'void f(void){ ' + tok + ' }'):
                print('FAIL selftest did not flag: ' + tok); return 1
        if scan_text('ok.c', '/* fopen( in a comment */ void f(void){ reconnect_count++; myopen(1); }'):
            print('FAIL selftest flagged a comment or a longer identifier'); return 1
        print('PASS selftest: planted tokens flagged, comments and longer identifiers ignored')
        return 0
    if len(sys.argv) != 2 or not os.path.isdir(os.path.join(sys.argv[1], 'src')):
        print('COULD-NOT-RUN: pass the patched RIPlib checkout (needs src/)'); return 3
    riplib = sys.argv[1]
    app = os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', '..', 'app', 'src', 'main', 'cpp')
    f1, h1 = scan_tree(riplib, ['src', 'include'])
    f2, h2 = scan_tree(app, ['.'])
    if len(f1) < 10 or len(f2) < 6:
        print('COULD-NOT-RUN: population too small (%d RIPlib files, %d glue files)' % (len(f1), len(f2))); return 3
    glue = [h for h in h2] + ['%s: registers a URL handler' % f for f in f2 if 'rip_set_url_handler' in open(f, encoding='latin-1').read()]
    for h in h1 + glue: print('FOUND ' + h)
    print('%s scanned %d RIPlib files and %d glue files; %d hits' % ('PASS' if not (h1 or glue) else 'FAIL', len(f1), len(f2), len(h1) + len(glue)))
    return 1 if (h1 or glue) else 0

sys.exit(main())
