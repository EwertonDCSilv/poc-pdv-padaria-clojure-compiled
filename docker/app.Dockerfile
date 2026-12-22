# O Compose injeta a imagem do compilador de docker/compilador.Dockerfile.
ARG NODE_IMAGEM=node:22-bookworm-slim@sha256:bb1bfa8eeb0ecbb463fc52f1b689d147b73f53cc57ab6cf0d22eb27504e27070
ARG MAVEN_IMAGEM=maven:3.9-eclipse-temurin-21@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320
ARG JRE_IMAGEM=eclipse-temurin:21-jre@sha256:deee19a121792ea973a52def16ed7c845f981a594df0d6a2720023b0d1ea256b

FROM ${NODE_IMAGEM} AS frontend
WORKDIR /frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/src/ ./src/
RUN --network=none npm run build

FROM frontend AS testes-front
COPY frontend/test/ ./test/
RUN --network=none npm test > /testes-frontend.log || { cat /testes-frontend.log; exit 1; }

FROM ${MAVEN_IMAGEM} AS resolvedor
WORKDIR /deps
COPY docker/resolver-deps.sh /resolver-deps.sh

FROM resolvedor AS dependencias
COPY deps/pom.xml deps.lock ./
RUN --mount=type=cache,target=/root/.m2/repository,sharing=locked sh /resolver-deps.sh

FROM resolvedor AS dependencias-fase0
COPY interop/probes/fase0/pom.xml interop/probes/fase0/deps.lock ./
RUN --mount=type=cache,target=/root/.m2/repository,sharing=locked sh /resolver-deps.sh

FROM compilador AS compilacao
USER root
WORKDIR /build
COPY deps.lock /app/
COPY --from=dependencias /jars/ /app/lib/
COPY src/ src/
COPY docker/compilar-app.sh /compilar-app.sh
RUN --network=none bash /compilar-app.sh \
    src/padaria/main.clj=padaria src/padaria/worker.clj=padaria-worker \
    src/padaria/tarefas.clj=padaria-tarefas src/padaria/ifood_sim.clj=ifood-sim

FROM compilacao AS testes-nativos
COPY test/ test/
RUN --network=none bash /compilar-app.sh \
    test/padaria/unit_test.clj=unit-test test/padaria/cache_integration.clj=cache-test \
    test/padaria/venda_selection_integration.clj=venda-selection-test

FROM ${JRE_IMAGEM} AS runtime
# socat publica a porta do web, cujo listener fica no loopback.
RUN apt-get update \
 && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends socat \
 && rm -rf /var/lib/apt/lists/* \
 && useradd --system --uid 10001 --home-dir /app --shell /usr/sbin/nologin padaria

# Mantém o locale de saída dos doubles e o fuso das sessões JDBC.
ENV LANG=C.UTF-8 LC_ALL=C.UTF-8 TZ=America/Sao_Paulo
WORKDIR /app
COPY deps.lock /app/
COPY --from=dependencias /jars/ /app/lib/
COPY --from=compilacao /app/bin/ /app/bin/
# Migrações Flyway, lidas de db/migracoes relativo a /app (DB_MIGRACOES).
COPY db/migracoes/ /app/db/migracoes/
COPY docker/app-entrypoint.sh /app/

FROM runtime AS testes
COPY --from=frontend /frontend/dist/ /app/frontend/dist/
RUN apt-get update \
 && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends jq python3 \
 && rm -rf /var/lib/apt/lists/*
COPY --from=testes-nativos /app/bin/ /app/bin/
COPY --from=testes-front /testes-frontend.log /app/testes-frontend.log
COPY scripts/smoke.sh scripts/smoke-api.sh scripts/cache-http-smoke.py scripts/ci-container.sh /app/scripts/
USER padaria
ENTRYPOINT ["bash", "/app/scripts/ci-container.sh"]
CMD ["todos"]

FROM compilador AS compilacao-fase0
USER root
WORKDIR /build
COPY interop/probes/fase0/deps.lock /app/
COPY --from=dependencias-fase0 /jars/ /app/lib/
COPY interop/ interop/
COPY docker/compilar-app.sh /compilar-app.sh
RUN --network=none bash /compilar-app.sh \
    interop/probes/fase0/hikari.clj=hikari interop/probes/fase0/flyway.clj=flyway \
    interop/probes/fase0/micrometer.clj=micrometer interop/probes/fase0/otel.clj=otel

FROM ${JRE_IMAGEM} AS sondas
RUN apt-get update \
 && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends python3 \
 && rm -rf /var/lib/apt/lists/*
ENV LANG=C.UTF-8 LC_ALL=C.UTF-8 TZ=America/Sao_Paulo
WORKDIR /app
COPY --from=compilacao-fase0 /app/bin/ /app/bin/
COPY --from=dependencias-fase0 /jars/ /app/lib/
COPY interop/probes/fase0/ /app/sondas/
COPY scripts/interop-fase0.sh /app/
USER 10001
ENTRYPOINT ["bash", "/app/interop-fase0.sh"]

FROM runtime AS app
USER padaria
ENTRYPOINT ["/app/app-entrypoint.sh"]
CMD ["padaria"]
