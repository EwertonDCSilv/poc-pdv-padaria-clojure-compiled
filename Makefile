# randon-cljn — painel de padaria compilado com o clojure-native.
#
# O compilador é usado só como ferramenta externa (CLJN). Os binários gerados
# são nativos; JDBC, kafka-clients, Jackson e a JCA rodam numa JVM carregada sob
# demanda pela ponte --jvm-interop (JDK no build, JAVA_HOME na execução).
# Limitações encontradas: LIMITATIONS.md.

# Por padrão, o clojure-native vem da imagem publicada no GHCR, com o JDK do
# build (docker/compiler.Dockerfile). Para usar um binário local:
#   make CLJN=/path/clojure-native build
CLJN ?= $(CURDIR)/scripts/clojure-native-docker.sh
# Os binários são refeitos quando o compilador muda: o Dockerfile da imagem
# ou o binário local.
COMPILER := $(wildcard $(CLJN)) $(if $(findstring clojure-native-docker.sh,$(CLJN)),docker/compiler.Dockerfile)
# JVM da execução: o JDK ou JRE que fornece `java`. Com a imagem, o host não
# precisa de javac.
JAVA_HOME ?= $(shell dirname "$$(dirname "$$(readlink -f "$$(command -v java)")")")
export JAVA_HOME
# Depois que a JVM sobe, o runtime nativo formata doubles com o LC_NUMERIC do
# processo ("12,5" em pt_BR). Ver LIMITATIONS.md, seção "Locale".
export LC_NUMERIC := C.UTF-8

CP = $(shell scripts/deps.sh --classpath)
DEPS := lib/.deps-ok

# O compilador exige caminho de saída absoluto quando há subdiretório.
WEB := $(CURDIR)/target/bakery
WORKER := $(CURDIR)/target/bakery-worker
SIM := $(CURDIR)/target/ifood-sim
JOBS := $(CURDIR)/target/bakery-jobs
UNIT := $(CURDIR)/target/unit-test
E2E := $(CURDIR)/target/e2e-test
SOURCES := $(shell find src -name '*.clj')
TESTS := $(shell find test -name '*.clj')

# compilar ENTRADA SAÍDA [--source-path extra]
compile = mkdir -p target && $(CLJN) build $(1) -o $(2) --source-path src $(3) \
  --jvm-interop --jvm-classpath "$(CP)"

KAFKA_TOPICS := docker compose exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092
KAFKA_GROUPS := docker compose exec -T kafka /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server kafka:9092
TOPICS := ifood.orders ifood.orders.dlq bakery.orders.status bakery.sales bakery.preorders
N ?= 1

.PHONY: help deps deps-lock up down reset psql topics compiler build run worker jobs sim sim-invalid \
        test smoke check ci obs-up obs-smoke interop-probes interop-phase0 interop-phase0-lock clean frontend frontend-dev \
        image stack docker-up docker-down docker-logs docker-sim docker-smoke e2e-test cache-http-smoke docker-cache-http-smoke resilience keepalive

