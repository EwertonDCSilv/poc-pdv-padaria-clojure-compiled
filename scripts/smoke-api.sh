#!/usr/bin/env bash
# Exercita o contrato HTTP da imagem API, usando os mesmos serviços do CI.
set -euo pipefail

tmp="$(mktemp -d)"
base=http://127.0.0.1:18183
PADARIA_API_ONLY=true PORT=18183 /app/bin/padaria >"$tmp/api.log" 2>&1 &
api=$!
limpar() {
  local status=$?
  if ((status)); then cat "$tmp/api.log" >&2; fi
  kill -TERM "$api" 2>/dev/null || true
  wait "$api" 2>/dev/null || true
  rm -rf "$tmp"
}
trap limpar EXIT
for _ in {1..100}; do
  if curl -fsS "$base/ready" >/dev/null 2>&1; then break; fi
  sleep .1
done

curl -fsSL "$base/api/produtos" | jq -e '.pagina == "login"' >/dev/null
test "$(curl -sS -o "$tmp/erro" -w '%{http_code}' "$base/assets/app.js")" = 404
jq -e '.pagina == "nao-encontrado"' "$tmp/erro" >/dev/null
test "$(curl -sS -o /dev/null -w '%{http_code}' -c "$tmp/cookies" \
  -H 'Content-Type: application/json' \
  --data '{"email":"admin@padaria.local","senha":"padaria123","proximo":"/painel"}' \
  "$base/api/login")" = 303
curl -fsS -b "$tmp/cookies" -H 'Accept: text/html' "$base/api/painel" |
  jq -e '.pagina == "painel" and .usuario.papel == "admin"' >/dev/null
test "$(curl -sS -o "$tmp/erro" -w '%{http_code}' -b "$tmp/cookies" \
  -H 'Content-Type: application/json' --data '{"preco":' "$base/api/produtos")" = 400
jq -e '.pagina == "requisicao-invalida"' "$tmp/erro" >/dev/null
curl -fsS -b "$tmp/cookies" -D "$tmp/headers" -o "$tmp/vendas.csv" "$base/api/relatorios/vendas.csv"
grep -qi '^content-type: text/csv' "$tmp/headers"
echo "ok API separada: login JSON, cookie, painel, 400, assets ausentes e CSV"
