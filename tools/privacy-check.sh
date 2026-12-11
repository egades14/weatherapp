#!/usr/bin/env bash
# Privacy check for every commit and every CI run. Fails if tracked (staged) files contain
#  1. latitude-like numbers in Finland (59-70 °N with at least two decimals). Not checked: tests
#     (they use only public reference places), vector graphics and lines marked "privacy:allow"
#     (public reference data such as FMI station positions). Or
#  2. private words: names and places kept outside the repository, in the PRIVATE_PATTERNS
#     environment variable (GitHub secret in CI) or in ~/.config/lounassaa/private-patterns.
# Only file:line is printed, never the matched text, because CI logs of a public repo are public.
set -u
cd "$(git rev-parse --show-toplevel)"
fail=0

coords=$(git grep --cached -n -I -E '(^|[^0-9.,])(59|6[0-9]|70)[.,][0-9]{2,}' -- . \
    ':!app/src/test/**' ':!esp32/test/**' ':!web/test/**' ':!tools/privacy-check.sh' ':!*.svg' \
    ':!app/src/main/res/drawable/**' \
  | grep -v 'privacy:allow' \
  | grep -v -E '(59|6[0-9]|70)[.,][0-9]{2} ?€' \
  | cut -d: -f1,2)
if [ -n "$coords" ]; then
  echo "Koordinaatin näköisiä lukuja (tarkista, poista tai merkitse julkinen vertailutieto privacy:allow):"
  echo "$coords"
  fail=1
fi

pat="${PRIVATE_PATTERNS:-}"
if [ -z "$pat" ] && [ -f "$HOME/.config/lounassaa/private-patterns" ]; then
  pat=$(tr -d '\n' < "$HOME/.config/lounassaa/private-patterns")
fi
if [ -z "$pat" ]; then
  if [ -n "${CI:-}" ]; then
    echo "PRIVATE_PATTERNS-salaisuus puuttuu: yksityisiä sanoja ei voitu tarkistaa."
    fail=1
  else
    echo "Huom: yksityisiä sanoja ei tarkistettu (ei PRIVATE_PATTERNS-muuttujaa eikä ~/.config/lounassaa/private-patterns)."
  fi
else
  words=$(git grep --cached -n -I -i -E "$pat" -- . | cut -d: -f1,2)
  if [ -n "$words" ]; then
    echo "Yksityisiä sanoja tai paikkoja (sisältöä ei näytetä):"
    echo "$words"
    fail=1
  fi
fi

[ $fail -eq 0 ] && echo "Yksityisyystarkistus: ok"
exit $fail