help:
	@echo "make deps            instala os jars do deps.lock (confere SHA-256)"
	@echo "make deps-lock       resolve o POM em Docker e atualiza o lock"
	@echo "make up              sobe PostgreSQL, Redis, Kafka e Mailpit e cria os tópicos"
	@echo "make down            para todos os containers, inclusive os da aplicação (mantém os dados)"
	@echo "make reset           apaga os volumes, recria banco e tópicos"
	@echo "make psql            psql dentro do container"
	@echo "make compiler        prepara o compilador (imagem do GHCR + JDK) e mostra a versão"
	@echo "make build           compila web, worker, tarefas e simulador em target/"
	@echo "make run             sobe a API JSON em http://127.0.0.1:8080 (só /api)"
	@echo "make frontend        gera JS e CSS estáticos com React"
	@echo "make frontend-dev    painel React em http://127.0.0.1:5173, recompila ao editar e"
	@echo "                     repassa /api para o make run (API_URL muda o destino)"
	@echo "make worker          consome ifood.orders e grava no banco (Ctrl+C encerra)"
	@echo "make jobs            entrega a outbox (Kafka + e-mail), lembretes e tarefas diárias"
	@echo "                     e-mails enviados: http://127.0.0.1:8025 (Mailpit)"
	@echo "make sim             N=5         publica N pedidos simulados do iFood"
	@echo "make sim-invalid     publica uma mensagem malformada (vai para a DLQ)"
	@echo "make test            testes unitários (JVM, sem banco nem Kafka)"
	@echo "make e2e-test        e2e com PostgreSQL e Redis reais (test/e2e): cache, snapshot, locks e seleção da venda"
	@echo "make cache-http-smoke cache entre duas instâncias e corrida venda/fechamento"
	@echo "make resilience      carga HTTP e falhas numa stack Docker descartável (exige wrk)"
	@echo "make keepalive       compara Connection: keep-alive e close com prova de socket, CPU e RAM"
	@echo "make smoke           ponta a ponta: HTTP + login + Kafka + worker + banco"
	@echo "make check           test + smoke"
	@echo "make interop-probes  sondas dos limites da interop Java (target/interop/)"
	@echo "make interop-phase0  sonda HikariCP, Flyway, Micrometer e OpenTelemetry"
	@echo ""
	@echo "Aplicação em containers (perfil app do docker-compose.yml):"
	@echo "make image           compila os binários e monta a imagem randon-cljn-app"
	@echo "make stack           PROFILES=\"infra app obs\""
	@echo "                     sobe os perfis pedidos (infra sempre; app e obs opcionais)"
	@echo "make docker-up       sobe infraestrutura, web, worker e tarefas; painel em"
	@echo "                     http://127.0.0.1:8080 (WEB_PORT muda a porta)"
	@echo "make docker-logs     acompanha os logs de web, worker e tarefas"
	@echo "make docker-sim      N=5  publica N pedidos simulados a partir de um container"
	@echo "make docker-down     para web, worker e tarefas (mantém a infraestrutura)"
	@echo "make docker-smoke    smoke isolado inteiramente em containers"
	@echo "make ci              build e suíte de testes inteiramente em containers"
	@echo "make obs-up          sobe o PDV e o Grafana LGTM com tracing OTLP"
	@echo "make obs-smoke       confere um trace de venda no Tempo em stack isolada"

deps: $(DEPS)
	scripts/deps.sh

deps-lock:
	scripts/deps.sh --lock

$(DEPS): deps.lock deps/pom.xml scripts/deps.sh
	scripts/deps.sh
	touch $@

up:
	docker compose up -d --wait
	$(MAKE) topics

down:
	docker compose --profile app down

reset:
	docker compose --profile app down -v
	$(MAKE) up

psql:
	docker compose exec postgres psql -U bakery -d bakery

topics:
	@for t in $(TOPICS); do \
	  $(KAFKA_TOPICS) --create --if-not-exists --topic $$t --partitions 3 --replication-factor 1; \
	done
	@$(KAFKA_TOPICS) --list

frontend/node_modules/.package-lock.json: frontend/package.json frontend/package-lock.json
	npm --prefix frontend ci --no-audit --no-fund

frontend: frontend/node_modules/.package-lock.json
	npm --prefix frontend run build

frontend-dev: frontend/node_modules/.package-lock.json
	node frontend/dev-server.mjs

compiler:
	@echo "CLJN=$(CLJN)"
	@$(CLJN) --help | head -1
	@$(if $(findstring clojure-native-docker.sh,$(CLJN)),grep -o 'ghcr.io/[^ ]*' docker/compiler.Dockerfile)

build: $(WEB) $(WORKER) $(JOBS) $(SIM)

$(WEB): $(SOURCES) $(DEPS) $(COMPILER)
	$(call compile,src/bakery/main.clj,$@)

$(WORKER): $(SOURCES) $(DEPS) $(COMPILER)
	$(call compile,src/bakery/worker.clj,$@)

$(SIM): $(SOURCES) $(DEPS) $(COMPILER)
	$(call compile,src/bakery/ifood_sim.clj,$@)

