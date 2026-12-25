#!/usr/bin/env bash
# Contrato HTTP da API: o servidor só fala JSON sob /api (e /health, /ready e
# /metrics fora dela). Nada de HTML, redirect ou estático, mesmo quando o
# cliente pede HTML. Usa os mesmos serviços do CI.
set -euo pipefail

tmp="$(mktemp -d)"
base=http://127.0.0.1:18183
PORT=18183 /app/bin/bakery >"$tmp/api.log" 2>&1 &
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

# status CAMINHO [curl...] -> "código content-type error" da resposta
status() {
  local path="$1"; shift
  curl -sS -o "$tmp/body" -D "$tmp/headers" -w '%{http_code}' "$@" "$base$path" >"$tmp/code"
  printf '%s %s %s' "$(cat "$tmp/code")" \
    "$(tr -d '\r' <"$tmp/headers" | awk -F': ' 'tolower($1) == "content-type" {split($2, t, ";"); print t[1]}')" \
    "$(jq -r '.error // empty' "$tmp/body" 2>/dev/null)"
}
check() { # NOME ESPERADO OBTIDO
  if [[ "$2" != "$3" ]]; then echo "FALHA $1: esperado '$2', obtido '$3'" >&2; exit 1; fi
}

check "sem sessão: 401 JSON, sem redirect" "401 application/json unauthenticated" \
  "$(status /api/products -H 'Accept: text/html')"
check "a raiz não é uma tela" "404 application/json not-found" "$(status / -H 'Accept: text/html')"
check "estáticos não saem do servidor" "404 application/json not-found" "$(status /assets/app.js)"
check "telas antigas não existem" "404 application/json not-found" "$(status /login)"
check "prefixo /api sozinho" "404 application/json not-found" "$(status /api)"
check "login JSON" "200 application/json " \
  "$(status /api/session -c "$tmp/cookies" -H 'Content-Type: application/json' \
     --data '{"email":"admin@bakery.local","password":"padaria123"}')"
token="$(jq -r .csrf_token "$tmp/body")"
check "sessão devolve o token anti-CSRF" 64 "${#token}"
check "painel em JSON mesmo pedindo HTML" "200 application/json " \
  "$(status /api/dashboard -b "$tmp/cookies" -H 'Accept: text/html')"
jq -e 'has("indicators") and (has("page") | not)' "$tmp/body" >/dev/null
check "JSON malformado" "400 application/json invalid-json" \
  "$(status /api/products -b "$tmp/cookies" -H "X-CSRF-Token: $token" -H 'Content-Type: application/json' --data '{"price":')"
check "formulário urlencoded não é aceito" "400 application/json invalid-json" \
  "$(status /api/products -b "$tmp/cookies" -H "X-CSRF-Token: $token" --data 'name=x&category=Doces&price=1')"
check "CSV de vendas" "200 text/csv " "$(status /api/reports/sales.csv -b "$tmp/cookies")"
check "logout" "204  " "$(status /api/session -b "$tmp/cookies" -X DELETE -H "X-CSRF-Token: $token")"
echo "ok API separada: só JSON sob /api, sem telas, estáticos nem redirects"
