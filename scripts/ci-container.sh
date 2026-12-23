#!/usr/bin/env bash
# Executado na imagem de testes, com PostgreSQL, Redis, Kafka e Mailpit na rede.
set -euo pipefail

smoke() {
  bash /app/scripts/smoke.sh /app/bin/bakery /app/bin/bakery-worker \
    /app/bin/ifood-sim /app/bin/bakery-jobs
}

cache_http() {
  CACHE_HTTP_WEB=/app/bin/bakery python3 /app/scripts/cache-http-smoke.py
}

case "${1:-all}" in
  all)
    cat /app/tests-frontend.log
    /app/bin/unit-test
    /app/bin/e2e-test
    cache_http
    smoke
    bash /app/scripts/smoke-api.sh
    ;;
  cache-http) cache_http ;;
  smoke) smoke ;;
  *) echo "modo de teste inválido: $1" >&2; exit 2 ;;
esac
