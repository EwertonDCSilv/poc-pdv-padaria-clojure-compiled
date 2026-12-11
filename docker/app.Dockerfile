# Imagem de execução da padaria (perfil `app` do docker-compose.yml).
#
# Empacota o que `make build` produz: os binários nativos de target/, gerados
# pela imagem do compilador (docker/compilador.Dockerfile), os jars de lib/ e
# o front de frontend/dist. O .dockerignore deixa só esses arquivos no
# contexto. Construa com `make imagem`.
#
# Base: eclipse-temurin:21-jre (Temurin 21.0.13.1+2, Ubuntu 26.04, glibc 2.43;
# os binários pedem glibc 2.34 ou mais nova), digest fixado em 10/12/2026.
# A ponte --jvm-interop carrega $JAVA_HOME/lib/server/libjvm.so, que a base já
# define.
ARG JRE_IMAGEM=eclipse-temurin:21-jre@sha256:deee19a121792ea973a52def16ed7c845f981a594df0d6a2720023b0d1ea256b
FROM ${JRE_IMAGEM} AS dependencias
COPY deps.lock /deps.lock
COPY lib/*.jar /candidatos/
RUN mkdir /jars \
 && awk 'NF && $1 !~ /^#/ {n=split($1,p,"/"); print $2 "  /candidatos/" p[n]}' /deps.lock > /checksums \
 && sha256sum -c /checksums \
 && while read -r soma jar; do cp "$jar" /jars/; done < /checksums

FROM ${JRE_IMAGEM}

# socat: o servidor HTTP do runtime só escuta em 127.0.0.1 (LIMITACOES.md,
# seção 9); o ponto de entrada usa o socat para publicar a porta do web.
RUN apt-get update \
 && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends socat \
 && rm -rf /var/lib/apt/lists/* \
 && useradd --system --uid 10001 --home-dir /app --shell /usr/sbin/nologin padaria

# C.UTF-8 em todas as categorias: depois que a JVM sobe, o runtime nativo
# formata doubles com o LC_NUMERIC do processo, e a base define
# LC_ALL=en_US.UTF-8. O fuso é o mesmo do host de desenvolvimento, porque a
# sessão JDBC usa o fuso padrão da JVM.
ENV LANG=C.UTF-8 LC_ALL=C.UTF-8 TZ=America/Sao_Paulo

# O web lê frontend/dist relativo ao diretório de trabalho.
WORKDIR /app
COPY deps.lock /app/
COPY --from=dependencias /jars/ /app/lib/
COPY frontend/dist/ /app/frontend/dist/
COPY docker/app-entrypoint.sh /app/
COPY target/padaria target/padaria-worker target/padaria-tarefas target/ifood-sim /app/bin/

USER padaria
ENTRYPOINT ["/app/app-entrypoint.sh"]
CMD ["padaria"]
