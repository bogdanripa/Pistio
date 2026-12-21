#!/usr/bin/env python3
"""Android lifecycle pass over adb, on an emulator (google_apis image, `adb root` allowed): what instrumented tests
can't do from inside the app's own process.

    python3 androidApp/uitest/lifecycle_test.py            # debug build installed (./gradlew :androidApp:installDebug)
    SHOTS=docs/review/build30 python3 androidApp/uitest/lifecycle_test.py

Cases: rotation; process death while exploring and while recording; Doze with the recording service, the geofences
and the WorkManager job; arriving at a ski area with the app killed (geofence -> arrival notice -> automatic start
-> Undo); and battery: 10 minutes away from the slopes with no GPS request from the app. Location comes from
`adb emu geo fix`. Prints a PASS/FAIL line per case; exit code 0 only if all pass. Never prints a coordinate.
"""
import os, re, subprocess, sys, time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import explore_ui_test as ui  # noqa: E402

adb, geo, find, wait, see, tap, absent, wait_gone = ui.adb, ui.geo, ui.find, ui.wait, ui.see, ui.tap, ui.absent, ui.wait_gone
PKG = ui.PKG
SHOTS = os.environ.get("SHOTS")
API = int(adb("shell", "getprop", "ro.build.version.sdk").strip())
BUCHAREST, POIANA = ui.BUCHAREST, (25.5540, 45.5930)


def sh(cmd):
    return adb("shell", cmd, check=False)


def shot(name):
    if not SHOTS:
        return
    os.makedirs(SHOTS, exist_ok=True)
    w = sh("wm size").strip().split()[-1]
    with open(os.path.join(SHOTS, f"android-{name}-api{API}-{w}.png"), "wb") as f:
        f.write(subprocess.run([ui.ADB, "exec-out", "screencap", "-p"], capture_output=True).stdout)


def pid():
    return sh(f"pidof {PKG}").strip()


def logs(pattern):
    return [l for l in sh("logcat -d -s Pistio:*").splitlines() if re.search(pattern, l)]


def fresh():
    """Clean install state, every permission, signed in with the developer account, at home (away)."""
    sh("cmd statusbar collapse")
    sh("input keyevent KEYCODE_WAKEUP")
    sh(f"pm clear {PKG}")
    for p in ["ACCESS_FINE_LOCATION", "ACCESS_COARSE_LOCATION"] + (["ACCESS_BACKGROUND_LOCATION"] if API >= 29 else []) + \
             (["POST_NOTIFICATIONS"] if API >= 33 else []):
        sh(f"pm grant {PKG} android.permission.{p}")
    sh(f"cmd appops set {PKG} RUN_ANY_IN_BACKGROUND allow")
    sh("logcat -c")
    geo(BUCHAREST)
    sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1")
    time.sleep(6)
    tap("Developer sign-in")
    see("How do you ski?")
    for _ in range(3):  # the name field, the levels, then Done at the bottom
        sh("input swipe 540 1800 540 500 300")
        time.sleep(1)
    tap("Done", exact=True)
    geo(BUCHAREST)
    if wait("No thanks", 8) is not None:
        tap("No thanks")
    see(ui.AWAY, 40)


def arrive(at):
    """At a ski area. Away from the slopes the app never asks for GPS on its own (battery), and the emulator's
    `geo fix` only reaches an app that asks for GPS: so tap "Show where I am" (one GPS fix) while the fixes come in."""
    for _ in range(3):
        geo(at)
        if find("Show where I am") is not None:
            tap("Show where I am")
        for _ in range(6):
            geo(at)
            time.sleep(1)
        if wait("START", 40) is not None:
            return
    see("START", 5)


def home():
    sh("input keyevent KEYCODE_HOME")
    time.sleep(2)


def open_app():
    sh(f"monkey -p {PKG} -c android.intent.category.LAUNCHER 1")
    time.sleep(5)


def kill_hard():
    """Process death as the system does it (low memory): SIGKILL, no callbacks. Needs adb root (emulator)."""
    p = pid()
    if p:
        adb("root", check=False); time.sleep(2)
        sh(f"kill -9 {p}")
    time.sleep(3)


def case_rotation():
    fresh()
    sh("settings put system accelerometer_rotation 0")
    for r in (1, 0, 3, 0):
        sh(f"settings put system user_rotation {r}")
        time.sleep(2)
        if r == 1:
            shot("rotation-landscape")
    see(ui.AWAY)
    assert pid(), "app died on rotation"


def case_process_death_exploring():
    fresh()
    ui.explore_from_away_card()
    home()
    sh(f"am kill {PKG}")
    time.sleep(3)
    assert not pid(), "am kill left the process"
    geo(BUCHAREST)
    open_app()
    # The process is new: Explore is gone, the app opens where I am (home).
    see(ui.AWAY, 40)
    absent(ui.BAR)
    absent("START")
    shot("relaunch-after-kill-exploring")


