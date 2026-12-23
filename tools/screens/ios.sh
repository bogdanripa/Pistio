#!/bin/bash
# The screen tour on iPhone: every tab, main sheet, dialog and empty state, on a small and a regular iPhone, in both
# languages, one page of pictures each. Every run writes to a new folder (or to OUT, which must be empty).
#   tools/screens/ios.sh                          # everything, into build/screens/ios-<time>
#   PHONES="iPhone SE (3rd generation)" LANGS=ro tools/screens/ios.sh
#   AT_ONCE=1 tools/screens/ios.sh                # all phones together: half the time, on a Mac with memory to spare
#   ONLY="05 09b" tools/screens/ios.sh            # some stops, by number
#   EARLY_BOOT=1                                  # the phones start while the app builds (GitHub; too much for a busy Mac)
# Exit code 1 when the tour found a cut text, uneven buttons or a missing screen. Look at the pages either way.
set -u
cd "$(dirname "$0")/../.." || exit 2
OUT=${OUT:-$PWD/build/screens/ios-$(date +%m%d-%H%M%S)}
DERIVED=${DERIVED:-$PWD/build/screens/derived}
LANGS=${LANGS:-en ro}
IFS=',' read -ra PHONE_LIST <<< "${PHONES:-iPhone SE (3rd generation),iPhone 17}"
mkdir -p "$OUT"
[ -z "$(ls -A "$OUT")" ] || { echo "$OUT isn't empty"; exit 2; }
TESTS=()
for o in ${ONLY:-}; do
  o=${o#test}
  names=$(grep -oE "func test$o[A-Za-z0-9_]*" PistioUITests/ScreenTourUITests.swift | sed 's/func //')
  [ -n "$names" ] || { echo "No stop $o in the tour"; exit 2; }
  for n in $names; do TESTS+=("-only-testing:PistioUITests/ScreenTourUITests/$n"); done
done
[ ${#TESTS[@]} -gt 0 ] || TESTS=("-only-testing:PistioUITests/ScreenTourUITests")
slug() { echo "$(echo "$1" | sed 's/ (.*//; s/ /-/g')-$2"; } # phone, language
turn_on() { # phone, language: a new phone, its id in a file
  local id
  id=$(xcrun simctl create "tour-$(slug "$1" "$2")" "$1") || return 2
  echo "$id" > "$OUT/$(slug "$1" "$2").id"
  xcrun simctl boot "$id"
}
if [ -n "${EARLY_BOOT:-}" ]; then
  for phone in "${PHONE_LIST[@]}"; do for lang in $LANGS; do turn_on "$phone" "$lang"; done; done
fi
if [ -z "${SKIP_BUILD:-}" ]; then
  xcodebuild build-for-testing -project Pistio.xcodeproj -scheme Pistio -configuration Debug -derivedDataPath "$DERIVED" \
    -destination 'generic/platform=iOS Simulator' ARCHS=arm64 ONLY_ACTIVE_ARCH=NO CODE_SIGNING_ALLOWED=NO \
    COMPILER_INDEX_STORE_ENABLE=NO > "$OUT/build.log" 2>&1 || { grep -E "error:|e: " "$OUT/build.log" | sort -u | head -40; exit 2; }
fi
RUN=$(find "$DERIVED/Build/Products" -name "*.xctestrun" | head -1)
echo "$(date +%T) built"
one() { # phone, language
  local slug id rc
  slug=$(slug "$1" "$2")
  [ -f "$OUT/$slug.id" ] || turn_on "$1" "$2" || return 2
  id=$(cat "$OUT/$slug.id")
  xcrun simctl bootstatus "$id" > /dev/null
  echo "$(date +%T) $slug is on"
  # The regular iPhone in Romanian is in dark mode: both looks are in every tour, at no extra time.
  if [ "$1 $2" = "${DARK:-iPhone 17 ro}" ]; then xcrun simctl ui "$id" appearance dark; fi
  TEST_RUNNER_TOUR_LANG=$2 TEST_RUNNER_TOUR_SHOTS="$OUT/$slug" xcodebuild test-without-building -xctestrun "$RUN" \
    -destination "id=$id" "${TESTS[@]}" -collect-test-diagnostics never -resultBundlePath "$OUT/$slug.xcresult" > "$OUT/$slug.log" 2>&1
  rc=$?
  echo "$(date +%T) $slug toured"
  xcrun simctl delete "$id"
  rm "$OUT/$slug.id"
  python3 tools/screens/sheet.py "$OUT/$slug" "$OUT/$slug.jpg"
  grep -E "error: -\[|Test Case .* (passed|failed) \(|Executed [0-9]+ tests" "$OUT/$slug.log" | sed 's/.*error: -/- /' | sort -u > "$OUT/$slug.txt"
  return $rc
}
rc=0
pids=()
finish() { for p in ${pids[@]+"${pids[@]}"}; do wait "$p" || rc=1; done; pids=(); }
for phone in "${PHONE_LIST[@]}"; do
  for lang in $LANGS; do one "$phone" "$lang" & pids+=($!); done
  [ -n "${AT_ONCE:-}" ] || finish
done
finish
cat "$OUT"/*.txt
exit $rc
