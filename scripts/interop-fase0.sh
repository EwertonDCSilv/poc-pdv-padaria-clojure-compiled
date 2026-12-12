#!/usr/bin/env bash
# Compila as sondas da Fase 0 e testa contra PostgreSQL descartável e OTLP local.
set -euo pipefail

raiz="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$raiz"
fontes="$raiz/interop/probes/fase0"
cljn="${CLJN:-$raiz/scripts/clojure-native-docker.sh}"
export PADARIA_DEPS_PERFIL=fase0

scripts/deps.sh
classpath="$(scripts/deps.sh --classpath)"
mkdir -p target/interop-fase0
saida="$(mktemp -d "$raiz/target/interop-fase0/exec.XXXXXXXX")"
echo "relatórios: $saida"

# Compile todos os casos antes de abrir o banco de teste.
for nome in hikari flyway micrometer otel; do
  if ! "$cljn" build "$fontes/$nome.clj" -o "$saida/$nome" --source-path "$raiz/interop" \
       --jvm-interop --jvm-classpath "$classpath" > "$saida/$nome.build.log" 2>&1; then
    cat "$saida/$nome.build.log" >&2
    exit 1
  fi
done

banco=""
receptor=""
limpar() {
  if [[ -n "$receptor" ]]; then
    kill "$receptor" 2>/dev/null || true
    wait "$receptor" 2>/dev/null || true
  fi
  if [[ -n "$banco" ]]; then
    docker rm -fv "$banco" >/dev/null
  fi
}
trap limpar EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

imagem_postgres="postgres:16-alpine"
banco="$(docker run -d -p 127.0.0.1::5432 \
  -e POSTGRES_DB=padaria -e POSTGRES_USER=padaria -e POSTGRES_PASSWORD=padaria \
  "$imagem_postgres")"
for ((i = 0; i < 30; i++)); do
  if docker exec "$banco" pg_isready -h 127.0.0.1 -U padaria -d padaria >/dev/null; then
    break
  fi
  sleep 1
done
docker exec -i "$banco" psql -U padaria -d padaria -v ON_ERROR_STOP=1 > "$saida/postgres.log" <<'SQL'
CREATE SCHEMA sonda_flyway;
CREATE TABLE sonda_flyway.exemplo (id integer PRIMARY KEY);
INSERT INTO sonda_flyway.exemplo VALUES (1);
SQL
endereco="$(docker port "$banco" 5432/tcp)"
export SONDA_JDBC_URL="jdbc:postgresql://$endereco/padaria"
export SONDA_FLYWAY_SQL="$fontes/sql"

python3 "$fontes/otlp_mock.py" "$saida" > "$saida/otel-receptor.log" 2>&1 &
receptor=$!
for ((i = 0; i < 50; i++)); do
  [[ -s "$saida/otel.porta" ]] && break
  sleep 0.1
done
export SONDA_OTLP_URL="http://127.0.0.1:$(cat "$saida/otel.porta")/v1/traces"

status=0
for nome in hikari flyway micrometer otel; do
  if ! timeout 60 "$saida/$nome" 2>&1 | tee "$saida/$nome.log"; then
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