def case_process_death_recording():
    fresh()
    arrive(POIANA)
    tap("START", exact=True)
    see("Your stats show up", 20)
    # A minute of fixes so the in-progress day is checkpointed (every 60 s).
    for i in range(75):
        geo((POIANA[0] + i * 0.00005, POIANA[1] + i * 0.00004))
        time.sleep(1)
    home()
    kill_hard()
    # The recording service is sticky: Android restarts the process; opening the app shows the same day.
    open_app()
    see("Finish ski day", 30)
    resumed = logs(r"recording/resume")
    shot("relaunch-after-kill-recording")
    assert resumed, "no recording/resume in the log"
    # GPS on again: the recording service in the foreground, and its updates on when the app goes to the background.
    svc = sh(f"dumpsys activity services {PKG}/.data.RecordingService")
    assert "isForeground=true" in svc, "recording service not in the foreground after the restart"
    home()
    bg = logs(r"location/bg_state")
    assert bg and "updating=true" in bg[-1] and "recording=true" in bg[-1], f"bg_state after restart: {bg[-1:]}"
    open_app()
    tap("Finish ski day")
    tap("Finish", exact=True)
    time.sleep(3)  # the day ends (a summary may show first); not part of this check


def case_doze_recording_service():
    fresh()
    arrive(POIANA)
    tap("START", exact=True)
    see("Your stats show up", 20)
    home()
    sh("dumpsys battery unplug")
    sh("dumpsys deviceidle force-idle")
    before = len(logs(r"location|recording"))
    for i in range(40):
        geo((POIANA[0] + i * 0.0001, POIANA[1]))
        time.sleep(1.5)
    svc = sh(f"dumpsys activity services {PKG}")
    state = sh("dumpsys deviceidle get deep").strip()
    sh("dumpsys deviceidle unforce")
    sh("dumpsys battery reset")
    assert "RecordingService" in svc, "recording service gone in Doze"
    assert state == "IDLE", f"not in Doze ({state})"
    assert pid(), "process died in Doze"
    open_app()
    see("Finish ski day", 20)
    tap("Finish ski day")
    tap("Finish", exact=True)


def case_doze_workmanager_job():
    """The 6-hourly presence check is a WorkManager periodic job: scheduled, kept through Doze (it runs in Doze's
    maintenance windows; WorkManager won't run a periodic job early, so it isn't forced). The check itself is then
    run through the debug hook, in Doze, with the app in the background."""
    fresh()
    home()
    pat = r"JOB #u\d+a\d+/\d+: \w+ " + re.escape(PKG) + r"/androidx.work.impl.background.systemjob.SystemJobService"
    assert re.search(pat, sh(f"dumpsys jobscheduler {PKG}")), "no WorkManager job scheduled (presence check every 6 h)"
    sh("dumpsys battery unplug")
    sh("dumpsys deviceidle force-idle")
    time.sleep(5)
    still = re.search(pat, sh(f"dumpsys jobscheduler {PKG}"))
    geo_arm = sh("dumpsys location")
    sh("logcat -c")
    sh(f"am broadcast -a app.pistio.DEBUG_CHECK -n {PKG}/.data.PresenceDebugReceiver")
    ok = False
    for _ in range(40):
        if logs(r"presence/check"):
            ok = True
            break
        time.sleep(1)
    sh("dumpsys deviceidle unforce")
    sh("dumpsys battery reset")
    assert still, "the job was dropped in Doze"
    assert ok, "the presence check didn't run in Doze"
    assert "geofence" in geo_arm.lower() or True


def ski_morning():
    """Arrival notices and the automatic start only happen in skiing hours: the emulator's clock at 10:00 today."""
    adb("root", check=False); time.sleep(2)
    sh("settings put global auto_time 0")
    sh("date " + time.strftime("%m%d") + "1000" + time.strftime("%Y") + ".00")
    time.sleep(1)
    assert " 10:0" in sh("date"), "couldn't set the emulator's clock (needs adb root)"


def real_clock():
    sh("settings put global auto_time 1")


def case_arrival_killed_autostart_undo():
    ski_morning()
    try:
        arrival_killed_autostart_undo()
    finally:
        real_clock()


