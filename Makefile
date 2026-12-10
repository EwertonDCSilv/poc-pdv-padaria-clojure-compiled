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
SOURCES := $(shell find src -name '*.clj')
TESTS := $(shell find test -name '*.clj')

# compilar ENTRADA SAÍDA [--source-path extra]
compilar = mkdir -p target && $(CLJN) build $(1) -o $(2) --source-path src $(3) \
  --jvm-interop --jvm-classpath "$(CP)"

KAFKA_TOPICS := docker compose exec -T kafka /opt/kafka/bin/kafka-topics.sh --bootstrap-server kafka:9092
TOPICOS := ifood.pedidos ifood.pedidos.dlq padaria.pedidos.status padaria.vendas padaria.encomendas
N ?= 1

.PHONY: help deps up down reset psql topics compilador build run worker tarefas sim sim-invalido \
        test smoke check interop-probes clean frontend frontend-dev

help:
	@echo "make deps            baixa os jars de deps.txt (confere SHA-1)"
	@echo "make up              sobe PostgreSQL, Kafka e Mailpit (docker compose) e cria os tópicos"
	@echo "make down            para os containers (mantém os dados)"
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
	@echo "make smoke           ponta a ponta: HTTP + login + Kafka + worker + banco"
	@echo "make check           test + smoke"
	@echo "make interop-probes  sondas dos limites da interop Java (target/interop/)"

deps: $(DEPS)

$(DEPS): deps.txt scripts/deps.sh
	scripts/deps.sh
	touch $@

up:
	docker compose up -d --wait
	$(MAKE) topics

down:
	docker compose down

reset:
	docker compose down -v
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

smoke: build
	scripts/smoke.sh $(WEB) $(WORKER) $(SIM) $(TAREFAS)

check: test smoke

interop-probes: $(DEPS)
	CLJN=$(CLJN) scripts/interop-probes.sh

clean:
	rm -rf target
