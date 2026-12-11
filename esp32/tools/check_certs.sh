#!/usr/bin/env bash
# Checks that the certificate chains the servers present today end in a root of src/certs.h, the
# roots the recorder trusts. Run in CI on every firmware change and weekly; a failure means a
# server has changed its CA: add the new root to tools/make_certs.py and build a new firmware.
set -uo pipefail
cd "$(dirname "$0")/.."
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT

python3 - "$work" <<'PY'
import re, sys
s = open("src/certs.h", encoding="utf-8").read()
for name in ("GOOGLE_ROOTS", "MET_ROOTS"):
    body = re.search(name + r'\[\] PROGMEM = R"PEM\((.*?)\)PEM"', s, re.S).group(1)
    open(sys.argv[1] + "/" + name + ".pem", "w").write(body)
PY

fail=0
check() {  # host roots [openssl s_client options]
  local host=$1 roots=$2
  shift 2
  local raw="$work/raw.txt"
  openssl s_client -connect "$host:443" -servername "$host" -showcerts "$@" </dev/null >"$raw" 2>/dev/null
  rm -f "$work"/c*.pem
  awk -v dir="$work" '/-----BEGIN CERTIFICATE-----/{n++; f=sprintf("%s/c%02d.pem", dir, n)} f{print > f} /-----END CERTIFICATE-----/{f=""}' "$raw"
  if [ ! -f "$work/c01.pem" ]; then
    echo "VIRHE $host $*: ketjua ei saatu"
    fail=1
    return
  fi
  : >"$work/inter.pem"
  for c in "$work"/c*.pem; do
    [ "$c" = "$work/c01.pem" ] || cat "$c" >>"$work/inter.pem"
  done
  echo "== $host $*"
  echo "   palvelin: $(openssl x509 -in "$work/c01.pem" -noout -subject -enddate | tr '\n' ' ')"
  for c in "$work"/c*.pem; do
    [ "$c" = "$work/c01.pem" ] || echo "   ketjussa: $(openssl x509 -in "$c" -noout -subject -issuer | tr '\n' ' ')"
  done
  local args=(-CAfile "$work/$roots.pem")
  [ -s "$work/inter.pem" ] && args+=(-untrusted "$work/inter.pem")
  if out=$(openssl verify "${args[@]}" "$work/c01.pem" 2>&1); then
    echo "   ok: päättyy juureen joukosta $roots"
  else
    echo "   VIRHE: ei päädy juureen joukosta $roots: $out"
    fail=1
  fi
}

# The recorder speaks TLS 1.2 (mbedTLS); Google serves an ECDSA or an RSA chain depending on the cipher
for host in script.google.com script.googleusercontent.com; do
  check "$host" GOOGLE_ROOTS -tls1_2 -cipher ECDHE-ECDSA-AES128-GCM-SHA256
  check "$host" GOOGLE_ROOTS -tls1_2 -cipher ECDHE-RSA-AES128-GCM-SHA256
done
check api.met.no MET_ROOTS -tls1_2
exit $fail
