#!/usr/bin/env bash
# Executado no estágio nativo. O classpath gravado já usa o layout de runtime.
set -euo pipefail

classpath="$(awk 'NF && $1 !~ /^#/ {n=split($1,p,"/"); print "/app/lib/" p[n]}' /app/deps.lock | paste -sd: -)"
mkdir -p /app/bin
for target in "$@"; do
  source="${target%=*}"
  binary="${target##*=}"
  arguments=(--source-path src)
  case "$source" in
    test/unit/*) arguments+=(--source-path test/unit --source-path test/support) ;;
    test/e2e/*) arguments+=(--source-path test/e2e --source-path test/support) ;;
    interop/*) arguments=(--source-path interop) ;;
  esac
  clojure-native build "$source" -o "/app/bin/$binary" "${arguments[@]}" \
    --jvm-interop --jvm-classpath "$classpath"
done
