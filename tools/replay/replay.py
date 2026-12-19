#!/usr/bin/env python3
"""Replay a recorded ski day into the iOS simulator or the Android emulator as live GPS, and screenshot it.

Debug builds only. See tools/replay/README.md. Fixtures (real GPS) live outside the repo, in ~/.pistio/fixtures.
"""
import argparse
import csv
import datetime as dt
import os
import shutil
import subprocess
import sys
import time

FIXTURES = os.path.expanduser(os.environ.get("PISTIO_FIXTURES", "~/.pistio/fixtures"))
ADB = os.path.expanduser(os.environ.get("ADB", "~/Library/Android/sdk/platform-tools/adb"))
IOS_BUNDLE = "app.pistio.ios"
ANDROID_PKG = "app.pistio.android"


def sh(*cmd, check=True, timeout=120):
    try:
        r = subprocess.run(cmd, capture_output=True, text=True, timeout=timeout)
    except subprocess.TimeoutExpired:
        if check:
            sys.exit(f"timed out: {' '.join(cmd)}")
        return ""
    if check and r.returncode != 0:
        sys.exit(f"failed: {' '.join(cmd)}\n{r.stderr.strip()}")
    return r.stdout.strip()


def fixture_path(name):
    if os.path.exists(name):
        return os.path.abspath(name)
    for ext in ("", ".csv", ".skiz"):
        p = os.path.join(FIXTURES, name + ext)
        if os.path.exists(p):
            return p
    sys.exit(f"no fixture {name!r} (looked in {FIXTURES})")


def load(path):
    """(time, lat, lon) of a Nodes.csv fixture; .skiz archives are read with unzip."""
    if path.endswith(".skiz"):
        text = sh("unzip", "-p", path, "Nodes.csv")
    else:
        text = open(path).read()
    pts = []
    for row in csv.reader(text.splitlines()):
        try:
            pts.append((float(row[0]), float(row[1]), float(row[2])))
        except (ValueError, IndexError):
            continue
    pts.sort()
    return pts


def at_epoch(pts, hhmm):
    """'10:37' or '10:37:30' on the fixture's own day (local time), or a bare epoch."""
    if ":" not in hhmm:
        return float(hhmm)
    day = dt.datetime.fromtimestamp(pts[0][0]).date()
    parts = [int(x) for x in hhmm.split(":")] + [0]
    return dt.datetime(day.year, day.month, day.day, parts[0], parts[1], parts[2]).timestamp()


def thinned(fixture, pts, spec):
    """A copy of the fixture with one fix every SECS between two times (written next to the fixtures, never in the repo)."""
    window, _, secs = spec.partition("/")
    t0, _, t1 = window.partition("-")
    t0, t1, secs = at_epoch(pts, t0), at_epoch(pts, t1), float(secs or 75)
    rows, last = [], None
    for line in open(fixture).read().splitlines() if not fixture.endswith(".skiz") else sh("unzip", "-p", fixture, "Nodes.csv").splitlines():
        try:
            t = float(line.split(",")[0])
        except ValueError:
            continue
        if t0 <= t <= t1:
            if last is not None and t - last < secs:
                continue
            last = t
        rows.append(line)
    out = os.path.join(FIXTURES, os.path.basename(fixture).rsplit(".", 1)[0] + "-thin.csv")
    open(out, "w").write("\n".join(rows) + "\n")
    return out


def parse_shot(spec, pts, default_at):
    """name, name@10:41:20 or name@+30 (seconds after --at)."""
    name, _, when = spec.partition("@")
    if not when:
        return name, default_at
    if when.startswith("+"):
        return name, default_at + float(when[1:])
    return name, at_epoch(pts, when)


def position(pts, t):
    best = pts[0]
    for p in pts:
        if p[0] > t:
            break
        best = p
    return best


