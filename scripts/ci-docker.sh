#!/usr/bin/env bash
# Orquestra o CI. Os testes e seus clientes rodam em containers da rede Compose.
set -euo pipefail

raiz="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$raiz"
modo="${1:-todos}"
export COMPOSE_FILE="$raiz/docker-compose.yml"
export COMPOSE_PROJECT_NAME="padaria-ci-$$"
# Portas vazias: o Docker escolhe portas efêmeras em 127.0.0.1, sem conflitar
# com a stack de desenvolvimento nem com outro CI em paralelo.
export REDIS_PORTA= PG_PORTA= KAFKA_PORTA= SMTP_PORTA= MAILPIT_PORTA= GRAFANA_PORTA=
perfis=(--profile ci)
if [[ "$modo" == obs ]]; then
  export PADARIA_OTLP_URL=http://otel-lgtm:4318/v1/traces
  export PADARIA_TEMPO_URL=http://otel-lgtm:3200
  perfis+=(--profile obs)
fi

limpar() {
  if [[ "$?" -ne 0 && "$modo" == obs ]]; then
    docker compose "${perfis[@]}" logs --no-color --tail=60 otel-lgtm >&2 || true
  fi
  docker compose "${perfis[@]}" down --volumes
}
trap limpar EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

if [[ "$modo" == interop-fase0 ]]; then
  docker compose --profile ci build interop-fase0
  docker compose up -d --wait postgres
  docker compose --profile ci run --rm --no-deps -T interop-fase0
  exit 0
fi

docker compose --profile ci build ci
docker compose up -d --wait postgres redis kafka mailpit
make topics
execucao="$modo"
if [[ "$modo" == obs ]]; then
  docker compose --profile obs up -d --wait otel-lgtm
  execucao=smoke
fi
docker compose "${perfis[@]}" run --rm --no-deps -T ci "$execucao"
