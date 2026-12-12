#!/usr/bin/env bash
# Executado na imagem de sondas, com PostgreSQL descartável na rede Compose.
set -euo pipefail

saida="$(mktemp -d)"
export SONDA_JDBC_URL="${DB_URL:?configure DB_URL}"
export SONDA_FLYWAY_SQL=/app/sondas/sql
python3 /app/sondas/otlp_mock.py "$saida" > "$saida/otel-receptor.log" 2>&1 &
receptor=$!
limpar() {
  kill "$receptor" 2>/dev/null || true
  wait "$receptor" 2>/dev/null || true
  rm -rf "$saida"
}
trap limpar EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
for ((i = 0; i < 50; i++)); do
  [[ -s "$saida/otel.porta" ]] && break
  sleep 0.1
done
export SONDA_OTLP_URL="http://127.0.0.1:$(cat "$saida/otel.porta")/v1/traces"

status=0
for nome in hikari flyway micrometer otel; do
  if ! timeout 60 "/app/bin/$nome" 2>&1 | tee "$saida/$nome.log"; then
    status=1
  fi
  if ! grep -q '^OK .*|' "$saida/$nome.log" || grep -q '^FALHA' "$saida/$nome.log"; then
    status=1
  fi
done
if ! python3 - "$saida/traces.pb" <<'PY'
import sys
from pathlib import Path

arquivo = Path(sys.argv[1])
if not arquivo.is_file():
    sys.exit("Nenhum payload OTLP chegou ao receptor local.")
dados = arquivo.read_bytes()
if any(nome not in dados for nome in (b"padaria.sonda.venda", b"padaria.sonda.postgres")):
    sys.exit("O payload OTLP não contém os dois spans esperados.")
print("OK    | receptor OTLP | ambos os spans recebidos")
PY
then
  status=1
fi
exit "$status"
