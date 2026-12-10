# Compilador da padaria: a imagem publicada do clojure-native mais um JDK.
#
# A imagem oficial do GHCR traz o clojure-native, o GCC e as bibliotecas do
# link, mas não traz o JDK. O `build --jvm-interop` precisa dele para compilar
# a classe da ponte (javac) e para os headers JNI (include/). Esta imagem só
# copia o JDK do Eclipse Temurin para dentro da imagem publicada: não instala
# pacotes nem executa nada no build.
#
# As duas bases são fixadas por digest. Para trocar de versão, atualize o
# digest aqui: scripts/clojure-native-docker.sh etiqueta a imagem local com o
# hash deste arquivo e a reconstrói sozinho.
#
# - clojure-native: imagem sha-eb27a75 de 10/12/2026, publicada pelo workflow
#   "Compiler image" do merge eb27a75 (pre-release -> master). Traz o reader
#   novo: escapes de string completos, literais numéricos e caracteres como
#   no Clojure da JVM, metadados e validação de #() e de símbolos.
# - JDK: Eclipse Temurin 21.0.13.1+2 (sem jmods nem man, que o build não usa).
ARG CLJN_IMAGEM=ghcr.io/ewertondcsilv/clojure-compiler:sha-eb27a755f7d3220f06a61a50cebbc272eb30c6b9@sha256:89a6a0fe89e0d821799624695f3cae397f193d988cadbf645b8c3ae2a3546fab
ARG JDK_IMAGEM=eclipse-temurin:21-jdk@sha256:e96f80a2a47215f3bab2927bbdae032cbd0bee7a402a5efd0a6b55e8dc55771a

FROM ${JDK_IMAGEM} AS jdk

FROM ${CLJN_IMAGEM}
COPY --from=jdk /opt/java/openjdk/bin /opt/jdk/bin
COPY --from=jdk /opt/java/openjdk/conf /opt/jdk/conf
COPY --from=jdk /opt/java/openjdk/include /opt/jdk/include
COPY --from=jdk /opt/java/openjdk/lib /opt/jdk/lib
COPY --from=jdk /opt/java/openjdk/legal /opt/jdk/legal
COPY --from=jdk /opt/java/openjdk/NOTICE /opt/java/openjdk/release /opt/jdk/
ENV JAVA_HOME=/opt/jdk
ENV PATH=/opt/jdk/bin:${PATH}
