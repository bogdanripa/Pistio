#!/bin/bash
# The screen tour on iPhone: every tab, main sheet, dialog and empty state, on a small and a regular iPhone, in both
# languages, one page of pictures each. Every run writes to a new folder (or to OUT, which must be empty).
#   tools/screens/ios.sh                          # everything, into build/screens/ios-<time>
#   PHONES="iPhone SE (3rd generation)" LANGS=ro tools/screens/ios.sh
#   AT_ONCE=1 tools/screens/ios.sh                # all phones together: half the time, on a Mac with memory to spare
#   ONLY=test05_friends tools/screens/ios.sh      # one stop
# Exit code 1 when the tour found a cut text, uneven buttons or a missing screen. Look at the pages either way.
set -u
cd "$(dirname "$0")/../.." || exit 2
OUT=${OUT:-$PWD/build/screens/ios-$(date +%m%d-%H%M%S)}
DERIVED=${DERIVED:-$PWD/build/screens/derived}
LANGS=${LANGS:-en ro}
IFS=',' read -ra PHONE_LIST <<< "${PHONES:-iPhone SE (3rd generation),iPhone 17}"
mkdir -p "$OUT"
[ -z "$(ls -A "$OUT")" ] || { echo "$OUT isn't empty"; exit 2; }
if [ -z "${SKIP_BUILD:-}" ]; then
  xcodebuild build-for-testing -project Pistio.xcodeproj -scheme Pistio -configuration Debug -derivedDataPath "$DERIVED" \
    -destination 'generic/platform=iOS Simulator' ARCHS=arm64 ONLY_ACTIVE_ARCH=NO CODE_SIGNING_ALLOWED=NO \
    COMPILER_INDEX_STORE_ENABLE=NO > "$OUT/build.log" 2>&1 || { grep -E "error:|e: " "$OUT/build.log" | sort -u | head -40; exit 2; }
fi
RUN=$(find "$DERIVED/Build/Products" -name "*.xctestrun" | head -1)
one() { # phone, language
  local slug id rc
  slug=$(echo "$1" | sed 's/ (.*//; s/ /-/g')-$2
  id=$(xcrun simctl create "tour-$slug" "$1") || return 2
  xcrun simctl boot "$id"
  xcrun simctl bootstatus "$id" > /dev/null
  # The regular iPhone in Romanian is in dark mode: both looks are in every tour, at no extra time.
  if [ "$1 $2" = "${DARK:-iPhone 17 ro}" ]; then xcrun simctl ui "$id" appearance dark; fi
  TEST_RUNNER_TOUR_LANG=$2 TEST_RUNNER_TOUR_SHOTS="$OUT/$slug" xcodebuild test-without-building -xctestrun "$RUN" \
    -destination "id=$id" -only-testing:"PistioUITests/ScreenTourUITests${ONLY:+/$ONLY}" -resultBundlePath "$OUT/$slug.xcresult" > "$OUT/$slug.log" 2>&1
  rc=$?
  xcrun simctl delete "$id"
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
