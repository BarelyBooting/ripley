#!/usr/bin/env python3
# SPDX-License-Identifier: MIT
"""Report skipped unit tests from JUnit XML and fail on a skip that is not expected (#17).

Exit 0: every skip is on the expected list. Exit 1: an unexpected skip, or an expected-skip line that
names no existing test. Exit 2: could not run (no results, or a file that cannot be read). The list is
written to $GITHUB_STEP_SUMMARY when that is set, and always to stdout. --selftest drives each outcome
with fixture XML.
"""
import argparse
import os
import pathlib
import sys
import tempfile
import xml.etree.ElementTree as ET


class CouldNotRun(Exception):
    pass


def read_results(directory):
    """Return ({test id}, {skipped test id: reason}) from every TEST-*.xml under directory."""
    files = sorted(pathlib.Path(directory).rglob("TEST-*.xml"))
    if not files:
        raise CouldNotRun(f"no JUnit XML results in {directory}")
    seen, skipped = set(), {}
    for path in files:
        try:
            root = ET.parse(path).getroot()
        except (ET.ParseError, OSError) as error:
            raise CouldNotRun(f"cannot read {path}: {error}")
        for case in root.iter("testcase"):
            test = f"{case.get('classname')}#{(case.get('name') or '').removesuffix('()')}"
            seen.add(test)
            mark = case.find("skipped")
            if mark is not None:
                reason = mark.get("message") or (mark.text or "").strip().partition("\n")[0]
                reason = reason.removeprefix("org.opentest4j.TestAbortedException: ")
                skipped[test] = " ".join(reason.split()) or "no reason recorded"
    if not seen:
        raise CouldNotRun(f"the JUnit XML in {directory} holds no tests")
    return seen, skipped


def read_expected(path):
    try:
        text = pathlib.Path(path).read_text(encoding="utf-8")
    except OSError as error:
        raise CouldNotRun(f"cannot read {path}: {error}")
    return {line.strip() for line in text.splitlines() if line.strip() and not line.startswith("#")}


def code(text):
    """A Markdown code span that the text cannot break out of."""
    return "`" + text.replace("`", "'") + "`"


def check(results, expected_file):
    """Return (exit status, Markdown report)."""
    lines = ["### Skipped unit tests (a skipped test did not run; it is not a pass)", ""]
    try:
        seen, skipped = read_results(results)
        expected = read_expected(expected_file)
    except CouldNotRun as error:
        return 2, "\n".join(lines + [f"**Could not run:** {error}", ""])
    lines.append(f"{len(skipped)} of {len(seen)} tests skipped.")
    lines.append("")
    for test in sorted(skipped):
        kind = "expected" if test in expected else "**UNEXPECTED**"
        lines.append(f"- {kind}: {code(test)}: {code(skipped[test])}")
    for test in sorted(expected - seen):
        lines.append(f"- **STALE** expected-skip entry, no such test: {code(test)}")
    failed = bool(set(skipped) - expected) or bool(expected - seen)
    return int(failed), "\n".join(lines + [""])


def selftest():
    def suite(*cases):
        return "<testsuite>" + "".join(cases) + "</testsuite>"

    ran = '<testcase classname="p.T" name="ran()"/>'
    skip = '<testcase classname="p.T" name="private()"><skipped message="needs a corpus"/></testcase>'
    new = '<testcase classname="p.T" name="fresh()"><skipped/></testcase>'
    listed = "# comment\np.T#private\n"
    # name, XML files (None: the directory is absent), expected list, wanted status, text the report must hold
    cases = [
        ("expected skip", [suite(ran, skip)], listed, 0, "expected: `p.T#private`: `needs a corpus`"),
        ("expected skip that ran", [suite(ran, '<testcase classname="p.T" name="private()"/>')], listed, 0, "0 of 2"),
        ("unexpected skip", [suite(ran, skip, new)], listed, 1, "**UNEXPECTED**: `p.T#fresh`: `no reason recorded`"),
        ("unexpected skip in a second file", [suite(ran, skip), suite(new)], listed, 1, "`p.T#fresh`"),
        ("stale entry", [suite(ran)], listed, 1, "**STALE**"),
        ("no XML", [], listed, 2, "Could not run"),
        ("no directory", None, listed, 2, "Could not run"),
        ("no tests in the XML", [suite()], "", 2, "Could not run"),
        ("broken XML", [suite(ran), "<testsuite>"], "", 2, "Could not run"),
        ("no expected list", [suite(ran)], None, 2, "Could not run"),
    ]
    bad = 0
    for name, files, expected, want, text in cases:
        with tempfile.TemporaryDirectory() as scratch:
            root = pathlib.Path(scratch)
            if files is not None:
                (root / "xml").mkdir()
                for i, body in enumerate(files):
                    (root / "xml" / f"TEST-{i}.xml").write_text(body, encoding="utf-8")
            if expected is not None:
                (root / "expected.txt").write_text(expected, encoding="utf-8")
            status, report = check(root / "xml", root / "expected.txt")
        ok = status == want and text in report
        bad += not ok
        print(f"{'ok  ' if ok else 'FAIL'} {name}: exit {status}, wanted {want}")
    print(f"selftest: {len(cases) - bad} of {len(cases)} cases passed")
    return int(bad > 0)


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--results", help="directory with the JUnit XML files")
    parser.add_argument("--expected", help="list of tests that may skip")
    parser.add_argument("--selftest", action="store_true")
    args = parser.parse_args()
    if args.selftest:
        return selftest()
    if not args.results or not args.expected:
        parser.error("--results and --expected are required")
    status, report = check(args.results, args.expected)
    print(report)
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as out:
            out.write(report + "\n")
    return status


if __name__ == "__main__":
    sys.exit(main())
