#!/bin/bash
# Memory of the app through "look, pocket, look, pocket" while a day records.
APP=$1; T=/tmp/day.csv; python3 tools/memtest/track.py > $T
B=$(/usr/libexec/PlistBuddy -c 'Print CFBundleIdentifier' "$APP/Info.plist")
for mode in a b; do
  ID=$(xcrun simctl create "mem-$mode" "iPhone 17"); xcrun simctl boot $ID; xcrun simctl bootstatus $ID > /dev/null
  xcrun simctl install $ID "$APP"; xcrun simctl privacy $ID grant location-always $B
  xcrun simctl location $ID start --speed=8 --interval=1 45.5936,25.5560 45.5720,25.5700 45.5936,25.5560 45.5720,25.5700 45.5936,25.5560
  xcrun simctl launch $ID $B -devSignIn YES -replayTrack $T -replayFrom $((1766995200+14400)) -replayWallStart $(date +%s) -replaySpeed 1 -replayAutoStart YES
  P=$(pgrep -f "$ID/.*/Pistio.app/Pistio" | head -1)
  mem() { echo "MEM $mode $(date +%T) $1 $(footprint -p $P 2>/dev/null | grep -m1 -oE 'Footprint: [0-9]+ [KMG]B')"; }
  phase() { for i in $(seq 1 $2); do sleep 8; mem "$1"; done; }
  phase look0 5; xcrun simctl io $ID screenshot /tmp/$mode-look0.png
  for n in 1 2 3 4 5 6 7 8; do
    xcrun simctl launch $ID com.apple.Preferences >/dev/null; mem "left$n"; phase "pocket$n" 3
    xcrun simctl launch $ID $B >/dev/null; sleep 1; xcrun simctl io $ID screenshot /tmp/$mode-back$n.png; phase "look$n" 2
    xcrun simctl io $ID screenshot /tmp/$mode-look$n.png
  done
  echo "PID $P now $(pgrep -f "$ID/.*/Pistio.app/Pistio" | head -1)"
  xcrun simctl shutdown $ID; xcrun simctl delete $ID
done
# Small pictures through the log: the artifact host can't be reached from the cloud box.
for f in a-look0 a-back1 a-look1 a-look8; do sips -Z 700 -s format jpeg -s formatOptions 45 /tmp/$f.png --out /tmp/$f.jpg >/dev/null; echo "PIC $f $(base64 -i /tmp/$f.jpg | tr -d '\n')"; done