$(JOBS): $(SOURCES) $(DEPS) $(COMPILER)
	$(call compile,src/bakery/jobs.clj,$@)

run: $(WEB)
	$(WEB)

worker: $(WORKER)
	$(WORKER)

jobs: $(JOBS)
	$(JOBS)

sim: $(SIM)
	$(SIM) $(N)

sim-invalid: $(SIM)
	$(SIM) 1 --invalid

$(UNIT): $(SOURCES) $(TESTS) $(DEPS) $(COMPILER)
	$(call compile,test/unit/bakery/unit_test.clj,$@,--source-path test/unit --source-path test/support)

test: $(UNIT)
	$(UNIT)
	npm --prefix frontend test

$(E2E): $(SOURCES) $(TESTS) $(DEPS) $(COMPILER)
	$(call compile,test/e2e/bakery/e2e_test.clj,$@,--source-path test/e2e --source-path test/support)

e2e-test: $(E2E)
	$(E2E)

cache-http-smoke: build
	python3 scripts/cache-http-smoke.py

docker-cache-http-smoke:
	scripts/ci-docker.sh cache-http

resilience: image
	python3 scripts/resilience.py

keepalive: image
	python3 scripts/resilience.py --scenarios compare_connections --duration 8 --output target/keepalive-comparison

smoke: build
	scripts/smoke.sh $(WEB) $(WORKER) $(SIM) $(JOBS)

check: test e2e-test cache-http-smoke smoke

# ---- Aplicação e testes construídos dentro do Docker.
EM_CONTAINER := scripts/in-container
APP := web frontend worker jobs

image:
	docker compose --profile app build web frontend

# make stack PERFIS="infra app obs": infra (PostgreSQL, Redis, Kafka, Mailpit)
# sobe sempre e recebe os tópicos antes do worker; app monta a imagem e sobe
# web, frontend, worker e tarefas; obs acrescenta o Grafana LGTM e liga o OTLP.
PROFILES ?= infra app
VALID_PROFILES := infra app obs
INVALID_PROFILES := $(filter-out $(VALID_PROFILES),$(PROFILES))
OTLP_OBS := http://otel-lgtm:4318/v1/traces
STACK_OTLP := $(if $(filter obs,$(PROFILES)),BAKERY_OTLP_URL=$(OTLP_OBS))
STACK_PROFILES := $(foreach p,$(filter-out infra,$(PROFILES)),--profile $(p))

stack:
	$(if $(INVALID_PROFILES),$(error perfis desconhecidos: $(INVALID_PROFILES); use $(VALID_PROFILES)))
	$(if $(filter app,$(PROFILES)),$(MAKE) image)
	docker compose up -d --wait
	$(MAKE) topics
	$(if $(STACK_PROFILES),$(STACK_OTLP) docker compose $(STACK_PROFILES) up -d --wait)
	@$(if $(filter app,$(PROFILES)),echo "painel em http://127.0.0.1:$${WEB_PORT:-8080}")
	@$(if $(filter obs,$(PROFILES)),echo "Grafana em http://127.0.0.1:$${GRAFANA_PORT:-3000}")

docker-up: image up
	docker compose --profile app up -d --wait $(APP)
	@echo "painel em http://127.0.0.1:$${WEB_PORT:-8080}"

docker-down:
	docker compose --profile app rm --stop --force $(APP)

docker-logs:
	docker compose --profile app logs --follow $(APP)

docker-sim:
	$(EM_CONTAINER)/ifood-sim $(N)

docker-smoke:
	scripts/ci-docker.sh smoke

obs-up:
	docker compose --profile obs up -d --wait otel-lgtm
	BAKERY_OTLP_URL=$(OTLP_OBS) $(MAKE) docker-up

obs-smoke:
	scripts/ci-docker.sh obs

ci:
	scripts/ci-docker.sh all

interop-probes: $(DEPS)
	CLJN=$(CLJN) scripts/interop-probes.sh

interop-phase0:
	scripts/ci-docker.sh interop-phase0

interop-phase0-lock:
	BAKERY_DEPS_PROFILE=phase0 scripts/deps.sh --lock

clean:
	rm -rf target
