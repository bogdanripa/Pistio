#!/usr/bin/env python3
"""Turns the addresses in an iPhone crash trace from our own logs into functions and lines (on a Mac with Xcode).

    tools/crashes/symbolicate.py --build 41 < trace.txt

Reads the `stack` or `trace` of a `crash` log event. Understands `Pistio +123456` (MetricKit) and
`3  Pistio  0x0000000102f4c1a8 Pistio + 123456` (our own handler). Only Pistio's frames change. The symbols come from
that build's .xcarchive, looked for where the ship scripts and Xcode leave them (ARCHIVES), or from --dsym.
"""
import argparse
import pathlib
import plistlib
import re
import subprocess
import sys

HOME = pathlib.Path.home()
ARCHIVES = [HOME / "Library/Developer/Xcode/Archives", HOME / ".pistio/archives",
            HOME / "git/Pistio/build", HOME / "git/Pistio-reports/build"]
FRAME = re.compile(r"^(?:\d+\s+)?Pistio\s+(?:0x[0-9a-fA-F]+\s+Pistio\s+)?\+\s*(\d+)")
BASE = 0x100000000  # where an iOS app's code starts before it's moved around in memory


def find_dsym(build):
    for folder in ARCHIVES:
        for archive in folder.rglob("*.xcarchive") if folder.exists() else []:
            try:
                info = plistlib.loads((archive / "Info.plist").read_bytes())
            except (OSError, plistlib.InvalidFileException):
                continue
            dsym = archive / "dSYMs/Pistio.app.dSYM"
            if info.get("ApplicationProperties", {}).get("CFBundleVersion") == build and dsym.exists():
                return dsym


def symbolicate(text, atos):
    """[text] with each Pistio frame named; [atos] takes addresses and answers one name for each."""
    lines = text.splitlines()
    hits = [(i, int(m.group(1))) for i, l in enumerate(lines) if (m := FRAME.match(l.strip()))]
    if hits:
        for (i, _), name in zip(hits, atos([hex(BASE + o) for _, o in hits])):
            lines[i] = f"Pistio  {name}"
    return "\n".join(lines)


def main():
    p = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    p.add_argument("--build", help="the build that crashed, e.g. 41")
    p.add_argument("--dsym", type=pathlib.Path, help="Pistio.app.dSYM, instead of looking for the build's archive")
    a = p.parse_args()
    dsym = a.dsym or (find_dsym(a.build) if a.build else None)
    if not dsym:
        sys.exit(f"No symbols for build {a.build}: its .xcarchive isn't on this Mac.")

    def atos(addresses):
        binary = dsym / "Contents/Resources/DWARF/Pistio"
        return subprocess.run(["xcrun", "atos", "-arch", "arm64", "-o", str(binary), "-l", hex(BASE), *addresses],
                              capture_output=True, text=True, check=True).stdout.splitlines()
    print(symbolicate(sys.stdin.read(), atos))


if __name__ == "__main__":
    main()
