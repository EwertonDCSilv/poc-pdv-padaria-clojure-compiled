#!/usr/bin/env bash
# Resolve dependências Java no Maven e verifica o lock antes de instalar os jars.
set -euo pipefail

raiz="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
lock="${raiz}/deps.lock"
pom="${raiz}/deps/pom.xml"
lib="${raiz}/lib"
comando_lock="make deps-lock"
case "${PADARIA_DEPS_PERFIL:-app}" in
  app) ;;
  fase0)
    lock="${raiz}/interop/probes/fase0/deps.lock"
    pom="${raiz}/interop/probes/fase0/pom.xml"
    lib="${raiz}/target/interop-fase0/lib"
    comando_lock="make interop-fase0-lock"
    ;;
  *) echo "perfil de dependências inválido" >&2; exit 2 ;;
esac
maven="maven:3.9-eclipse-temurin-21@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320"

entradas() {
  awk 'NF && $1 !~ /^#/' "$lock"
}

hash_pom() {
  sha256sum "$pom" | cut -d ' ' -f 1
}

gerar_lock() {
  printf '# Gerado por %s. SHA-256 por jar do classpath.\n' "$comando_lock"
  printf '# pom-sha256 %s\n' "$(hash_pom)"
  (
    cd "$temporario/repositorio"
    find . -type f -name '*.jar' -printf '%P\n' | LC_ALL=C sort |
      while IFS= read -r jar; do
        soma="$(sha256sum "$jar" | cut -d ' ' -f 1)"
        printf '%s %s\n' "$jar" "$soma"
      done
  )
}

resolver() {
  mkdir -p "${raiz}/target/maven-repo"
  docker run --rm --user "$(id -u):$(id -g)" -e MAVEN_CONFIG=/tmp/.m2     --mount "type=bind,source=$pom,target=/deps/pom.xml,readonly"     --mount "type=bind,source=${raiz}/target/maven-repo,target=/maven-repo"     --mount "type=bind,source=$temporario,target=/saida"     "$maven" mvn -B -ntp -C -f /deps/pom.xml -Dmaven.repo.local=/maven-repo     org.apache.maven.plugins:maven-dependency-plugin:3.11.0:copy-dependencies     -DincludeScope=runtime -Dmdep.useRepositoryLayout=true -DoutputDirectory=/saida/repositorio
  gerar_lock > "$temporario/deps.lock"
  awk 'NF && $1 !~ /^#/ {n=split($1,p,"/"); if (visto[p[n]]++) duplicado=1; count++}
       END {exit (!count || duplicado)}' "$temporario/deps.lock"
}

case "${1:-}" in
  --classpath)
    entradas | while read -r jar _; do
      printf '%s/%s\n' "$lib" "${jar##*/}"
    done | paste -sd: -
    exit
    ;;
  --lock | "") ;;
  *) echo "uso: scripts/deps.sh [--classpath|--lock]" >&2; exit 2 ;;
esac

if [[ "${1:-}" != --lock ]]; then
  if ! grep -Fxq "# pom-sha256 $(hash_pom)" "$lock"; then
    echo "deps.lock difere do POM. Execute $comando_lock e revise as mudanças." >&2
    exit 1
  fi
  if (
    cd "$lib" &&
    entradas | while read -r jar soma; do printf '%s  %s\n' "$soma" "${jar##*/}"; done |
      sha256sum -c --quiet
  ) 2>/dev/null; then
    echo "dependências ok em $lib"
    exit 0
  fi
fi

mkdir -p "${raiz}/target"
temporario="$(mktemp -d "${raiz}/target/deps.XXXXXXXX")"
trap 'rm -rf -- "$temporario"' EXIT
resolver
if [[ "${1:-}" == --lock ]]; then
  mv "$temporario/deps.lock" "$lock"
else
  if ! cmp -s "$lock" "$temporario/deps.lock"; then
    echo "A resolução Maven divergiu de deps.lock. Nenhum jar foi instalado." >&2
    diff -u "$lock" "$temporario/deps.lock" >&2 || true
    exit 1
  fi
  mkdir -p "$lib"
  while read -r jar _; do
    mv "$temporario/repositorio/$jar" "$lib/${jar##*/}"
  done < <(entradas)
  echo "dependências ok em $lib"
fi
