#!/usr/bin/env bash
# Sondas de interoperabilidade Java do clojure-native (--jvm-interop).
#
#   interop/probes/*.clj       compilam; cada caso imprime OK ou FALHA
#   interop/does_not_compile/*.clj  devem FALHAR na compilação; lista os erros
#   interop/fatal/*.clj       compilam, mas um caso encerra o processo
#
# Grava o relatório em target/interop/report.txt.
# Requer: CLJN (compilador), JAVA_HOME, e Postgres/Kafka do docker-compose.
set -uo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cljn="${CLJN:?defina CLJN}"
classpath="$("${root}/scripts/deps.sh" --classpath)"
output="${root}/target/interop"
report="${output}/report.txt"
mkdir -p "${output}"
: >"${report}"

record() { tee -a "${report}"; }

compile() { # fonte binario -> status do build; log em binario.build.log
  "${cljn}" build "$1" -o "$2" --source-path "${root}/interop" \
    --jvm-interop --jvm-classpath "${classpath}" >"$2.build.log" 2>&1
}

run() { # binario
  timeout 120 "$1" 2>&1 | record
  local status=${PIPESTATUS[0]}
  [[ "${status}" -ne 0 ]] && echo "PROCESSO TERMINOU COM CÓDIGO ${status}" | record
}

for source in "${root}"/interop/probes/*.clj; do
  name="$(basename "${source}" .clj)"
  echo "== executáveis/${name}" | record
  if compile "${source}" "${output}/${name}"; then
    run "${output}/${name}"
  else
    echo "COMPILAÇÃO FALHOU (inesperado):" | record
    grep -E '^error' "${output}/${name}.build.log" | sed 's/^/    /' | record
  fi
done

for source in "${root}"/interop/does_not_compile/*.clj; do
  name="$(basename "${source}" .clj)"
  echo "== não compila/${name}" | record
  if compile "${source}" "${output}/nc-${name}"; then
    echo "COMPILOU (o limite pode ter sido removido: revise LIMITATIONS.md)" | record
  else
    grep -E '^error' "${output}/nc-${name}.build.log" | sed 's/^/    /' | record
  fi
done

for source in "${root}"/interop/fatal/*.clj; do
  name="$(basename "${source}" .clj)"
  echo "== fatal/${name}" | record
  if compile "${source}" "${output}/fatal-${name}"; then
    run "${output}/fatal-${name}"
  else
    grep -E '^error' "${output}/fatal-${name}.build.log" | sed 's/^/    /' | record
  fi
done
echo "relatório: ${report}"
