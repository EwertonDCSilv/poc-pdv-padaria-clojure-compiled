# O Compose injeta a imagem do compilador de docker/compiler.Dockerfile.
ARG NODE_IMAGE=node:22-bookworm-slim@sha256:bb1bfa8eeb0ecbb463fc52f1b689d147b73f53cc57ab6cf0d22eb27504e27070
ARG MAVEN_IMAGE=maven:3.9-eclipse-temurin-21@sha256:99e61abcff91a9b1333463bd8451fb18495d6eba9250ac66a338b518f8278320
ARG JRE_IMAGE=eclipse-temurin:21-jre@sha256:deee19a121792ea973a52def16ed7c845f981a594df0d6a2720023b0d1ea256b

FROM ${NODE_IMAGE} AS frontend
WORKDIR /frontend
COPY frontend/package.json frontend/package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/src/ ./src/
RUN --network=none npm run build

FROM frontend AS tests-front
COPY frontend/test/ ./test/
RUN --network=none npm test > /tests-frontend.log || { cat /tests-frontend.log; exit 1; }

FROM ${MAVEN_IMAGE} AS resolver
WORKDIR /deps
COPY docker/resolver-deps.sh /resolver-deps.sh

FROM resolver AS dependencies
COPY deps/pom.xml deps.lock ./
RUN --mount=type=cache,target=/root/.m2/repository,sharing=locked sh /resolver-deps.sh

FROM resolver AS dependencies-phase0
COPY interop/probes/phase0/pom.xml interop/probes/phase0/deps.lock ./
RUN --mount=type=cache,target=/root/.m2/repository,sharing=locked sh /resolver-deps.sh

FROM compiler AS compilation
USER root
WORKDIR /build
COPY deps.lock /app/
COPY --from=dependencies /jars/ /app/lib/
COPY src/ src/
COPY docker/compile-app.sh /compile-app.sh
RUN --network=none bash /compile-app.sh \
    src/bakery/main.clj=bakery src/bakery/worker.clj=bakery-worker \
    src/bakery/jobs.clj=bakery-jobs src/bakery/ifood_sim.clj=ifood-sim

FROM compilation AS native-tests
COPY test/ test/
RUN --network=none bash /compile-app.sh \
    test/unit/bakery/unit_test.clj=unit-test test/e2e/bakery/e2e_test.clj=e2e-test

FROM ${JRE_IMAGE} AS runtime
# socat publica a porta do web, cujo listener fica no loopback.
RUN apt-get update \
 && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends socat \
 && rm -rf /var/lib/apt/lists/* \
 && useradd --system --uid 10001 --home-dir /app --shell /usr/sbin/nologin bakery

# Mantém o locale de saída dos doubles e o fuso das sessões JDBC.
ENV LANG=C.UTF-8 LC_ALL=C.UTF-8 TZ=America/Sao_Paulo
WORKDIR /app
COPY deps.lock /app/
COPY --from=dependencies /jars/ /app/lib/
COPY --from=compilation /app/bin/ /app/bin/
# Migrações Flyway, lidas de db/migrations relativo a /app (DB_MIGRATIONS).
COPY db/migrations/ /app/db/migrations/
COPY docker/app-entrypoint.sh /app/

FROM runtime AS tests
COPY --from=frontend /frontend/dist/ /app/frontend/dist/
RUN apt-get update \
 && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends jq python3 \
 && rm -rf /var/lib/apt/lists/*
COPY --from=native-tests /app/bin/ /app/bin/
COPY --from=tests-front /tests-frontend.log /app/tests-frontend.log
COPY scripts/smoke.sh scripts/smoke-api.sh scripts/cache-http-smoke.py scripts/ci-container.sh /app/scripts/
USER bakery
ENTRYPOINT ["bash", "/app/scripts/ci-container.sh"]
CMD ["all"]

FROM compiler AS compilation-phase0
USER root
WORKDIR /build
COPY interop/probes/phase0/deps.lock /app/
COPY --from=dependencies-phase0 /jars/ /app/lib/
COPY interop/ interop/
COPY docker/compile-app.sh /compile-app.sh
RUN --network=none bash /compile-app.sh \
    interop/probes/phase0/hikari.clj=hikari interop/probes/phase0/flyway.clj=flyway \
    interop/probes/phase0/micrometer.clj=micrometer interop/probes/phase0/otel.clj=otel

FROM ${JRE_IMAGE} AS probes
RUN apt-get update \
 && DEBIAN_FRONTEND=noninteractive apt-get install -y --no-install-recommends python3 \
 && rm -rf /var/lib/apt/lists/*
ENV LANG=C.UTF-8 LC_ALL=C.UTF-8 TZ=America/Sao_Paulo
WORKDIR /app
COPY --from=compilation-phase0 /app/bin/ /app/bin/
COPY --from=dependencies-phase0 /jars/ /app/lib/
COPY interop/probes/phase0/ /app/probes/
COPY scripts/interop-phase0.sh /app/
USER 10001
ENTRYPOINT ["bash", "/app/interop-phase0.sh"]

FROM runtime AS app
USER bakery
ENTRYPOINT ["/app/app-entrypoint.sh"]
CMD ["bakery"]
