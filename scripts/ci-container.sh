#!/usr/bin/env bash
# Executado na imagem de testes, com PostgreSQL, Redis, Kafka e Mailpit na rede.
set -euo pipefail

smoke() {
  bash /app/scripts/smoke.sh /app/bin/padaria /app/bin/padaria-worker \
    /app/bin/ifood-sim /app/bin/padaria-tarefas
}

cache_http() {
  CACHE_HTTP_WEB=/app/bin/padaria python3 /app/scripts/cache-http-smoke.py
}

case "${1:-todos}" in
  todos)
    cat /app/testes-frontend.log
    /app/bin/unit-test
    /app/bin/cache-test
    /app/bin/venda-selection-test
    cache_http
    smoke
    bash /app/scripts/smoke-api.sh
    ;;
  cache-http) cache_http ;;
  smoke) smoke ;;
  *) echo "modo de teste inválido: $1" >&2; exit 2 ;;
esac
