# RIPterm 1.54 reference checks (2026-12-06, D-029)

`measure_ref.py <harness.exe>` renders its own synthetic RIP text (no corpus material) and compares the
host harness with the numbers measured in RIPterm 1.54 (internal engineering record, not published).
`docs/` holds our own synthetic documents that were run in RIPterm (copied from a private capture store,
not published); the script writes equivalent documents of its own.
Lines are PASS, FAIL or INFO. INFO is a record of an open question and is never counted as a pass.
Build harnesses with `tests/native-host/build_harness.sh` (pinned tree and patched tree).