class IOS:
    def __init__(self, udid):
        self.udid = udid

    def prepare(self, fixture):
        # Can hang on a busy Mac; it only matters on the first run.
        sh("xcrun", "simctl", "privacy", self.udid, "grant", "location-always", IOS_BUNDLE, check=False, timeout=15)
        sh("xcrun", "simctl", "terminate", self.udid, IOS_BUNDLE, check=False)
        data = sh("xcrun", "simctl", "get_app_container", self.udid, IOS_BUNDLE, "data")
        dest = os.path.join(data, "tmp", "replay-" + os.path.basename(fixture))
        os.makedirs(os.path.dirname(dest), exist_ok=True)
        shutil.copy(fixture, dest)
        return dest

    def launch(self, path, frm, wall, speed, autostart, friend=None, camera=0):
        args = (["-openFriend", friend] if friend else []) + ["-replayTrack", path, "-replayFrom", str(frm), "-replayWallStart", str(wall), "-replaySpeed", str(speed),
                "-replayAutoStart", "YES" if autostart else "NO", "-replayCamera", str(camera)]
        sh("xcrun", "simctl", "launch", "--terminate-running-process", self.udid, IOS_BUNDLE, *args)

    def open_friend(self, friend):
        pass  # -openFriend at launch: the sheet opens as soon as they're on the map

    def locate(self, lat, lon):
        # Only the map's blue dot follows this; the app's recorder reads the fixture itself (altitude, speed, accuracy).
        sh("xcrun", "simctl", "location", self.udid, "set", f"{lat},{lon}", check=False, timeout=10)

    def tidy(self):
        # A steady status bar; the clock stays real (the app's own times are wall-clock too).
        sh("xcrun", "simctl", "status_bar", self.udid, "override", "--batteryState", "discharging", "--batteryLevel", "80",
           "--wifiBars", "3", "--cellularBars", "3", check=False)

    def offline(self, on):
        if on:
            print("  (iOS: the simulator shares the Mac's network; offline isn't scriptable here)")

    def screenshot(self, out):
        sh("xcrun", "simctl", "io", self.udid, "screenshot", out)

    def cleanup(self):
        sh("xcrun", "simctl", "status_bar", self.udid, "clear", check=False)


