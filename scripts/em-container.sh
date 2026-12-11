#!/usr/bin/env bash
# Roda um binário da padaria num container descartável do perfil `app`, com
# a imagem de `make imagem` e a infraestrutura de `make up`.
#
# É chamado pelos links de scripts/em-container/: o nome do link escolhe o
# binário (padaria, padaria-worker, padaria-tarefas ou ifood-sim). Assim
# `make docker-smoke` passa os links ao scripts/smoke.sh no lugar dos binários
# de target/, sem mudar o smoke. Os argumentos seguem para o binário.
#
# Do ambiente do chamador, passam só as variáveis de controle do smoke. Para o
# web, PORT vira a porta publicada em 127.0.0.1 do host; dentro do container
# ele continua em 127.0.0.1:8081, atrás do socat. TERM e INT param o
# container com o mesmo sinal.
set -euo pipefail

raiz="$(cd "$(dirname "$(readlink -f "${BASH_SOURCE[0]}")")/.." && pwd)"
binario="$(basename "$0")"

case "${binario}" in
  padaria) servico=web ;;
  padaria-worker | ifood-sim) servico=worker ;;
  padaria-tarefas) servico=tarefas ;;
  *)
    echo "em-container: chame por um link de scripts/em-container/ (binário ${binario}?)" >&2
    exit 64
    ;;
esac

args=(--rm --no-deps -T)
for var in ADMIN_EMAIL ADMIN_SENHA KAFKA_GROUP WORKER_MAX_CICLOS TAREFAS_MAX_CICLOS TAREFAS_DIARIAS \
  TAREFAS_INTERVALO_S ALERTA_ESTOQUE_HORA RESUMO_HORA; do
  if [[ -n "${!var+x}" ]]; then
    args+=(--env "${var}=${!var}")
  fi
done
if [[ "${binario}" == padaria ]]; then
  args+=(--publish "127.0.0.1:${PORT:-8080}:8080")
fi

# Com um sinal, o cliente do `docker compose run` sai, mas o container segue
# rodando. Por isso o container tem nome, e o sinal recebido aqui vira um
# `docker stop` com o mesmo sinal; o tini do container o repassa ao binário.
nome="em-container-${binario}-$$"
args+=(--name "${nome}")

cd "${raiz}"
docker compose --profile app run "${args[@]}" "${servico}" "${binario}" "$@" &
cliente=$!

parar() {
  docker stop --signal "$1" "${nome}" >/dev/null 2>&1 || true
}
trap 'parar TERM' TERM
trap 'parar INT' INT

# O `wait` volta mais cedo quando um sinal chega; espera de novo até o cliente
# sair e devolve o código dele (o do binário).
status=0
while true; do
  wait "${cliente}" && status=0 || status=$?
  kill -0 "${cliente}" 2>/dev/null || break
done
exit "${status}"
