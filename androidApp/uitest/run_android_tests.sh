#!/bin/bash
# Instrumented UI tests on the running emulator (or a USB phone), then screenshots and a crash check.
#   androidApp/uitest/run_android_tests.sh                       # all tests
#   androidApp/uitest/run_android_tests.sh SkiExploreTest        # one class
#   TOUR_LANG=ro androidApp/uitest/run_android_tests.sh LongNamesTest   # in this language, not one picked at random
#   SHOTS=docs/review/build30 androidApp/uitest/run_android_tests.sh
# Needs network (ski area maps come from the Pistio server). Exit code: gradle's, or 3 on a crash/ANR in logcat.
set -u
cd "$(dirname "$0")/../.."
ADB=${ADB:-~/Library/Android/sdk/platform-tools/adb}
SHOTS=${SHOTS:-androidApp/build/outputs/uitest-shots}
ARGS=()
[ $# -gt 0 ] && ARGS=(-Pandroid.testInstrumentationRunnerArguments.class=app.pistio.android.$1)
# One language for the whole run, drawn here: every test starts in a process of its own and would draw another.
if [[ "${GRADLE_EXTRA:-}" != *tourLang=* ]]; then
  lang=$(LANGS=${TOUR_LANG:-} tools/screens/langs.sh) || exit 2
  echo "Language: $lang (the same again: TOUR_LANG=$lang)"
  ARGS+=("-Pandroid.testInstrumentationRunnerArguments.tourLang=$lang")
fi
$ADB shell settings put global window_animation_scale 0
$ADB shell settings put global transition_animation_scale 0
$ADB shell settings put global animator_duration_scale 0
$ADB shell svc power stayon true
$ADB shell rm -rf /data/local/tmp/pistio-shots
$ADB logcat -c
# Kept as it goes: when the emulator itself dies there's nobody left to ask.
mkdir -p "$SHOTS"
$ADB logcat > "$SHOTS/logcat-live.txt" 2>/dev/null &
LIVE=$!
# The pictures too, every half minute: a phone that dies takes its own with it.
( while sleep 30; do $ADB pull /data/local/tmp/pistio-shots/. "$SHOTS"; done ) > /dev/null 2>&1 &
PULL=$!
# No device any more: adb waits for one forever.
limit() { local s=$1; shift; "$@" & local p=$!; ( sleep "$s"; kill $p 2>/dev/null ) > /dev/null 2>&1 & local w=$!; wait $p; local r=$?; kill $w 2>/dev/null; return $r; }
./gradlew :androidApp:${TEST_TASK:-connectedDebugAndroidTest} ${GRADLE_EXTRA:-} ${ARGS[@]+"${ARGS[@]}"}
rc=$?
kill $LIVE $PULL 2>/dev/null
limit 120 $ADB pull /data/local/tmp/pistio-shots/. "$SHOTS" >/dev/null 2>&1
limit 60 $ADB logcat -d > androidApp/build/outputs/uitest-logcat.txt
if grep -E "FATAL EXCEPTION|ANR in app.pistio" -A6 androidApp/build/outputs/uitest-logcat.txt | grep -B2 -A6 "app.pistio.android"; then
  echo "CRASH or ANR from app.pistio.android (androidApp/build/outputs/uitest-logcat.txt)"; [ $rc -eq 0 ] && rc=3
fi
exit $rc
