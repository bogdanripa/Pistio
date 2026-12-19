#!/bin/sh
# Replays a recorded ski day into the iOS simulator / Android emulator as live GPS. See README.md.
exec python3 "$(dirname "$0")/replay.py" "$@"