class Android:
    def __init__(self, serial):
        self.serial = serial

    def adb(self, *a, check=True):
        return sh(ADB, "-s", self.serial, *a, check=check)

    def prepare(self, fixture):
        for perm in ("ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION", "POST_NOTIFICATIONS"):
            self.adb("shell", "pm", "grant", ANDROID_PKG, "android.permission." + perm, check=False)
        self.adb("shell", "am", "force-stop", ANDROID_PKG)
        name = "replay-" + os.path.basename(fixture)
        d = f"/sdcard/Android/data/{ANDROID_PKG}/files"
        self.adb("shell", "mkdir", "-p", d)
        self.adb("push", fixture, f"{d}/{name}")
        return name

    def launch(self, name, frm, wall, speed, autostart, friend=None, camera=0):
        for k, v in (("", name), (".from", frm), (".wall", wall), (".speed", speed), (".autostart", "1" if autostart else "0"),
                     (".camera", int(camera))):
            self.adb("shell", "setprop", f"debug.pistio.replay{k}", str(v))
        # The launcher activity directly: monkey exits 251 ("SYS_KEYS has no physical keys") on headless emulators.
        self.adb("shell", "am", "start", "-n", f"{ANDROID_PKG}/.MainActivity")

    def open_friend(self, friend):
        # As a tapped message notification does: the Ski tab opens their sheet.
        self.adb("shell", "am", "start", "-n", f"{ANDROID_PKG}/.MainActivity", "--es", "app.pistio.FRIEND_ID", friend, check=False)

    def locate(self, lat, lon):
        pass  # the app draws "You" from the replayed fixes

    def tidy(self):
        self.adb("shell", "settings", "put", "global", "sysui_demo_allowed", "1", check=False)
        self.adb("shell", "am", "broadcast", "-a", "com.android.systemui.demo", "-e", "command", "enter", check=False)
        self.adb("shell", "am", "broadcast", "-a", "com.android.systemui.demo", "-e", "command", "battery", "-e", "level", "80",
                 "-e", "plugged", "false", check=False)

    def offline(self, on):
        v = "disable" if on else "enable"
        self.adb("shell", "svc", "wifi", v, check=False)
        self.adb("shell", "svc", "data", v, check=False)

    def screenshot(self, out):
        png = subprocess.run([ADB, "-s", self.serial, "exec-out", "screencap", "-p"], capture_output=True).stdout
        open(out, "wb").write(png)

    def cleanup(self):
        for k in ("", ".from", ".wall", ".speed", ".autostart", ".camera"):
            self.adb("shell", "setprop", f"debug.pistio.replay{k}", "''", check=False)
        self.adb("shell", "am", "broadcast", "-a", "com.android.systemui.demo", "-e", "command", "exit", check=False)


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("platform", choices=["ios", "android"])
    ap.add_argument("--fixture", required=True, help="name in ~/.pistio/fixtures (day15) or a path (.csv Nodes or .skiz)")
    ap.add_argument("--at", required=True, help="fixture time of the first screenshot: HH:MM[:SS] (fixture's day) or epoch")
    ap.add_argument("--lead", type=float, default=120, help="seconds of live replay before --at (the live state settles)")
    ap.add_argument("--speed", type=float, default=1, help="replay speed; >1 skips ahead but inflates speeds")
    ap.add_argument("--shot", action="append", default=[], help="name[@HH:MM:SS|@+secs]; default: one shot named after --at")
    ap.add_argument("--no-start", action="store_true", help="don't press START (the morning before)")
    ap.add_argument("--offline", action="store_true", help="cut the network for the whole replay (Android)")
    ap.add_argument("--out", default="docs/review/replay", help="screenshot folder")
    ap.add_argument("--udid", default=os.environ.get("PISTIO_SIM"), help="iOS simulator UDID")
    ap.add_argument("--serial", default=os.environ.get("PISTIO_EMU", "emulator-5554"), help="adb serial")
    ap.add_argument("--thin", help="HH:MM:SS-HH:MM:SS/SECS: keep one fix every SECS in that window (a gondola's sparse GPS)")
    ap.add_argument("--friend", help="open this friend's sheet (demo-0 Ana, demo-1 Mihai, demo-2 Ioana) for the shots")
    ap.add_argument("--camera", type=float, default=0, help="keep the skier framed, this many metres across (0: leave the map be)")
    ap.add_argument("--hold", action="store_true", help="leave the app running in replay after the last shot")
    a = ap.parse_args()

    fixture = fixture_path(a.fixture)
    pts = load(fixture)
    if a.thin:
        fixture = thinned(fixture, pts, a.thin)
        pts = load(fixture)
    at = at_epoch(pts, a.at)
    frm = at - a.lead * a.speed
    shots = sorted((parse_shot(s, pts, at) for s in (a.shot or [a.at.replace(":", "")])), key=lambda s: s[1])
    os.makedirs(a.out, exist_ok=True)
    if a.platform == "ios":
        if not a.udid:
            sys.exit("--udid (or PISTIO_SIM) is required for iOS")
        dev = IOS(a.udid)
    else:
        dev = Android(a.serial)

    path = dev.prepare(fixture)
    dev.offline(a.offline)
    wall = time.time() + 3
    lat, lon = position(pts, frm)[1:]
    dev.locate(lat, lon)
    dev.launch(path, frm, wall, a.speed, not a.no_start, a.friend, a.camera)
    print(f"replaying {os.path.basename(fixture)} from {dt.datetime.fromtimestamp(frm):%H:%M:%S} at {a.speed}x "
          f"on {a.platform}; shots: {', '.join(n for n, _ in shots)}")
    last = None
    opened = not a.friend
    try:
        for name, t in shots:
            while True:
                now = time.time()
                ft = frm + (now - wall) * a.speed
                p = position(pts, ft)
                if p != last:
                    dev.locate(p[1], p[2])
                    last = p
                if not opened and ft >= t - 20 * a.speed:
                    dev.open_friend(a.friend)
                    opened = True
                if ft >= t:
                    break
                time.sleep(min(1.0, max(0.05, (t - ft) / a.speed)))
            dev.tidy()
            out = os.path.join(a.out, f"{name}-{a.platform}.png")
            dev.screenshot(out)
            print(f"  {dt.datetime.fromtimestamp(t):%H:%M:%S}  {out}")
    finally:
        if a.offline:
            dev.offline(False)
        if not a.hold:
            dev.cleanup()


if __name__ == "__main__":
    main()
