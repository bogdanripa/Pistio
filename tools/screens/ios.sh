#!/bin/bash
# The screen tour on iPhone: every tab, main sheet, dialog and empty state, on a small and a regular iPhone, in
# one language picked at random (tools/screens/langs.sh; LANGS=all for every one, one walk per phone), one page of pictures each. Every run writes to a new folder (or to OUT, which must be empty).
#   tools/screens/ios.sh                          # everything, into build/screens/ios-<time>
#   PHONES="iPhone SE (3rd generation)" LANGS=ro tools/screens/ios.sh
#   AT_ONCE=1 tools/screens/ios.sh                # both phones together: half the time, on a Mac with memory to spare
#   LOOK=dark tools/screens/ios.sh                # dark mode (light or dark is picked at random: look.sh)
#   ONLY="05 09b" tools/screens/ios.sh            # some stops, by number: tools/screens/touched.py picks them
#   PART=1 tools/screens/ios.sh                   # the first half of the stops; PART=2 the rest (two machines per phone)
# Exit code 1 when the tour found a cut text, uneven buttons or a missing screen. Look at the pages either way.
set -u
cd "$(dirname "$0")/../.." || exit 2
OUT=${OUT:-$PWD/build/screens/ios-$(date +%m%d-%H%M%S)}
DERIVED=${DERIVED:-$PWD/build/screens/derived}
LANGS=$(LANGS=${LANGS:-} tools/screens/langs.sh) || exit 2
LOOK=$(LOOK=${LOOK:-} tools/screens/look.sh) || exit 2
echo "Languages: $LANGS, $LOOK mode"
IFS=',' read -ra PHONE_LIST <<< "${PHONES:-iPhone SE (3rd generation),iPhone 17}"
mkdir -p "$OUT"
[ -z "$(ls -A "$OUT")" ] || { echo "$OUT isn't empty"; exit 2; }
TESTS=()
[ "${ONLY:-}" != all ] || ONLY=
for o in ${ONLY:-}; do
  o=${o#test}
  # 05 is test05_friends, not test05b_shake_largest_text.
  names=$(grep -oE "func test[A-Za-z0-9_]+" PistioUITests/ScreenTourUITests.swift | sed 's/func //' | grep -E "^test$o(_|$)")
  [ -n "$names" ] || { echo "No stop $o in the tour"; exit 2; }
  for n in $names; do TESTS+=("-only-testing:PistioUITests/ScreenTourUITests/$n"); done
done
if [ -n "${PART:-}" ] && [ ${#TESTS[@]} -eq 0 ]; then
  # About as long each. A stop goes to one of them by its name, so a new one is never left out.
  for n in $(grep -oE "func test[A-Za-z0-9_]+" PistioUITests/ScreenTourUITests.swift | sed 's/func //'); do
    if [[ $n < test09b ]]; then half=1; else half=2; fi
    if [ "$half" = "$PART" ]; then TESTS+=("-only-testing:PistioUITests/ScreenTourUITests/$n"); fi
  done
fi
[ ${#TESTS[@]} -gt 0 ] || TESTS=("-only-testing:PistioUITests/ScreenTourUITests")
if [ -z "${SKIP_BUILD:-}" ]; then
  xcodebuild build-for-testing -project Pistio.xcodeproj -scheme Pistio -configuration Debug -derivedDataPath "$DERIVED" \
    -destination 'generic/platform=iOS Simulator' ARCHS=arm64 ONLY_ACTIVE_ARCH=NO CODE_SIGNING_ALLOWED=NO \
    COMPILER_INDEX_STORE_ENABLE=NO > "$OUT/build.log" 2>&1 || { grep -E "error:|e: |Undefined symbol|referenced from|duplicate symbol" "$OUT/build.log" | sort -u | head -40; exit 2; }
fi
RUN=$(find "$DERIVED/Build/Products" -name "*.xctestrun" | head -1)
echo "$(date +%T) built"
# The tour's log silent for 40 seconds: the app may be stuck. What its main thread does then goes in <phone>-hang-N.log
# (three at most), and its beginning is printed.
watch_hang() { # phone, simulator
  local n=0 log="$OUT/$1.log" pid file
  while [ $n -lt 3 ]; do
    sleep 10
    [ -f "$log" ] && [ $(($(date +%s) - $(stat -f %m "$log"))) -ge 40 ] || continue
    pid=$(pgrep -f "$2/.*/Pistio.app/Pistio" | head -1)
    [ -n "$pid" ] || continue
    n=$((n + 1)); file="$OUT/$1-hang-$n.log"
    ps -o %cpu=,time= -p "$pid" > "$file.cpu"
    sample "$pid" 4 -mayDie -file "$file" > /dev/null 2>&1
    echo "$(date +%T) $1: silent for 40 s at: $(grep -E '^ +t = ' "$log" | tail -1 | cut -c1-160)"
    echo "cpu and time: $(cat "$file.cpu")"; rm -f "$file.cpu"
    head -150 "$file" | cut -c1-260
    sleep 60
  done
}
one() { # phone
  local phone id rc lang watcher
  phone=$(echo "$1" | sed 's/ (.*//; s/ /-/g')-$LOOK
  id=$(xcrun simctl create "tour-$phone" "$1") || return 2
  xcrun simctl boot "$id" # not while the app builds: on GitHub's Macs that made the build three times as long
  xcrun simctl bootstatus "$id" > /dev/null
  xcrun simctl ui "$id" appearance "$LOOK"
  echo "$(date +%T) $phone is on"
  watch_hang "$phone" "$id" & watcher=$!
  TEST_RUNNER_TOUR_LANG=${LANGS// /,} TEST_RUNNER_TOUR_SHOTS="$OUT/$phone" \
    xcodebuild test-without-building -xctestrun "$RUN" -destination "id=$id" "${TESTS[@]}" -collect-test-diagnostics never \
    -resultBundlePath "$OUT/$phone.xcresult" > "$OUT/$phone.log" 2>&1
  rc=$?
  kill "$watcher" 2> /dev/null
  echo "$(date +%T) $phone toured"
  xcrun simctl delete "$id"
  for lang in $LANGS; do python3 tools/screens/sheet.py "$OUT/$phone-$lang" "$OUT/$phone-$lang.jpg"; done
  grep -E "error: -\[|Test Case .* (passed|failed) \(|Executed [0-9]+ tests" "$OUT/$phone.log" | sed 's/.*error: -/- /' | sort -u > "$OUT/$phone.txt"
  # No test even started: why is only in xcodebuild's own words.
  [ -s "$OUT/$phone.txt" ] || { echo "$phone: no test ran"; tail -40 "$OUT/$phone.log"; }
  # Some of the tour's stops: where the failed ones stood, step by step (GitHub shows only what's printed here).
  [ "$rc" = 0 ] || [ -z "${ONLY:-}" ] || awk '/^ +t = /' "$OUT/$phone.log" | cut -c1-200 | tail -150
  return $rc
}
rc=0
pids=()
finish() { for p in ${pids[@]+"${pids[@]}"}; do wait "$p" || rc=1; done; pids=(); }
for phone in "${PHONE_LIST[@]}"; do
  one "$phone" & pids+=($!)
  [ -n "${AT_ONCE:-}" ] || finish
done
finish
cat "$OUT"/*.txt
exit $rc
