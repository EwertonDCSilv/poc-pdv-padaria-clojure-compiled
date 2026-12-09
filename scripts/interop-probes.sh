#!/usr/bin/env bash
# Sondas de interoperabilidade Java do clojure-native (--jvm-interop).
#
#   interop/probes/*.clj       compilam; cada caso imprime OK ou FALHA
#   interop/nao_compila/*.clj  devem FALHAR na compilação; lista os erros
#   interop/fatais/*.clj       compilam, mas um caso encerra o processo
#
# Grava o relatório em target/interop/relatorio.txt.
# Requer: CLJN (compilador), JAVA_HOME, e Postgres/Kafka do docker-compose.
set -uo pipefail

raiz="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cljn="${CLJN:?defina CLJN}"
classpath="$("${raiz}/scripts/deps.sh" --classpath)"
saida="${raiz}/target/interop"
relatorio="${saida}/relatorio.txt"
mkdir -p "${saida}"
: >"${relatorio}"

registrar() { tee -a "${relatorio}"; }

compilar() { # fonte binario -> status do build; log em binario.build.log
  "${cljn}" build "$1" -o "$2" --source-path "${raiz}/interop" \
    --jvm-interop --jvm-classpath "${classpath}" >"$2.build.log" 2>&1
}

executar() { # binario
  timeout 120 "$1" 2>&1 | registrar
  local status=${PIPESTATUS[0]}
  [[ "${status}" -ne 0 ]] && echo "PROCESSO TERMINOU COM CÓDIGO ${status}" | registrar
}

for fonte in "${raiz}"/interop/probes/*.clj; do
  nome="$(basename "${fonte}" .clj)"
  echo "== executáveis/${nome}" | registrar
  if compilar "${fonte}" "${saida}/${nome}"; then
    executar "${saida}/${nome}"
  else
    echo "COMPILAÇÃO FALHOU (inesperado):" | registrar
    grep -E '^error' "${saida}/${nome}.build.log" | sed 's/^/    /' | registrar
  fi
done

for fonte in "${raiz}"/interop/nao_compila/*.clj; do
  nome="$(basename "${fonte}" .clj)"
  echo "== não compila/${nome}" | registrar
  if compilar "${fonte}" "${saida}/nc-${nome}"; then
    echo "COMPILOU (o limite pode ter sido removido: revise LIMITACOES.md)" | registrar
  else
    grep -E '^error' "${saida}/nc-${nome}.build.log" | sed 's/^/    /' | registrar
  fi
done

for fonte in "${raiz}"/interop/fatais/*.clj; do
  nome="$(basename "${fonte}" .clj)"
  echo "== fatal/${nome}" | registrar
  if compilar "${fonte}" "${saida}/fatal-${nome}"; then
    executar "${saida}/fatal-${nome}"
  else
    grep -E '^error' "${saida}/fatal-${nome}.build.log" | sed 's/^/    /' | registrar
  fi
done
echo "relatório: ${relatorio}"
