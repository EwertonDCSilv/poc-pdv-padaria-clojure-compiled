# randon-cljn — painel de padaria compilado com o clojure-native.
#
# O compilador é usado só como ferramenta externa (CLJN). Os binários gerados
# são nativos; JDBC, kafka-clients, Jackson e a JCA rodam numa JVM carregada sob
# demanda pela ponte --jvm-interop (JDK no build, JAVA_HOME na execução).
# Limitações encontradas: LIMITACOES.md.

# Por padrão, o clojure-native vem da imagem publicada no GHCR, com o JDK do
# build (docker/compilador.Dockerfile). Para usar um binário local:
#   make CLJN=/caminho/clojure-native build
CLJN ?= $(CURDIR)/scripts/clojure-native-docker.sh
# Os binários são refeitos quando o compilador muda: o Dockerfile da imagem
# ou o binário local.
COMPILADOR := $(wildcard $(CLJN)) $(if $(findstring clojure-native-docker.sh,$(CLJN)),docker/compilador.Dockerfile)
# JVM da execução: o JDK ou JRE que fornece `java`. Com a imagem, o host não
# precisa de javac.
JAVA_HOME ?= $(shell dirname "$$(dirname "$$(readlink -f "$$(command -v java)")")")
export JAVA_HOME
# Depois que a JVM sobe, o runtime nativo formata doubles com o LC_NUMERIC do
# processo ("12,5" em pt_BR). Ver LIMITACOES.md, seção "Locale".
export LC_NUMERIC := C.UTF-8

CP = $(shell scripts/deps.sh --classpath)
DEPS := lib/.deps-ok

# O compilador exige caminho de saída absoluto quando há subdiretório.
WEB := $(CURDIR)/target/padaria
WORKER := $(CURDIR)/target/padaria-worker
SIM := $(CURDIR)/target/ifood-sim
TAREFAS := $(CURDIR)/target/padaria-tarefas
UNIT := $(CURDIR)/target/unit-test
CACHE_TEST := $(CURDIR)/target/cache-test
VENDA_SELECTION_TEST := $(CURDIR)/target/venda-selection-test
SOURCES := $(shell find src -name '*.clj')
TESTS := $(shell find test -name '*.clj')

# compilar ENTRADA SAÍDA [--source-path extra]
compilar = mkdir -p target && $(CLJN) build $(1) -o $(2) --source-path src $(3) \
  --jvm-interop --jvm-classpath "$(CP)"

KAFKA_TOPICS := docker compose exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092
KAFKA_GRUPOS := docker compose exec -T kafka /opt/kafka/bin/kafka-consumer-groups.sh --bootstrap-server kafka:9092
TOPICOS := ifood.pedidos ifood.pedidos.dlq padaria.pedidos.status padaria.vendas padaria.encomendas
N ?= 1

.PHONY: help deps deps-lock up down reset psql topics compilador build run worker tarefas sim sim-invalido \
        test smoke check interop-probes interop-fase0 interop-fase0-lock clean frontend frontend-dev \
        imagem docker-up docker-down docker-logs docker-sim docker-smoke cache-test venda-selection-test cache-http-smoke docker-cache-http-smoke resiliencia keepalive

help:
	@echo "make deps            instala os jars do deps.lock (confere SHA-256)"
	@echo "make deps-lock       resolve o POM em Docker e atualiza o lock"
	@echo "make up              sobe PostgreSQL, Redis, Kafka e Mailpit e cria os tópicos"
	@echo "make down            para todos os containers, inclusive os da aplicação (mantém os dados)"
	@echo "make reset           apaga os volumes, recria banco e tópicos"
	@echo "make psql            psql dentro do container"
	@echo "make compilador      prepara o compilador (imagem do GHCR + JDK) e mostra a versão"
	@echo "make build           compila web, worker, tarefas e simulador em target/"
	@echo "make run             serve o painel em http://127.0.0.1:8080"
	@echo "make frontend        gera JS e CSS estáticos com React"
	@echo "make frontend-dev    recompila o front ao editar (use junto com make run)"
	@echo "make worker          consome ifood.pedidos e grava no banco (Ctrl+C encerra)"
	@echo "make tarefas         entrega a outbox (Kafka + e-mail), lembretes e tarefas diárias"
	@echo "                     e-mails enviados: http://127.0.0.1:8025 (Mailpit)"
	@echo "make sim N=5         publica N pedidos simulados do iFood"
	@echo "make sim-invalido    publica uma mensagem malformada (vai para a DLQ)"
	@echo "make test            testes unitários (JVM, sem banco nem Kafka)"
	@echo "make cache-test      integração Redis + PostgreSQL: TTL, invalidação, rollback e locks"
	@echo "make venda-selection-test seleção JDBC do carrinho e equivalência da validação (tabela temporária)"
	@echo "make cache-http-smoke cache entre duas instâncias e corrida venda/fechamento"
	@echo "make resiliencia     carga HTTP e falhas numa stack Docker descartável (exige wrk)"
	@echo "make keepalive       compara Connection: keep-alive e close com prova de socket, CPU e RAM"
	@echo "make smoke           ponta a ponta: HTTP + login + Kafka + worker + banco"
	@echo "make check           test + smoke"
	@echo "make interop-probes  sondas dos limites da interop Java (target/interop/)"
	@echo "make interop-fase0   sonda HikariCP, Flyway, Micrometer e OpenTelemetry"
	@echo ""
	@echo "Aplicação em containers (perfil app do docker-compose.yml):"
	@echo "make imagem          compila os binários e monta a imagem randon-cljn-app"
	@echo "make docker-up       sobe infraestrutura, web, worker e tarefas; painel em"
	@echo "                     http://127.0.0.1:8080 (WEB_PORTA muda a porta)"
	@echo "make docker-logs     acompanha os logs de web, worker e tarefas"
	@echo "make docker-sim N=5  publica N pedidos simulados a partir de um container"
	@echo "make docker-down     para web, worker e tarefas (mantém a infraestrutura)"
	@echo "make docker-smoke    o smoke com cada binário num container descartável"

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
	docker compose exec postgres psql -U padaria -d padaria

