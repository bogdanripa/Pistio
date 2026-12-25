#!/bin/bash
# Which languages a tour takes. Bogdan, 25 Dec 2026: "when you do a UI/UX test, choose a random language and do the
# test. dont let a new language add to the overall test time". So by default one language, picked at random from the
# app's texts (shared/strings/*.json), and a new language file joins the draw by itself.
#   LANGS unset or "random": one random language.  LANGS="all": every language.  LANGS="ro" / "en ro": those.
# Prints the languages, space-separated. On GitHub it also sets the step output `lang` (for the artifact's name).
cd "$(dirname "$0")/../.." || exit 2
all=$(ls shared/strings/*.json | xargs -n1 basename | sed 's/\.json$//' | tr '\n' ' ' | sed 's/ $//')
case "${LANGS:-random}" in
  random) picked=$(printf '%s\n' $all | awk 'BEGIN{srand()} {a[NR]=$0} END{srand(); print a[int(rand()*NR)+1]}') ;;
  all) picked=$all ;;
  *) picked=$LANGS ;;
esac
[ -n "${GITHUB_OUTPUT:-}" ] && echo "lang=${picked// /-}" >> "$GITHUB_OUTPUT"
echo "$picked"
