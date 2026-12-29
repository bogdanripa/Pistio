#!/bin/bash
# Memory of the app through "look, pocket, look, pocket" while a day records.
APP=$1; T=/tmp/day.csv; python3 tools/memtest/track.py > $T
B=$(/usr/libexec/PlistBuddy -c 'Print CFBundleIdentifier' "$APP/Info.plist")
for mode in keep freeze drop; do
  ID=$(xcrun simctl create "mem-$mode" "iPhone 17"); xcrun simctl boot $ID; xcrun simctl bootstatus $ID > /dev/null
  xcrun simctl install $ID "$APP"; xcrun simctl privacy $ID grant location-always $B
  xcrun simctl location $ID start --speed=8 --interval=1 45.5936,25.5560 45.5720,25.5700 45.5936,25.5560 45.5720,25.5700 45.5936,25.5560
  xcrun simctl launch $ID $B -devSignIn YES -replayTrack $T -replayFrom $((1766995200+14400)) -replayWallStart $(date +%s) -replaySpeed 1 -replayAutoStart YES -bgMap $mode
  P=$(pgrep -f "$ID/.*/Pistio.app/Pistio" | head -1)
  mem() { echo "$mode $(date +%T) $1 $(footprint -p $P 2>/dev/null | grep -m1 -i 'footprint:' | sed 's/.*phys_footprint//')"; }
  phase() { for i in $(seq 1 $2); do sleep 10; mem "$1"; done; }
  phase look1 5; vmmap --summary $P 2>/dev/null | sed -n '/REGION TYPE/,$p' | sort -k4 -h | head -60 > /tmp/$mode-look1.txt
  xcrun simctl io $ID screenshot /tmp/$mode-look1.png
  for n in 1 2 3; do
    xcrun simctl launch $ID com.apple.Preferences >/dev/null; for i in 1 2 3; do sleep 1; mem "left$n"; done
    phase "pocket$n" $([ $n = 1 ] && echo 24 || echo 8)
    footprint -p $P > /tmp/$mode-pocket$n.txt 2>&1
    xcrun simctl launch $ID $B >/dev/null; for i in 1 2 3; do sleep 1; mem "back$n"; done; phase "look$((n+1))" 1
    [ $n = 1 ] && xcrun simctl io $ID screenshot /tmp/$mode-back1.png
  done
  footprint -p $P > /tmp/$mode-end.txt 2>&1; head -45 /tmp/$mode-end.txt
  xcrun simctl shutdown $ID; xcrun simctl delete $ID
done
