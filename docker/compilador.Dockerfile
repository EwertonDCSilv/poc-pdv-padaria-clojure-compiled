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
# - clojure-native: tag edge de 10/12/2026, publicada pelo workflow
#   "Compiler image" do commit 02a05af do master. Desde o f699f62, só a
#   publicação da imagem e o CI mudaram; o código do compilador é o mesmo.
# - JDK: Eclipse Temurin 21.0.13.1+2 (sem jmods nem man, que o build não usa).
ARG CLJN_IMAGEM=ghcr.io/ewertondcsilv/clojure-compiler:sha-02a05afed85250f4e153ef649e22ec95c3294bab@sha256:e00937e6ebedac20dec738411f2dde54d2d812ff757a028bb5d2682704c05952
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
