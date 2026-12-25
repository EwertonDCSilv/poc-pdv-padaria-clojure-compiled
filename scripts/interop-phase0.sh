#!/usr/bin/env bash
# Executado na imagem de sondas, com PostgreSQL descartável na rede Compose.
set -euo pipefail

output="$(mktemp -d)"
export PROBE_JDBC_URL="${DB_URL:?configure DB_URL}"
export PROBE_FLYWAY_SQL=/app/probes/sql
python3 /app/probes/otlp_mock.py "$output" > "$output/otel-receptor.log" 2>&1 &
receiver=$!
cleanup() {
  kill "$receiver" 2>/dev/null || true
  wait "$receiver" 2>/dev/null || true
  rm -rf "$output"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
for ((i = 0; i < 50; i++)); do
  [[ -s "$output/otel.port" ]] && break
  sleep 0.1
done
export PROBE_OTLP_URL="http://127.0.0.1:$(cat "$output/otel.port")/v1/traces"

status=0
for name in hikari flyway micrometer otel; do
  if ! timeout 60 "/app/bin/$name" 2>&1 | tee "$output/$name.log"; then
    status=1
  fi
  if ! grep -q '^OK .*|' "$output/$name.log" || grep -q '^FAILURE' "$output/$name.log"; then
    status=1
  fi
done
if ! python3 - "$output/traces.pb" <<'PY'
import sys
from pathlib import Path

file = Path(sys.argv[1])
if not file.is_file():
    sys.exit("Nenhum payload OTLP chegou ao receptor local.")
data = file.read_bytes()
if any(name not in data for name in (b"bakery.probe.sale", b"bakery.probe.postgres")):
    sys.exit("O payload OTLP não contém os dois spans esperados.")
print("OK    | receptor OTLP | ambos os spans recebidos")
PY
then
  status=1
fi
exit "$status"
