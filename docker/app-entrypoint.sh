#!/usr/bin/env bash
# Ponto de entrada da imagem da aplicação (docker/app.Dockerfile).
#
# Uso: IMAGEM BINÁRIO [ARGS...], com BINÁRIO entre bakery (padrão),
# bakery-worker, bakery-jobs e ifood-sim.
set -euo pipefail

binary="${1:?uso: BINÁRIO [ARGS...] (bakery, bakery-worker, bakery-jobs ou ifood-sim)}"
shift
case "${binary}" in
  bakery | bakery-worker | bakery-jobs | ifood-sim) ;;
  *)
    echo "app: binário desconhecido: ${binary}" >&2
    echo "app: use bakery, bakery-worker, bakery-jobs ou ifood-sim" >&2
    exit 64
    ;;
esac

# O binário grava o classpath absoluto do build (lib/ do checkout no host).
# Aqui os mesmos jars ficam em /app/lib, e CLJN_JVM_CLASSPATH substitui o
# caminho gravado. A lista vem de deps.lock, na mesma ordem do build: lib/ pode
# ter jars de versões antigas, que não entram.
if [[ -z "${CLJN_JVM_CLASSPATH:-}" ]]; then
  CLJN_JVM_CLASSPATH="$(grep -vE '^[[:space:]]*(#|$)' /app/deps.lock |
    while read -r path _; do printf '/app/lib/%s\n' "${path##*/}"; done | paste -sd: -)"
  export CLJN_JVM_CLASSPATH
fi

# O servidor HTTP do runtime só escuta em 127.0.0.1:PORT. Com PUBLIC_PORT,
# o socat aceita conexões em todas as interfaces do container e as repassa.
# Ele é filho do web: sai junto quando o container para.
if [[ "${binary}" == bakery && -n "${PUBLIC_PORT:-}" ]]; then
  port="${PORT:-8080}"
  if [[ "${PUBLIC_PORT}" == "${port}" ]]; then
    echo "app: PUBLIC_PORT e PORT precisam ser diferentes (ambas ${port})" >&2
    exit 64
  fi
  # Evita acumular cabeçalhos/corpos pequenos à espera de ACK no repasse,
  # especialmente em POSTs sucessivos sobre a mesma conexão HTTP/1.1.
  socat "TCP-LISTEN:${PUBLIC_PORT},fork,reuseaddr,nodelay" "TCP:127.0.0.1:${port},nodelay" &
  echo "app: porta ${PUBLIC_PORT} do container -> 127.0.0.1:${port} (socat)"
fi

exec "/app/bin/${binary}" "$@"
