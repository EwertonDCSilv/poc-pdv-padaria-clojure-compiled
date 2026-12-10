#!/usr/bin/env bash
# clojure-native da imagem publicada no GHCR; é o CLJN padrão do Makefile.
#
#   scripts/clojure-native-docker.sh build src/padaria/main.clj -o "$PWD/target/x" ...
#
# Na primeira chamada, constrói a imagem local de docker/compilador.Dockerfile
# (imagem publicada + JDK). Depois executa `clojure-native "$@"` nela:
# - sem rede e com o UID/GID de quem chama, para que target/ continue seu;
# - com a raiz do projeto montada no MESMO caminho absoluto, porque o binário
#   gerado grava o classpath de --jvm-classpath, e o Makefile passa caminhos
#   absolutos em -o (ver LIMITACOES.md, seção "Build");
# - com o projeto somente leitura, exceto target/, onde ficam as saídas.
# A etiqueta da imagem local leva o hash do Dockerfile: trocar um digest lá
# reconstrói a imagem na chamada seguinte.
set -euo pipefail

raiz="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
dockerfile="${raiz}/docker/compilador.Dockerfile"
imagem="padaria-compilador:$(sha256sum "${dockerfile}" | cut -c1-12)"

case "${PWD}/" in
  "${raiz}/"*) ;;
  *) echo "clojure-native-docker: rode a partir de ${raiz}" >&2; exit 2 ;;
esac

if ! docker image inspect "${imagem}" >/dev/null 2>&1; then
  echo "clojure-native-docker: construindo ${imagem} (imagem publicada + JDK)" >&2
  docker build --quiet --tag "${imagem}" - <"${dockerfile}" >&2
fi

mkdir -p "${raiz}/target"
exec docker run --rm --network none \
  --user "$(id -u):$(id -g)" --env HOME=/tmp \
  --mount "type=bind,source=${raiz},target=${raiz},readonly" \
  --mount "type=bind,source=${raiz}/target,target=${raiz}/target" \
  --workdir "${PWD}" \
  "${imagem}" "$@"
