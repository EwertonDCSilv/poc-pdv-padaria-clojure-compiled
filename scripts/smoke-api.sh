#!/usr/bin/env bash
# Exercita o contrato HTTP da imagem API, usando os mesmos serviços do CI.
set -euo pipefail

tmp="$(mktemp -d)"
base=http://127.0.0.1:18183
BAKERY_API_ONLY=true PORT=18183 /app/bin/bakery >"$tmp/api.log" 2>&1 &
api=$!
cleanup() {
  local status=$?
  if ((status)); then cat "$tmp/api.log" >&2; fi
  kill -TERM "$api" 2>/dev/null || true
  wait "$api" 2>/dev/null || true
  rm -rf "$tmp"
}
trap cleanup EXIT
for _ in {1..100}; do
  if curl -fsS "$base/ready" >/dev/null 2>&1; then break; fi
  sleep .1
done

curl -fsSL "$base/api/products" | jq -e '.page == "login"' >/dev/null
test "$(curl -sS -o "$tmp/error" -w '%{http_code}' "$base/assets/app.js")" = 404
jq -e '.page == "not-found"' "$tmp/error" >/dev/null
test "$(curl -sS -o /dev/null -w '%{http_code}' -c "$tmp/cookies" \
  -H 'Content-Type: application/json' \
  --data '{"email":"admin@bakery.local","password":"padaria123","next":"/dashboard"}' \
  "$base/api/login")" = 303
curl -fsS -b "$tmp/cookies" -H 'Accept: text/html' "$base/api/dashboard" |
  jq -e '.page == "dashboard" and .user.role == "admin"' >/dev/null
test "$(curl -sS -o "$tmp/error" -w '%{http_code}' -b "$tmp/cookies" \
  -H 'Content-Type: application/json' --data '{"price":' "$base/api/products")" = 400
jq -e '.page == "invalid-request"' "$tmp/error" >/dev/null
curl -fsS -b "$tmp/cookies" -D "$tmp/headers" -o "$tmp/sales.csv" "$base/api/reports/sales.csv"
grep -qi '^content-type: text/csv' "$tmp/headers"
echo "ok API separada: login JSON, cookie, painel, 400, assets ausentes e CSV"
