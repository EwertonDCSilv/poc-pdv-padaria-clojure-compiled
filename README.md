# poc-pdv-padaria-clojure-compiled

Prova de conceito de um painel de gestão para uma padaria, com backend em
Clojure compilado para código nativo e interface estática em React. Inclui
cadastro de produtos, controle de estoque, usuários com papéis e pedidos do
iFood simulados, recebidos por eventos Kafka.

A proposta é combinar **código de aplicação nativo com bibliotecas prontas do
ecossistema JVM**: aproveitar JDBC, Kafka, Jackson e as APIs do Java, mantendo
a possibilidade de otimizar a parte da aplicação compilada para nativo.

O compilador usado é o `clojure-native`, do projeto **clojure-compiler**:

- [Página do projeto clojure-compiler](https://ewertondcsilv.github.io/clojure-compiler/)
- [Código-fonte e documentação do compilador](https://github.com/EwertonDCSilv/clojure-compiler)

Este repositório contém a aplicação da padaria. O compilador é uma ferramenta
externa de build, fornecida pelo projeto acima.

## Código nativo e interoperabilidade com a JVM

O código Clojure da aplicação é compilado antecipadamente (AOT) para
executáveis nativos: servidor web, worker e simulador. O servidor HTTP e o
runtime das operações nativas fazem parte desses executáveis.

Assim como Clojure na JVM permite usar bibliotecas Java existentes, esta POC
reaproveita componentes prontos em vez de reimplementar drivers de banco,
clientes Kafka, JSON ou criptografia. Aqui, as chamadas Java atravessam a
ponte `--jvm-interop`: o binário carrega uma JVM no próprio processo, sob
demanda, para executar essas bibliotecas.

| Executado nativamente | Executado na JVM pela ponte |
|---|---|
| Código Clojure compilado da aplicação e servidor HTTP | Driver PostgreSQL/JDBC e clientes Kafka |
| Operações e estruturas de dados suportadas pelo runtime nativo | Jackson, APIs criptográficas da JCA, `BigDecimal` e `java.time` |

**Nesta POC, o JDK continua necessário em execução**, porque a aplicação usa
essas bibliotecas Java. A compilação nativa do código Clojure não transforma
os jars em código nativo nem elimina essa dependência.

### Possibilidade de otimização nativa

Essa separação permite trabalhar no código compilado para nativo e avaliar
suas otimizações, mantendo as integrações já disponíveis na JVM. O compilador
oferece `--opt-level none`, `speed` e `speed-and-size`; o build deste projeto
usa o padrão `none`. Os modos otimizados são opt-in, conforme a
[documentação da master do compilador](https://github.com/EwertonDCSilv/clojure-compiler/blob/master/docs/usage.md#comandos).

Essas opções atuam na parte nativa. O desempenho das bibliotecas Java segue
o funcionamento da JVM, e a ponte também tem um custo. Esta POC demonstra a
integração; ganhos de desempenho precisam ser medidos para cada carga.

O que o compilador não suportou, e como o projeto contornou cada caso, está
em [LIMITACOES.md](LIMITACOES.md).

## Peças

| Peça | Tecnologia |
|---|---|
| HTTP | Servidor nativo do runtime (`http-server-open/accept/respond/close`), chamado diretamente, sem Pedestal |
| Banco | PostgreSQL 16 em Docker, via JDBC (`org.postgresql` 42.7.4) |
| Eventos | Kafka 3.9 (KRaft) em Docker, via `kafka-clients` 3.9.0 |
| JSON | Jackson 2.18 (parser streaming e `JsonNodeFactory`) |
| Senhas | PBKDF2-HMAC-SHA256 da JCA, `SecureRandom` e `HexFormat` |
| Dinheiro e datas | `BigDecimal`, `NumberFormat` pt-BR e `java.time` |
| Interface | React 19 + CSS responsivo, compilados em arquivos estáticos com esbuild |

As bibliotecas Java rodam numa JVM que o binário carrega na primeira chamada
Java, pela ponte `build --jvm-interop`. Os jars estão listados com SHA-1 em
`deps.txt`.

## Requisitos

- O binário `clojure-native`, com suporte a `--jvm-interop`, obtido conforme
  a [documentação do compilador](https://github.com/EwertonDCSilv/clojure-compiler/blob/master/docs/usage.md).
  Informe seu caminho com `make CLJN=/caminho/clojure-native run` e nos demais
  alvos que compilam. O caminho padrão do Makefile é
  `~/github/clojure-compiled/target/release/clojure-native`.
- JDK 21. É necessário no build e, via `JAVA_HOME`, também na execução.
- Docker com Compose v2, `curl` e `make`.
- Node.js 20+ e npm para compilar o front.

## Como rodar

```bash
git clone https://github.com/EwertonDCSilv/poc-pdv-padaria-clojure-compiled.git
cd poc-pdv-padaria-clojure-compiled

make deps        # baixa os jars para lib/ e confere o SHA-1
make up          # PostgreSQL (127.0.0.1:5544) e Kafka (127.0.0.1:9094), mais os tópicos
make run         # painel em http://127.0.0.1:8080
make worker      # em outro terminal: consome os pedidos do iFood
make sim N=5     # em outro terminal: publica 5 pedidos simulados
```

`make run` e `make build` também instalam as dependências do front e geram
`frontend/dist/app.js` e `app.css`. Execute os comandos na raiz do projeto;
o servidor entrega esses arquivos em `/assets/`. Node só é necessário no build.

### Interface React

O visual usa como referência o [exemplo de menu lateral do Flowbite React](https://flowbite-react.com/docs/components/sidebar),
adaptado com CSS próprio, sem instalar a biblioteca de componentes. Tem menu
lateral com a seção ativa, resumo de estoque, tabelas com rolagem em telas
pequenas e uma tela de login própria. Os arquivos, fontes do sistema e ícones
SVG são locais; a interface não usa CDN.

React renderiza login, produtos, usuários e pedidos a partir dos dados reais
entregues pelas mesmas rotas do backend. Requisições com `Accept: application/json`
recebem `{pagina, usuario, dados}`; o navegador envia os formulários com `fetch`
e mantém a sessão no cookie `HttpOnly`. A navegação, busca, criação, edição,
exclusão e mudanças de status atualizam a tela sem recarregar a página. Os
papéis, a validação dos campos, as categorias e as ações possíveis de um pedido
continuam definidos no Clojure. Erros 401, 403, 404 e 422 também têm respostas JSON.

O HTML das views existentes é mantido como alternativa para acesso sem JavaScript.
A aplicação React não reaproveita nem injeta esse HTML: as telas são componentes
em `frontend/src/pages.jsx`. Não há um segundo servidor ou configuração de CORS.

Edite `frontend/src/app.jsx` e `frontend/src/app.css`. Durante o desenvolvimento,
rode `make frontend-dev` junto com `make run` e atualize o navegador após editar.

Na primeira execução, o web cria o administrador `admin@padaria.local`, com a
senha `padaria123`. Para usar outras credenciais, defina `ADMIN_EMAIL` e
`ADMIN_SENHA` antes de rodar.

Para testar:

```bash
npm --prefix frontend test  # transporte JSON do front (sem dependências de teste)
make test             # verificações unitárias (usa a JVM; dispensa banco e Kafka)
make smoke            # ponta a ponta: HTTP, JSON, login, papéis, Kafka, worker, banco
make check            # os dois
make interop-probes   # sondas dos limites da interop Java -> target/interop/relatorio.txt
```

Variáveis de ambiente e valores padrão:

| Variável | Padrão |
|---|---|
| `PORT` | `8080` |
| `DB_URL` | `jdbc:postgresql://127.0.0.1:5544/padaria` |
| `DB_USER` / `DB_PASSWORD` | `padaria` |
| `KAFKA_BOOTSTRAP` | `127.0.0.1:9094` |
| `ADMIN_EMAIL` / `ADMIN_SENHA` | `admin@padaria.local` / `padaria123` |
| `WORKER_MAX_CICLOS` | sem limite (o worker encerra após n polls de 1 s) |

Ao rodar os binários fora do `make`, exporte `LC_NUMERIC=C.UTF-8`. O motivo
está em [LIMITACOES.md](LIMITACOES.md#7-locale).

## Fluxo dos pedidos

```text
iFood (simulado)                 worker                              web
ifood-sim / POST /pedidos/simular
      │ JSON PLACED
      ▼
 ifood.pedidos ──poll──► valida (BigDecimal) ──► INSERT … ON CONFLICT DO NOTHING
      │                     │ inválido                │ novo
      │                     ▼                         ▼
      │             ifood.pedidos.dlq      padaria.pedidos.status ◄── POST /pedidos/:id/status
      └── commit dos offsets só depois do lote gravado (at-least-once)
```

- **Recebimento.** O worker é um processo separado, porque o servidor HTTP é
  single-thread e a ponte não aceita callbacks. Ele lê `ifood.pedidos`, valida
  o evento e recalcula os totais com `BigDecimal`. Um total divergente é
  rejeitado. O pedido, os itens e a baixa de estoque são gravados numa única
  transação.
- **Idempotência.** `ifood_id` é `UNIQUE`, então reprocessar o tópico desde o
  início não duplica pedidos.
- **Mensagens inválidas.** JSON malformado ou evento incompleto vai para
  `ifood.pedidos.dlq`, com os erros e a mensagem original.
- **Status.** RECEBIDO → CONFIRMADO → DESPACHADO → ENTREGUE. O cancelamento é
  permitido em RECEBIDO ou CONFIRMADO e devolve o estoque. O `UPDATE` exige o
  status anterior (controle otimista); um clique concorrente vira "conflito".
  Cada mudança publica `{"orderId","status","at"}` em
  `padaria.pedidos.status`.

## Usuários e acesso

| Papel | Pode |
|---|---|
| `atendente` | Listar, criar e editar produtos; ver, simular e mudar o status de pedidos |
| `admin` | Tudo o que o atendente pode, mais excluir produtos e criar ou excluir usuários |

- **Sessão.** É um token aleatório de 32 bytes (hex), guardado na tabela
  `sessoes` com validade de 8 h. O cookie `padaria_sessao` é `HttpOnly`,
  `SameSite=Lax`.
- **Senhas.** São guardadas como
  `pbkdf2-sha256$120000$sal$hash`. A comparação é em tempo constante, e
  quando o e-mail não existe o hash é calculado mesmo assim, para não revelar
  isso pelo tempo de resposta.
- **Respostas de acesso.** Rota protegida sem sessão responde 303 para
  `/login?proximo=…`. Papel insuficiente responde 403. Um e-mail duplicado é
  detectado pelo SQLState 23505.

## Rotas

| Método | Caminho | Acesso | Ação |
|---|---|---|---|
| GET | `/health` | público | `ok` se o banco responde, senão 503 |
| GET/POST | `/login` | público | formulário e autenticação |
| POST | `/logout` | público | encerra a sessão |
| GET | `/produtos?q=` | logado | lista com busca |
| GET/POST | `/produtos/novo`, `/produtos` | logado | criação (422 com erros) |
| GET | `/produtos/:id`, `/produtos/:id/editar` | logado | detalhe e edição |
| POST | `/produtos/:id` | logado | atualiza |
| POST | `/produtos/:id/excluir` | admin | exclui |
| GET | `/pedidos?status=` | logado | painel com filtro e contagem por status |
| POST | `/pedidos/simular` | logado | publica um pedido de teste no Kafka |
| GET | `/pedidos/:id` | logado | detalhe com itens e ações |
| POST | `/pedidos/:id/status` | logado | `acao=confirmar\|despachar\|entregar\|cancelar&de=STATUS` |
| GET/POST | `/usuarios`, `/usuarios/novo` | admin | lista e criação |
| POST | `/usuarios/:id/excluir` | admin | exclui (não permite excluir a si mesmo) |

Exemplo com `curl`:

```bash
curl -s -c /tmp/padaria.cookies -o /dev/null -w '%{http_code}\n' \
  --data-urlencode email=admin@padaria.local --data-urlencode senha=padaria123 \
  http://127.0.0.1:8080/login
curl -s -b /tmp/padaria.cookies -X POST -o /dev/null -w '%{redirect_url}\n' \
  http://127.0.0.1:8080/pedidos/simular
curl -s -b /tmp/padaria.cookies http://127.0.0.1:8080/pedidos | grep -o 'tag [A-Z]*' | sort | uniq -c
```

## Estrutura

```text
src/padaria/
  main.clj                 binário web: config, admin inicial, servidor
  worker.clj               binário worker: consumidor Kafka -> banco
  ifood_sim.clj            binário simulador: publica pedidos (ou um inválido)
  config.clj               variáveis de ambiente
  routes.clj               rotas com nível de acesso, sessão por cookie
  http/                    servidor nativo, roteador, requisição/cookies, respostas
  controller/              produtos, usuarios (login/admin), pedidos
  model/                   produto, usuario (validação e autorização), pedido (evento e estados)
  repository/              SQL de produtos, usuários/sessões e pedidos
  view/                    HTML (layout, produtos, usuarios, pedidos)
  db/postgres.clj          adaptador JDBC: linhas viram mapas, transações, SQLState
  kafka.clj                produtor e consumidor (Properties, poll, commitSync)
  eventos.clj              produtor preguiçoso compartilhado pelo processo
  ifood.clj                tópicos, evento simulado, processamento e DLQ
  json.clj                 Jackson: leitura streaming e escrita por JsonNode
  seguranca.clj            PBKDF2, tokens, comparação em tempo constante
  formato.clj              moeda pt-BR e datas no fuso de São Paulo
frontend/
  src/app.jsx              layout React, navegação e envio de formulários
  src/pages.jsx            telas de login, produtos, usuários e pedidos
  src/api.js               transporte JSON com a sessão existente
  src/app.css              estilos responsivos compartilhados
  dist/                    JS e CSS gerados (fora do Git)
test/padaria/              testes por área e verificador mínimo (sem clojure.test)
interop/                   sondas dos limites da interop Java
scripts/                   deps.sh, smoke.sh, interop-probes.sh
db/init.sql                esquema e dados iniciais
```
