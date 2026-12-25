#!/usr/bin/env bash
# Resolve dependências Java no Maven e verifica o lock antes de instalar os jars.
set -euo pipefail

root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
lock="${root}/deps.lock"
pom="${root}/deps/pom.xml"
lib="${root}/lib"
command_lock="make deps-lock"
case "${BAKERY_DEPS_PROFILE:-app}" in
  app) ;;
  phase0)
    lock="${root}/interop/probes/phase0/deps.lock"
    pom="${root}/interop/probes/phase0/pom.xml"
    lib="${root}/target/interop-phase0/lib"
    command_lock="make interop-phase0-lock"
    ;;
  *) echo "perfil de dependências inválido" >&2; exit 2 ;;
esac
maven="maven:3.9-eclipse-temurin-21@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320"

inbounds() {
  awk 'NF && $1 !~ /^#/' "$lock"
}

hash_pom() {
  sha256sum "$pom" | cut -d ' ' -f 1
}

generate_lock() {
  printf '# Gerado por %s. SHA-256 por jar do classpath.\n' "$command_lock"
  printf '# pom-sha256 %s\n' "$(hash_pom)"
  (
    cd "$temporary/repository"
    find . -type f -name '*.jar' -printf '%P\n' | LC_ALL=C sort |
      while IFS= read -r jar; do
        sum="$(sha256sum "$jar" | cut -d ' ' -f 1)"
        printf '%s %s\n' "$jar" "$sum"
      done
  )
}

resolver() {
  mkdir -p "${root}/target/maven-repo"
  docker run --rm --user "$(id -u):$(id -g)" -e MAVEN_CONFIG=/tmp/.m2     --mount "type=bind,source=$pom,target=/deps/pom.xml,readonly"     --mount "type=bind,source=${root}/target/maven-repo,target=/maven-repo"     --mount "type=bind,source=$temporary,target=/output"     "$maven" mvn -B -ntp -C -f /deps/pom.xml -Dmaven.repo.local=/maven-repo     org.apache.maven.plugins:maven-dependency-plugin:3.11.0:copy-dependencies     -DincludeScope=runtime -Dmdep.useRepositoryLayout=true -DoutputDirectory=/output/repository
  generate_lock > "$temporary/deps.lock"
  awk 'NF && $1 !~ /^#/ {n=split($1,p,"/"); if (seen[p[n]]++) duplicate=1; count++}
       END {exit (!count || duplicate)}' "$temporary/deps.lock"
}

case "${1:-}" in
  --classpath)
    inbounds | while read -r jar _; do
      printf '%s/%s\n' "$lib" "${jar##*/}"
    done | paste -sd: -
    exit
    ;;
  --lock | "") ;;
  *) echo "uso: scripts/deps.sh [--classpath|--lock]" >&2; exit 2 ;;
esac

if [[ "${1:-}" != --lock ]]; then
  if ! grep -Fxq "# pom-sha256 $(hash_pom)" "$lock"; then
    echo "deps.lock difere do POM. Execute $command_lock e revise as mudanças." >&2
    exit 1
  fi
  if (
    cd "$lib" &&
    inbounds | while read -r jar sum; do printf '%s  %s\n' "$sum" "${jar##*/}"; done |
      sha256sum -c --quiet
  ) 2>/dev/null; then
    echo "dependências ok em $lib"
    exit 0
  fi
fi

mkdir -p "${root}/target"
temporary="$(mktemp -d "${root}/target/deps.XXXXXXXX")"
trap 'rm -rf -- "$temporary"' EXIT
resolver
if [[ "${1:-}" == --lock ]]; then
  mv "$temporary/deps.lock" "$lock"
else
  if ! cmp -s "$lock" "$temporary/deps.lock"; then
    echo "A resolução Maven divergiu de deps.lock. Nenhum jar foi instalado." >&2
    diff -u "$lock" "$temporary/deps.lock" >&2 || true
    exit 1
  fi
  mkdir -p "$lib"
  while read -r jar _; do
    mv "$temporary/repository/$jar" "$lib/${jar##*/}"
  done < <(inbounds)
  echo "dependências ok em $lib"
fi
