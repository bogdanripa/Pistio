#!/bin/bash
# Light or dark for a tour (the app follows the phone). Like the language (langs.sh): one, picked at random, so dark mode
# doesn't make a tour longer. LOOK=light or LOOK=dark: that one. Exits 2 on anything else.
# On GitHub it also sets the step output `look` (drawn once per run, so every phone shows the same).
case "${LOOK:-random}" in
  random) looks=(light dark); picked=${looks[RANDOM % 2]} ;;
  light|dark) picked=$LOOK ;;
  *) echo "LOOK is light, dark or random, not '$LOOK'" >&2; exit 2 ;;
esac
[ -n "${GITHUB_OUTPUT:-}" ] && echo "look=$picked" >> "$GITHUB_OUTPUT"
echo "$picked"
