#!/usr/bin/env bash
# Orquestra o CI. Os testes e seus clientes rodam em containers da rede Compose.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$root"
mode="${1:-all}"
export COMPOSE_FILE="$root/docker-compose.yml"
export COMPOSE_PROJECT_NAME="bakery-ci-$$"
# Portas vazias: o Docker escolhe portas efêmeras em 127.0.0.1, sem conflitar
# com a stack de desenvolvimento nem com outro CI em paralelo.
export REDIS_PORT= PG_PORT= KAFKA_PORT= SMTP_PORT= MAILPIT_PORT= GRAFANA_PORT=
profiles=(--profile ci)
if [[ "$mode" == obs ]]; then
  export BAKERY_OTLP_URL=http://otel-lgtm:4318/v1/traces
  export BAKERY_TEMPO_URL=http://otel-lgtm:3200
  profiles+=(--profile obs)
fi

cleanup() {
  if [[ "$?" -ne 0 && "$mode" == obs ]]; then
    docker compose "${profiles[@]}" logs --no-color --tail=60 otel-lgtm >&2 || true
  fi
  docker compose "${profiles[@]}" down --volumes
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

if [[ "$mode" == interop-phase0 ]]; then
  docker compose --profile ci build interop-phase0
  docker compose up -d --wait postgres
  docker compose --profile ci run --rm --no-deps -T interop-phase0
  exit 0
fi

docker compose --profile ci build ci
docker compose up -d --wait postgres redis kafka mailpit
make topics
run="$mode"
if [[ "$mode" == obs ]]; then
  docker compose --profile obs up -d --wait otel-lgtm
  run=smoke
fi
docker compose "${profiles[@]}" run --rm --no-deps -T ci "$run"
