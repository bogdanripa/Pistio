#!/bin/bash
# Which languages a tour takes. Bogdan, 25 Dec 2026: "when you do a UI/UX test, choose a random language and do the
# test. dont let a new language add to the overall test time". So by default one language, picked at random from the
# app's texts (shared/strings/*.json), and a new language file joins the draw by itself.
#   LANGS unset or "random": one random language.  LANGS="all": every language.  LANGS="ro" / "en ro": those.
# Prints the languages, space-separated; exits 2 on a language the app doesn't have. On GitHub it also sets the step
# output `lang` (draw once per run and hand it to every job, so both platforms show the same language).
cd "$(dirname "$0")/../.." || exit 2
all=($(ls shared/strings/*.json | xargs -n1 basename | sed 's/\.json$//'))
case "${LANGS:-random}" in
  random) picked=${all[RANDOM % ${#all[@]}]} ;;
  all) picked=${all[*]} ;;
  *) picked=$LANGS
     for l in $picked; do
       [[ " ${all[*]} " == *" $l "* ]] || { echo "No language '$l' in shared/strings (have: ${all[*]})" >&2; exit 2; }
     done ;;
esac
[ -n "${GITHUB_OUTPUT:-}" ] && echo "lang=$picked" >> "$GITHUB_OUTPUT"
echo "$picked"
