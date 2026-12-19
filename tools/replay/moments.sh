#!/bin/sh
# The review set: key moments of a recorded day, on one platform. Usage: moments.sh ios|android [fixture]
# Moments are fixture times of Bogdan's 2026-12-18 Campiglio day ("day15"); for another day, pass your own --at times
# to replay.sh. PISTIO_SIM / PISTIO_EMU pick the devices (see README.md).
set -e
P=${1:?ios or android}
F=${2:-day15}
R="$(dirname "$0")/replay.sh"

"$R" "$P" --fixture "$F" --at 09:25:10 --lead 45 --no-start --shot 01-morning
"$R" "$P" --fixture "$F" --at 10:34:20 --lead 120 --shot 02-lift-queue
"$R" "$P" --fixture "$F" --at 10:39:00 --shot 03-gondola
"$R" "$P" --fixture "$F" --at 10:40:30 --lead 150 --thin 10:36:30-10:44:10/75 --shot 04-gondola-sparse
"$R" "$P" --fixture "$F" --at 09:49:00 --shot 05-chair --shot 06-lift-top@09:52:40
"$R" "$P" --fixture "$F" --at 09:56:30 --shot 07-run-slow --shot 08-run-end@10:01:10
"$R" "$P" --fixture "$F" --at 12:21:00 --shot 09-run-fast
"$R" "$P" --fixture "$F" --at 12:52:00 --lead 300 --shot 10-lunch-break
"$R" "$P" --fixture "$F" --at 12:21:30 --offline --shot 11-offline
