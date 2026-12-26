#!/bin/bash
# The screen tour on Android, on the running emulator: every tab, main sheet, dialog and empty state, on a small and a
# regular phone (the emulator's screen is resized), in one language picked at random (tools/screens/langs.sh; LANGS=all for every
# one), one page of pictures each.
#   tools/screens/android.sh                       # everything, into build/screens/android-<time>
#   PHONES=small LANGS=ro tools/screens/android.sh
#   LOOK=dark tools/screens/android.sh             # dark mode (light or dark is picked at random: look.sh)
#   ONLY="05 09b" tools/screens/android.sh         # some stops, by number: tools/screens/touched.py picks them
# Exit code 1 when the tour found a cut text, uneven buttons or a missing screen. Look at the pages either way.
set -u
cd "$(dirname "$0")/../.." || exit 2
export ADB=${ADB:-$(command -v adb || echo ~/Library/Android/sdk/platform-tools/adb)}
OUT=${OUT:-$PWD/build/screens/android-$(date +%m%d-%H%M%S)}
mkdir -p "$OUT"
TESTS=
[ "${ONLY:-}" != all ] || ONLY=
for o in ${ONLY:-}; do
  o=${o#t}
  # 05 is t05_friends, not t05b_shakeLargestText.
  names=$(grep -oE "fun t[0-9][A-Za-z0-9_]*" androidApp/src/androidTest/kotlin/app/pistio/android/ScreenTourTest.kt | sed 's/fun //' | grep -E "^t$o(_|$)")
  [ -n "$names" ] || { echo "No stop $o in the tour"; exit 2; }
  for n in $names; do TESTS+="${TESTS:+,app.pistio.android.}ScreenTourTest#$n"; done
done
LANGS=$(LANGS=${LANGS:-} tools/screens/langs.sh) || exit 2
LOOK=$(LOOK=${LOOK:-} tools/screens/look.sh) || exit 2
echo "Languages: $LANGS, $LOOK mode"
$ADB shell cmd uimode night "$([ "$LOOK" = dark ] && echo yes || echo no)"
rc=0
for phone in ${PHONES:-small regular}; do
  case $phone in
    small) $ADB shell wm size 720x1280; $ADB shell wm density 320 ;;   # 360 x 640 dp
    *) $ADB shell wm size 1080x2400; $ADB shell wm density 420 ;;      # 411 x 914 dp
  esac
  for lang in $LANGS; do
    slug=$phone-$lang-$LOOK
    SHOTS="$OUT/$slug" GRADLE_EXTRA="-Pandroid.testInstrumentationRunnerArguments.tourLang=$lang" \
      androidApp/uitest/run_android_tests.sh "${TESTS:-ScreenTourTest}" > "$OUT/$slug.log" 2>&1 || rc=1
    # The app's own lines, for a screen that didn't come (a map that didn't load).
    grep -aiE "pistio|AndroidRuntime" androidApp/build/outputs/uitest-logcat.txt > "$OUT/$slug.logcat.txt" 2>/dev/null
    python3 tools/screens/sheet.py "$OUT/$slug" "$OUT/$slug.jpg"
    grep -E "AssertionError: |Tests [0-9]+/|error: |e: |What went wrong" "$OUT/$slug.log" | sed 's/.*AssertionError: /- /' | sort -u > "$OUT/$slug.txt"
    cat "$OUT/$slug.txt"
    # adb waits forever for a phone that's gone: stop here, so the pictures taken so far are kept.
    [ "$($ADB get-state 2>/dev/null)" = device ] || { echo "The phone went away during $slug"; exit 1; }
  done
done
$ADB shell wm size reset
$ADB shell wm density reset
$ADB shell cmd uimode night no
exit $rc