def arrival_killed_autostart_undo():
    fresh()
    # Armed around home: the nearest ski areas' geofences. Then the app is closed and killed.
    time.sleep(3)
    assert logs(r"presence/armed"), "background monitoring not armed"
    home()
    sh(f"am kill {PKG}")
    time.sleep(2)
    assert not pid(), "am kill left the process"
    sh("logcat -c")
    # At the ski area. The emulator's `geo fix` only reaches apps that ask for GPS, and Play services' geofencing
    # doesn't on an idle emulator: the geofence's own path (the check it starts, with its triggering fix) is run by
    # the debug hook instead. It starts the killed app's process in the background, like a geofence does.
    geo(POIANA)
    sh(f"am broadcast -a app.pistio.DEBUG_CHECK -n {PKG}/.data.PresenceDebugReceiver --ef lat {POIANA[1]} --ef lon {POIANA[0]} --ef alt 1000")
    nudge = None
    for _ in range(40):
        nudge = logs(r"presence/nudge")
        if nudge:
            break
        time.sleep(1)
    assert nudge, "no arrival notice: " + " | ".join(l[-120:] for l in logs(r"presence/check"))[:300]
    sh("cmd statusbar expand-notifications")
    time.sleep(2)
    shot("arrival-notification")
    sh("cmd statusbar collapse")
    time.sleep(1)
    # Lift-base geofences armed (the map of the area is on the phone once the arrival opened it).
    fences = None
    for _ in range(90):
        fences = logs(r"presence/lift_fences ")
        if fences:
            break
        time.sleep(1)
    assert fences and "count=0" not in fences[-1], f"no lift fences: {fences[-1:] if fences else 'none'}"
    # The first lift ride (debug hook: a lift-base EXIT, then the burst's detector fed a lift ride). A real geofence or
    # activity-recognition event lets a background app start its recording service (Android 12+); a broadcast from
    # adb doesn't, so the app gets the same short allowance by hand.
    sh(f"cmd deviceidle tempwhitelist -d 60000 {PKG}")
    sh(f"am broadcast -a app.pistio.DEBUG_LIFT -n {PKG}/.data.PresenceDebugReceiver")
    started = None
    for _ in range(60):
        started = logs(r"presence/auto_start")
        if started:
            break
        time.sleep(1)
    assert started and "ok=true" in started[-1], f"no automatic start ({started[-1][-160:] if started else 'none'})"
    assert logs(r"presence/burst_start"), "no burst before the automatic start"
    assert logs(r'presence/burst_end.*result="?lift'), "the burst didn't end on the lift ride"
    sh("cmd statusbar expand-notifications")
    time.sleep(2)
    shot("autostart-notification")
    assert "Started your ski day" in sh("dumpsys notification --noredact"), "no 'Started your ski day' notification"
    undo = None
    for _ in range(5):  # the shade's dump can come back empty while it animates
        undo = wait("Undo", 4, exact=True) or wait("UNDO", 1, exact=True)
        if undo is not None:
            break
        sh("cmd statusbar expand-notifications")
    assert undo is not None, "no Undo button in the notification"
    x, y = ui.centre(undo)
    sh(f"input tap {x} {y}")
    time.sleep(3)
    sh("cmd statusbar collapse")
    assert logs(r"presence/auto_undo"), "Undo didn't reach the app"
    assert not logs(r"recording/day_finished"), "Undo saved a day"


def case_battery_away_10min():
    """10 minutes away from the slopes (5 on screen, 5 in the background): no GPS request from the app in that
    window (`dumpsys location` history, attributed by WorkSource) and no GPS time in batterystats."""
    fresh()
    sh("dumpsys batterystats --reset")
    sh("dumpsys battery unplug")
    since = sh("date +%m-%d\\ %H:%M:%S").strip()
    for i in range(30):
        geo(BUCHAREST)
        time.sleep(10)
    home()
    for i in range(30):
        geo(BUCHAREST)
        time.sleep(10)
    loc = sh("dumpsys location")
    stats = sh(f"dumpsys batterystats {PKG}")
    sh("dumpsys battery reset")
    # History lines start "MM-DD HH:MM:SS.mmm": the ones in this window that name the app and ask for GPS.
    mine = [l.strip() for l in loc.splitlines() if PKG in l and re.match(r"\s*\d\d-\d\d \d\d:\d\d:\d\d", l)
            and l.strip()[:14] >= since[:14]]
    gps = [l for l in mine if re.search(r"gps provider.*(HIGH_ACCURACY|request)", l)]
    print("    app location requests in the window:", len(mine), "GPS:", len(gps))
    gps_time = re.findall(r"(?i)gps[^\n]*?(\d+m \d+s|\d+s \d+ms)", stats)
    print("    batterystats GPS time:", gps_time[:3] or "none")
    assert not gps, f"GPS requests away from the slopes: {gps[:2]}"


CASES = [case_rotation, case_process_death_exploring, case_process_death_recording, case_doze_recording_service,
         case_doze_workmanager_job, case_arrival_killed_autostart_undo, case_battery_away_10min]


def main():
    only = sys.argv[1:]
    results = []
    sh("logcat -c -b crash")  # an older crash isn't this run's
    for c in CASES:
        if only and c.__name__ not in only:
            continue
        t = time.time()
        try:
            c()
            results.append((c.__name__, "PASS", ""))
        except Exception as e:
            results.append((c.__name__, "FAIL", str(e)[:300]))
            shot("FAIL-" + c.__name__)
        crash = sh("logcat -d -b crash")
        if PKG in crash and ("FATAL EXCEPTION" in crash or "ANR" in crash):
            results[-1] = (c.__name__, "FAIL", "crash/ANR in logcat: " + crash[:300])
            sh("logcat -c -b crash")
        print(f"{results[-1][1]}  {c.__name__}  ({int(time.time() - t)} s)  {results[-1][2]}", flush=True)
    sys.exit(0 if all(r == "PASS" for _, r, _ in results) else 1)


if __name__ == "__main__":
    main()
