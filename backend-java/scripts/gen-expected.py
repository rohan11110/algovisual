#!/usr/bin/env python3
"""Writes samples/programs/<Name>.expected.json for samples that do not have one yet.

The expected result is what the program does on a plain JVM, with no agent. The sample tests then
check the instrumented run produces the same stdout and status, which catches tracer bugs that
change program behaviour. Hand-written expectations (limits, compile errors) are never overwritten.

Usage: scripts/gen-expected.py [--force]   (needs JAVA_HOME pointing at JDK 25)
"""
import json
import os
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PROGRAMS = ROOT / "samples" / "programs"
JAVA = Path(os.environ.get("JAVA_HOME", "/opt/homebrew/opt/openjdk@25")) / "bin" / "java"
MANUAL = {"InfiniteLoop", "TightLoop", "DeepRecursion", "HugeAllocation", "SystemExit", "HugeTrace",
          "CompileErrorSample"}


def main() -> int:
    force = "--force" in sys.argv
    for src in sorted(PROGRAMS.glob("*.java")):
        name = src.stem
        out = PROGRAMS / f"{name}.expected.json"
        if name in MANUAL or (out.exists() and not force):
            continue
        stdin_file = PROGRAMS / f"{name}.stdin"
        stdin = stdin_file.read_bytes() if stdin_file.exists() else b""
        proc = subprocess.run([str(JAVA), "-Xmx128m", str(src)], input=stdin, capture_output=True,
                              timeout=60, cwd=PROGRAMS)
        expected = {"stdout": proc.stdout.decode("utf-8")}
        if proc.returncode == 0:
            expected["status"] = "completed"
        else:
            m = re.search(r'Exception in thread "main" ([\w.$]+)', proc.stderr.decode("utf-8"))
            if not m:
                print(f"{name}: exit {proc.returncode} without an uncaught exception:\n{proc.stderr.decode()}")
                return 1
            expected["status"] = "runtime_error"
            expected["errorType"] = m.group(1)
        out.write_text(json.dumps(expected, indent=2) + "\n")
        print(f"{name}: {expected['status']} {expected['stdout'].strip()[:60]!r}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
