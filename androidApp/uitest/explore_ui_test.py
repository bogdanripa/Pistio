#!/usr/bin/env python3
"""Android UI pass for Explore and the Ski screen, driven over adb (uiautomator dumps + taps).

Same matrix as PistioUITests/ExploreUITests.swift: every way into Explore and back, with the away card shown and
closed, the location button, relaunch while exploring, at a resort (START), and the name step.

    python3 androidApp/uitest/explore_ui_test.py            # a running emulator, debug build installed, signed in
    ADB=~/Library/Android/sdk/platform-tools/adb SHOTS=docs/review/build30 python3 androidApp/uitest/explore_ui_test.py

Location comes from `adb emu geo fix`; nothing is mocked. Exit code 0 only if every case passes.
"""
import os, re, subprocess, sys, time, xml.etree.ElementTree as ET

ADB = os.path.expanduser(os.environ.get("ADB", "~/Library/Android/sdk/platform-tools/adb"))
PKG = "app.pistio.android"
SHOTS = os.environ.get("SHOTS")
BUCHAREST = (26.1025, 44.4268)  # lon, lat
SINAIA = (25.5260, 45.3515)


def adb(*a, check=True):
    return subprocess.run([ADB, *a], capture_output=True, text=True, check=check).stdout


def geo(p):
    adb("emu", "geo", "fix", str(p[0]), str(p[1]))


def nodes():
    adb("shell", "uiautomator", "dump", "/sdcard/ui.xml", check=False)
    xml = adb("shell", "cat", "/sdcard/ui.xml", check=False)
    try:
        root = ET.fromstring(xml[xml.index("<?xml"):] if "<?xml" in xml else xml)
    except Exception:
        return []
    return list(root.iter("node"))


def label(n):
    return (n.get("text") or "") + "|" + (n.get("content-desc") or "")


def find(text, exact=False):
    for n in nodes():
        l = label(n)
        if (exact and text in l.split("|")) or (not exact and text.lower() in l.lower()):
            return n
    return None


def centre(n):
    x1, y1, x2, y2 = map(int, re.findall(r"\d+", n.get("bounds")))
    return (x1 + x2) // 2, (y1 + y2) // 2


def wait(text, timeout=20, exact=False):
    end = time.time() + timeout
    while time.time() < end:
        n = find(text, exact)
        if n is not None:
            return n
        time.sleep(1)
    return None


def wait_gone(text, timeout=10):
    end = time.time() + timeout
    while time.time() < end:
        if find(text) is None:
            return True
        time.sleep(1)
    return False


def tap(text, timeout=20, exact=False):
    n = wait(text, timeout, exact)
    if n is None:
        raise AssertionError(f"'{text}' not on screen")
    x, y = centre(n)
    adb("shell", "input", "tap", str(x), str(y))
    time.sleep(1.5)


def see(text, timeout=20):
    if wait(text, timeout) is None:
        raise AssertionError(f"expected '{text}' on screen")


def absent(text):
    if find(text) is not None:
        raise AssertionError(f"'{text}' should not be on screen")


def launch(at, fresh=True):
    geo(at)
    if fresh:
        adb("shell", "am", "force-stop", PKG)
    adb("shell", "monkey", "-p", PKG, "-c", "android.intent.category.LAUNCHER", "1")
    time.sleep(6)
    geo(at)
    # The one-time name step (build 29+) and the location disclosure, if they come up.
    if find("Friends see this name") is not None:
        tap("Done", exact=True)
    if find("No thanks") is not None:
        tap("No thanks")


AWAY = "You're not at a ski area"
BAR = "EXPLORING"
BACK = "Back to where I am"


def explore_from_away_card(name="Sinaia"):
    tap("EXPLORE RESORTS")
    row = wait(name, 8)
    if row is None:
        # Not in the list: search for it.
        tap("Search any ski area")
        time.sleep(1)
        adb("shell", "input", "text", name)
        time.sleep(2)
        row = None
        for _ in range(15):
            # The row, not the search field that now says the same.
            hits = [n for n in nodes() if name.lower() in label(n).lower() and n.get("class", "") != "android.widget.EditText"]
            if hits:
                row = hits[-1]
                break
            time.sleep(1)
    if row is None:
        raise AssertionError(f"no row for {name}")
    x, y = centre(row)
    adb("shell", "input", "tap", str(x), str(y))  # one tap opens the resort page
    time.sleep(2)
    tap("Open slope map")
    see(BAR)
    absent("START")


def back_to(expect):
    tap(BACK)
    if not wait_gone(BAR, 15):
        raise AssertionError("the Exploring bar stayed after Back")
    see(expect, 30)


def case_away_explore_back():
    launch(BUCHAREST)
    see(AWAY, 40)
    explore_from_away_card()
    back_to(AWAY)


def case_away_explore_locate_back():
    launch(BUCHAREST)
    see(AWAY, 40)
    explore_from_away_card()
    tap("Show where I am")
    time.sleep(4)
    see(BAR)
    absent(AWAY)
    back_to(AWAY)


def case_card_closed_back():
    launch(BUCHAREST)
    see(AWAY, 40)
    explore_from_away_card()
    back_to(AWAY)
    tap("Close", exact=True)
    see(BAR)  # the map still shows Sinaia: the bar offers the way back
    back_to(AWAY)  # build 29 bug: Back did nothing here


def case_locate_while_away():
    launch(BUCHAREST)
    see(AWAY, 40)
    tap("Show where I am")
    time.sleep(4)
    absent(BAR)
    absent("START")


def case_relaunch_while_exploring():
    launch(BUCHAREST)
    see(AWAY, 40)
    explore_from_away_card()
    launch(BUCHAREST)
    if wait(BAR, 10) is not None:
        back_to(AWAY)
    else:
        see(AWAY, 30)
    absent("START")


def case_at_resort_start():
    launch(SINAIA)
    see("START", 60)
    tap("Show where I am")
    see("START")


CASES = [case_away_explore_back, case_away_explore_locate_back, case_card_closed_back,
         case_locate_while_away, case_relaunch_while_exploring, case_at_resort_start]


def main():
    results = []
    for c in CASES:
        try:
            c()
            results.append((c.__name__, "PASS", ""))
        except Exception as e:
            results.append((c.__name__, "FAIL", str(e)))
        if SHOTS:
            os.makedirs(SHOTS, exist_ok=True)
            with open(os.path.join(SHOTS, f"android-{c.__name__}.png"), "wb") as f:
                f.write(subprocess.run([ADB, "exec-out", "screencap", "-p"], capture_output=True).stdout)
    for name, r, why in results:
        print(f"{r}  {name}  {why}")
    sys.exit(0 if all(r == "PASS" for _, r, _ in results) else 1)


if __name__ == "__main__":
    main()
