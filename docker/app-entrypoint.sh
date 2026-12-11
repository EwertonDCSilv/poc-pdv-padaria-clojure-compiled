#!/usr/bin/env bash
# Ponto de entrada da imagem da aplicação (docker/app.Dockerfile).
#
# Uso: IMAGEM BINÁRIO [ARGS...], com BINÁRIO entre padaria (padrão),
# padaria-worker, padaria-tarefas e ifood-sim.
set -euo pipefail

binario="${1:?uso: BINÁRIO [ARGS...] (padaria, padaria-worker, padaria-tarefas ou ifood-sim)}"
shift
case "${binario}" in
  padaria | padaria-worker | padaria-tarefas | ifood-sim) ;;
  *)
    echo "app: binário desconhecido: ${binario}" >&2
    echo "app: use padaria, padaria-worker, padaria-tarefas ou ifood-sim" >&2
    exit 64
    ;;
esac

# O binário grava o classpath absoluto do build (lib/ do checkout no host).
# Aqui os mesmos jars ficam em /app/lib, e CLJN_JVM_CLASSPATH substitui o
# caminho gravado. A lista vem de deps.txt, na mesma ordem do build: lib/ pode
# ter jars de versões antigas, que não entram.
if [[ -z "${CLJN_JVM_CLASSPATH:-}" ]]; then
  CLJN_JVM_CLASSPATH="$(grep -vE '^[[:space:]]*(#|$)' /app/deps.txt |
    while read -r caminho _; do printf '/app/lib/%s.jar\n' "${caminho##*/}"; done | paste -sd: -)"
  export CLJN_JVM_CLASSPATH
fi

# O servidor HTTP do runtime só escuta em 127.0.0.1:PORT. Com PORTA_PUBLICA,
# o socat aceita conexões em todas as interfaces do container e as repassa.
# Ele é filho do web: sai junto quando o container para.
if [[ "${binario}" == padaria && -n "${PORTA_PUBLICA:-}" ]]; then
  porta="${PORT:-8080}"
  if [[ "${PORTA_PUBLICA}" == "${porta}" ]]; then
    echo "app: PORTA_PUBLICA e PORT precisam ser diferentes (ambas ${porta})" >&2
    exit 64
  fi
  # Evita acumular cabeçalhos/corpos pequenos à espera de ACK no repasse,
  # especialmente em POSTs sucessivos sobre a mesma conexão HTTP/1.1.
  socat "TCP-LISTEN:${PORTA_PUBLICA},fork,reuseaddr,nodelay" "TCP:127.0.0.1:${porta},nodelay" &
  echo "app: porta ${PORTA_PUBLICA} do container -> 127.0.0.1:${porta} (socat)"
fi

exec "/app/bin/${binario}" "$@"
