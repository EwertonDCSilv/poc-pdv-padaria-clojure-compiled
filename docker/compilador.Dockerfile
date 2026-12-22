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
# - clojure-native: edge da master (82c07e0), digest verificado em 22/12/2026.
# - JDK: Eclipse Temurin 21.0.13.1+2 (sem jmods nem man, que o build não usa).
ARG CLJN_IMAGEM=ghcr.io/ewertondcsilv/clojure-compiler:edge@sha256:a7ca71f4fb2d89f905516d20c8952d47531c68125a761c302c72e381fab1af2d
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
