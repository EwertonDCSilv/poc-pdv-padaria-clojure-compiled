#!/usr/bin/env bash
# Baixa os jars de deps.txt para lib/ e confere o SHA-1 de cada um.
# Com --classpath, só imprime o classpath absoluto (separado por ':').
set -euo pipefail

raiz="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
manifesto="${raiz}/deps.txt"
lib="${raiz}/lib"
repo="https://repo1.maven.org/maven2"

entradas() {
  grep -v '^\s*#' "${manifesto}" | grep -v '^\s*$'
}

if [[ "${1:-}" == "--classpath" ]]; then
  entradas | while read -r caminho _; do
    printf '%s/%s.jar\n' "${lib}" "$(basename "${caminho}")"
  done | paste -sd: -
  exit 0
fi

mkdir -p "${lib}"
entradas | while read -r caminho sha1; do
  destino="${lib}/$(basename "${caminho}").jar"
  if [[ -f "${destino}" ]] && echo "${sha1}  ${destino}" | sha1sum -c --quiet 2>/dev/null; then
    continue
  fi
  echo "baixando $(basename "${destino}")"
  curl -fsSL -o "${destino}.tmp" "${repo}/${caminho}.jar"
  echo "${sha1}  ${destino}.tmp" | sha1sum -c --quiet
  mv "${destino}.tmp" "${destino}"
done
echo "dependências ok em ${lib}"
