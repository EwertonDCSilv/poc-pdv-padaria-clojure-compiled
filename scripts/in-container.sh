#!/usr/bin/env bash
# Roda um binário da padaria num container descartável do perfil `app`, com
# a imagem de `make image` e a infraestrutura de `make up`.
#
# É chamado pelos links de scripts/in-container/: o nome do link escolhe o
# binário (bakery, bakery-worker, bakery-jobs ou ifood-sim). Assim
# `make docker-smoke` passa os links ao scripts/smoke.sh no lugar dos binários
# de target/, sem mudar o smoke. Os argumentos seguem para o binário.
#
# Do ambiente do chamador, passam só as variáveis de controle do smoke. Para o
# web, PORT vira a porta publicada em 127.0.0.1 do host; dentro do container
# ele continua em 127.0.0.1:8081, atrás do socat. TERM e INT param o
# container com o mesmo sinal.
set -euo pipefail

root="$(cd "$(dirname "$(readlink -f "${BASH_SOURCE[0]}")")/.." && pwd)"
binary="$(basename "$0")"

case "${binary}" in
  bakery) service=web ;;
  bakery-worker | ifood-sim) service=worker ;;
  bakery-jobs) service=jobs ;;
  *)
    echo "in-container: chame por um link de scripts/in-container/ (binário ${binary}?)" >&2
    exit 64
    ;;
esac

args=(--rm --no-deps -T)
for var in ADMIN_EMAIL ADMIN_PASSWORD KAFKA_GROUP WORKER_MAX_CYCLES JOBS_MAX_CYCLES DAILY_JOBS \
  JOBS_INTERVAL_S STOCK_ALERT_HOUR SUMMARY_HOUR; do
  if [[ -n "${!var+x}" ]]; then
    args+=(--env "${var}=${!var}")
  fi
done
if [[ "${binary}" == bakery ]]; then
  args+=(--publish "127.0.0.1:${PORT:-8080}:8080")
fi

# Com um sinal, o cliente do `docker compose run` sai, mas o container segue
# rodando. Por isso o container tem nome, e o sinal recebido aqui vira um
# `docker stop` com o mesmo sinal; o tini do container o repassa ao binário.
name="in-container-${binary}-$$"
args+=(--name "${name}")

cd "${root}"
docker compose --profile app run "${args[@]}" "${service}" "${binary}" "$@" &
customer=$!

stop() {
  docker stop --signal "$1" "${name}" >/dev/null 2>&1 || true
}
trap 'parar TERM' TERM
trap 'parar INT' INT

# O `wait` volta mais cedo quando um sinal chega; espera de novo até o cliente
# sair e devolve o código dele (o do binário).
status=0
while true; do
  wait "${customer}" && status=0 || status=$?
  kill -0 "${customer}" 2>/dev/null || break
done
exit "${status}"