topics:
	@for t in $(TOPICOS); do \
	  $(KAFKA_TOPICS) --create --if-not-exists --topic $$t --partitions 3 --replication-factor 1; \
	done
	@$(KAFKA_TOPICS) --list

frontend/node_modules/.package-lock.json: frontend/package.json frontend/package-lock.json
	npm --prefix frontend ci --no-audit --no-fund

frontend: frontend/node_modules/.package-lock.json
	npm --prefix frontend run build

frontend-dev: frontend/node_modules/.package-lock.json
	npm --prefix frontend run dev

compilador:
	@echo "CLJN=$(CLJN)"
	@$(CLJN) --help | head -1
	@$(if $(findstring clojure-native-docker.sh,$(CLJN)),grep -o 'ghcr.io/[^ ]*' docker/compilador.Dockerfile)

build: frontend $(WEB) $(WORKER) $(TAREFAS) $(SIM)

$(WEB): $(SOURCES) $(DEPS) $(COMPILADOR)
	$(call compilar,src/padaria/main.clj,$@)

$(WORKER): $(SOURCES) $(DEPS) $(COMPILADOR)
	$(call compilar,src/padaria/worker.clj,$@)

$(SIM): $(SOURCES) $(DEPS) $(COMPILADOR)
	$(call compilar,src/padaria/ifood_sim.clj,$@)

$(TAREFAS): $(SOURCES) $(DEPS) $(COMPILADOR)
	$(call compilar,src/padaria/tarefas.clj,$@)

run: frontend $(WEB)
	$(WEB)

worker: $(WORKER)
	$(WORKER)

tarefas: $(TAREFAS)
	$(TAREFAS)

sim: $(SIM)
	$(SIM) $(N)

sim-invalido: $(SIM)
	$(SIM) 1 --invalido

$(UNIT): $(SOURCES) $(TESTS) $(DEPS) $(COMPILADOR)
	$(call compilar,test/padaria/unit_test.clj,$@,--source-path test)

test: $(UNIT)
	$(UNIT)
	npm --prefix frontend test

$(CACHE_TEST): $(SOURCES) $(TESTS) $(DEPS) $(COMPILADOR)
	$(call compilar,test/padaria/cache_integration.clj,$@,--source-path test)

cache-test: $(CACHE_TEST)
	$(CACHE_TEST)

$(VENDA_SELECTION_TEST): $(SOURCES) $(TESTS) $(DEPS) $(COMPILADOR)
	$(call compilar,test/padaria/venda_selection_integration.clj,$@,--source-path test)

venda-selection-test: $(VENDA_SELECTION_TEST)
	$(VENDA_SELECTION_TEST)

cache-http-smoke: build
	python3 scripts/cache-http-smoke.py

docker-cache-http-smoke: imagem
	CACHE_HTTP_WEB=$(CURDIR)/scripts/em-container/padaria python3 scripts/cache-http-smoke.py

resiliencia: imagem
	python3 scripts/resiliencia.py

keepalive: imagem
	python3 scripts/resiliencia.py --cenarios comparar_conexoes --duracao 8 --saida target/keepalive-comparacao

smoke: build
	scripts/smoke.sh $(WEB) $(WORKER) $(SIM) $(TAREFAS)

check: test cache-test venda-selection-test cache-http-smoke smoke

# ---- Aplicação em containers. Os binários continuam vindo de `make build`
# (imagem do compilador); docker/app.Dockerfile os empacota com um JRE 21.
EM_CONTAINER := scripts/em-container
APP := web worker tarefas

imagem: build
	docker compose --profile app build

docker-up: imagem up
	docker compose --profile app up -d --wait $(APP)
	@echo "painel em http://127.0.0.1:$${WEB_PORTA:-8080}"

docker-down:
	docker compose --profile app rm --stop --force $(APP)

docker-logs:
	docker compose --profile app logs --follow $(APP)

docker-sim:
	$(EM_CONTAINER)/ifood-sim $(N)

# Mesmo roteiro de `make smoke`, com os binários em containers descartáveis.
# O smoke usa grupo Kafka próprio. As tarefas precisam estar paradas para
# que a verificação de entrega da outbox fique a cargo do processo do teste.
docker-smoke: imagem
	@if [ -n "$$(docker compose --profile app ps --quiet tarefas)" ]; then \
	  echo "docker-smoke: pare as tarefas em container (docker compose stop tarefas)" >&2; exit 1; \
	fi
	scripts/smoke.sh $(EM_CONTAINER)/padaria $(EM_CONTAINER)/padaria-worker \
	  $(EM_CONTAINER)/ifood-sim $(EM_CONTAINER)/padaria-tarefas

interop-probes: $(DEPS)
	CLJN=$(CLJN) scripts/interop-probes.sh

interop-fase0:
	CLJN=$(CLJN) scripts/interop-fase0.sh

interop-fase0-lock:
	PADARIA_DEPS_PERFIL=fase0 scripts/deps.sh --lock

clean:
	rm -rf target
