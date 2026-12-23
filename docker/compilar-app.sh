#!/usr/bin/env bash
# Executado no estágio nativo. O classpath gravado já usa o layout de runtime.
set -euo pipefail

classpath="$(awk 'NF && $1 !~ /^#/ {n=split($1,p,"/"); print "/app/lib/" p[n]}' /app/deps.lock | paste -sd: -)"
mkdir -p /app/bin
for alvo in "$@"; do
  fonte="${alvo%=*}"
  binario="${alvo##*=}"
  argumentos=(--source-path src)
  case "$fonte" in
    test/unit/*) argumentos+=(--source-path test/unit --source-path test/support) ;;
    test/e2e/*) argumentos+=(--source-path test/e2e --source-path test/support) ;;
    interop/*) argumentos=(--source-path interop) ;;
  esac
  clojure-native build "$fonte" -o "/app/bin/$binario" "${argumentos[@]}" \
    --jvm-interop --jvm-classpath "$classpath"
done
