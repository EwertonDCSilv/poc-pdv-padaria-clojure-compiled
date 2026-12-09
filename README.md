# Poc: Pdv para padaria com Clojure compilado para nativo

**Clojure nativo na aplicação. Bibliotecas JVM nas integrações. React no navegador.**

Prova de conceito de um painel de gestão para uma padaria, com backend em
Clojure compilado para código nativo e interface estática em React. Inclui
cadastro de produtos, controle de estoque, usuários com papéis e pedidos do
iFood simulados, recebidos por eventos Kafka.

A proposta é combinar **código de aplicação nativo com bibliotecas prontas do
ecossistema JVM**: aproveitar JDBC, Kafka, Jackson e as APIs do Java, mantendo
a possibilidade de otimizar a parte da aplicação compilada para nativo.

Construído com o `clojure-native`, do projeto **clojure-compiler**:

<a href="https://ewertondcsilv.github.io/clojure-compiler/">
  <img src="docs/assets/clojure-native.svg" alt="clojure-native — compilador utilizado nesta POC" width="330" height="76">
</a>

- [Página do projeto clojure-compiler](https://ewertondcsilv.github.io/clojure-compiler/)
- [Código-fonte e documentação do compilador](https://github.com/EwertonDCSilv/clojure-compiler)

Este repositório contém a aplicação da padaria. O compilador é uma ferramenta
externa de build, fornecida pelo projeto acima.

[Telas](#telas-do-sistema) · [Começar](#como-rodar) · [Arquitetura](#arquitetura-em-execução) ·
[Pedidos e eventos](#fluxo-dos-pedidos) · [Testes](#testes) ·
[Rotas](#rotas) · [Limitações](LIMITACOES.md)

## O que a POC demonstra

| Área | O que é possível fazer |
|---|---|
| Produtos | Cadastrar, editar, buscar e acompanhar preços e estoque |
| Equipe | Autenticar usuários e separar permissões de administrador e atendente |
| Pedidos | Simular a chegada de pedidos, filtrar por status e acompanhar as etapas até a entrega |
| Eventos | Consumir Kafka em um worker separado, tratar duplicatas e enviar mensagens inválidas à DLQ |
| Interface | Operar pelo React com dados reais do backend, preservando as views HTML como alternativa |

O fluxo de iFood é uma **simulação local por eventos**, sem conexão com a API
comercial do serviço. O projeto também registra os limites encontrados ao usar
o compilador em uma aplicação com bibliotecas Java: [LIMITACOES.md](LIMITACOES.md).

## Telas do sistema

Capturas reais do sistema em execução local, com produtos e pedidos de
demonstração. As telas desktop foram capturadas em uma janela de 1440 × 1000;
a versão mobile, em 390 × 844. Clique nas imagens para abrir em tamanho maior.

### Produtos e estoque

Catálogo com busca, preços, saldo de estoque e ações de cadastro, edição e exclusão.

![Catálogo de produtos da padaria, com resumo de estoque e tabela de preços](docs/screenshots/produtos.png)

<details>
<summary>Login</summary>

Tela de acesso à conta da padaria.

![Tela de login com campos de e-mail e senha](docs/screenshots/login.png)

</details>

<details>
<summary>Pedidos recebidos pelo Kafka</summary>

Listagem filtrada por pedidos recebidos, com cliente, total, status e horário.

![Pedidos iFood de demonstração recebidos pelo worker, filtrados pelo status RECEBIDO](docs/screenshots/pedidos.png)

</details>

<details>
<summary>Detalhe de um pedido</summary>

Itens, quantidades, preços, taxa de entrega e ações disponíveis para um pedido confirmado.

![Detalhe de um pedido confirmado, com itens, total e ações de despacho e cancelamento](docs/screenshots/pedido-detalhe.png)

</details>

<details>
<summary>Visualização no celular</summary>

Cards de estoque e catálogo adaptados à tela pequena, com rolagem horizontal na tabela.

<a href="docs/screenshots/produtos-mobile.png">
  <img src="docs/screenshots/produtos-mobile.png" alt="Catálogo de produtos na versão mobile, com cards de estoque e menu recolhido" width="320">
</a>

</details>

Os arquivos originais estão em [`docs/screenshots/`](docs/screenshots/).

## Código nativo e interoperabilidade com a JVM

O código Clojure da aplicação é compilado antecipadamente (AOT) para
executáveis nativos: servidor web, worker e simulador. O servidor HTTP e o
runtime das operações nativas fazem parte desses executáveis.

```mermaid
flowchart LR
    Clojure["Código Clojure<br/>src/padaria"] --> Compiler["clojure-native<br/>build --jvm-interop"]
    Compiler --> Web["target/padaria<br/>Servidor web"]
    Compiler --> Worker["target/padaria-worker<br/>Consumidor Kafka"]
    Compiler --> Sim["target/ifood-sim<br/>Simulador de pedidos"]
    React["React + CSS<br/>frontend/src"] --> Esbuild["esbuild"]
    Esbuild --> Assets["frontend/dist<br/>JS e CSS estáticos"]
    Assets -. "servidos em /assets/" .-> Web

    classDef native fill:#e8f4ec,stroke:#175e48,color:#163e31
    class Compiler,Web,Worker,Sim native
```

O compilador participa do **build**. Os executáveis gerados atendem HTTP ou
processam eventos; cada processo que usa bibliotecas Java carrega sua própria JVM.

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

## Arquitetura em execução

O navegador acessa um único servidor. Ele entrega os arquivos estáticos do
React e as respostas HTML ou JSON das rotas da aplicação. PostgreSQL e Kafka
são serviços separados, executados pelo Docker Compose.

```mermaid
flowchart TB
    Browser["Navegador<br/>React"]

    subgraph WebProcess["Processo web"]
        NativeWeb["HTTP, rotas e código Clojure<br/>Execução nativa"]
        JvmWeb["Ponte JVM sob demanda<br/>JDBC, Kafka, Jackson e JCA"]
        NativeWeb --> JvmWeb
    end

    subgraph WorkerProcess["Processo worker"]
        NativeWorker["Laço de consumo e regras Clojure<br/>Execução nativa"]
        JvmWorker["Ponte JVM sob demanda<br/>Kafka, JDBC, Jackson e BigDecimal"]
        NativeWorker --> JvmWorker
    end

    Browser <-->|"HTTP · 127.0.0.1:8080<br/>HTML, JS, CSS e JSON"| NativeWeb
    JvmWeb -->|JDBC| Postgres[(PostgreSQL)]
    JvmWeb -->|"Publicação de pedidos e status"| Kafka["Kafka"]
    Kafka -->|"Consumo de ifood.pedidos"| JvmWorker
    JvmWorker -->|"JDBC · transações"| Postgres
    JvmWorker -->|"Status e mensagens inválidas"| Kafka

    classDef native fill:#e8f4ec,stroke:#175e48,color:#163e31
    classDef java fill:#fff4de,stroke:#b7791f,color:#6b4d16
    class NativeWeb,NativeWorker native
    class JvmWeb,JvmWorker java
```

O worker fica fora do processo HTTP porque o servidor nativo é síncrono e
single-thread. Isso permite consumir eventos enquanto o painel atende requisições.

### Tecnologias utilizadas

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

### 1. Preparar e iniciar o painel

```bash
git clone https://github.com/EwertonDCSilv/poc-pdv-padaria-clojure-compiled.git
cd poc-pdv-padaria-clojure-compiled

make deps        # baixa os jars para lib/ e confere o SHA-1
make up          # PostgreSQL (127.0.0.1:5544) e Kafka (127.0.0.1:9094), mais os tópicos
make run         # painel em http://127.0.0.1:8080
```

Se o compilador estiver em outro local, substitua o último comando por
`make CLJN=/caminho/clojure-native run`. Passe o mesmo `CLJN` aos outros
comandos que compilam binários.

### 2. Consumir os pedidos

Em outro terminal, na raiz do projeto:

```bash
make worker
```

### 3. Simular e acompanhar

Em um terceiro terminal:

```bash
make sim N=5
```

Abra **http://127.0.0.1:8080**. Na primeira execução, o servidor cria o
administrador `admin@padaria.local` com a senha `padaria123`. Você pode definir
`ADMIN_EMAIL` e `ADMIN_SENHA` antes da criação inicial para usar outras credenciais.

Na tela **Pedidos iFood**, o botão **Simular pedido** também publica um evento.
A listagem consulta o backend a cada cinco segundos enquanto está visível.
O worker precisa estar ativo para gravar os pedidos recebidos.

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

## Testes

```bash
make test           # testes Clojure compilados + testes do transporte JSON do front
make smoke          # HTTP, JSON, login, permissões, CRUD, Kafka, worker e banco
make check          # test + smoke
make interop-probes # sondas da ponte JVM; relatório em target/interop/relatorio.txt
```

`make test` dispensa PostgreSQL e Kafka, mas usa o JDK nas chamadas Java.
`make smoke` exige os serviços de `make up` e inicia seu próprio worker;
pare um worker manual antes de rodá-lo, pois ambos usam o mesmo grupo consumidor.
Para rodar só os testes do front: `npm --prefix frontend test`.

## Configuração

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

```mermaid
sequenceDiagram
    autonumber
    participant S as Simulador ou painel
    participant K as Kafka
    participant W as Worker nativo + JVM
    participant DB as PostgreSQL

    S->>K: PLACED em ifood.pedidos
    K->>W: Lote de eventos via poll
    W->>W: Validar JSON, itens e totais
    alt Mensagem inválida
        W->>K: Erros e mensagem original em ifood.pedidos.dlq
    else Mensagem válida
        W->>DB: Transação de pedido, itens e estoque
        alt Pedido novo
            DB-->>W: Identificador do pedido
            W->>K: RECEBIDO em padaria.pedidos.status
        else ifood_id já registrado
            DB-->>W: Duplicata ignorada
        end
    end
    Note over W,K: Confirmar offsets somente após<br/>o sucesso do lote inteiro
    W->>K: Commit dos offsets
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

### Estados de um pedido

```mermaid
stateDiagram-v2
    [*] --> RECEBIDO: Pedido gravado
    RECEBIDO --> CONFIRMADO: Confirmar
    CONFIRMADO --> DESPACHADO: Despachar
    DESPACHADO --> ENTREGUE: Entregar
    RECEBIDO --> CANCELADO: Cancelar e devolver estoque
    CONFIRMADO --> CANCELADO: Cancelar e devolver estoque
    ENTREGUE --> [*]
    CANCELADO --> [*]
```

Uma falha de banco ou de publicação pelo worker interrompe o processamento
sem confirmar o lote. No reprocessamento, a chave única evita uma segunda
gravação do mesmo pedido. A entrega de eventos de status tem limitações
próprias, descritas em [LIMITACOES.md](LIMITACOES.md#10-limitações-da-aplicação-escopo-não-do-compilador).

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
| GET | `/produtos/novo` | logado | formulário de criação |
| POST | `/produtos` | logado | criação (422 com erros) |
| GET | `/produtos/:id`, `/produtos/:id/editar` | logado | detalhe e edição |
| POST | `/produtos/:id` | logado | atualiza |
| POST | `/produtos/:id/excluir` | admin | exclui |
| GET | `/pedidos?status=` | logado | painel com filtro e contagem por status |
| POST | `/pedidos/simular` | logado | publica um pedido de teste no Kafka |
| GET | `/pedidos/:id` | logado | detalhe com itens e ações |
| POST | `/pedidos/:id/status` | logado | `acao=confirmar\|despachar\|entregar\|cancelar&de=STATUS` |
| GET | `/usuarios` | admin | lista de usuários |
| GET | `/usuarios/novo` | admin | formulário de criação |
| POST | `/usuarios` | admin | criação (422 com erros) |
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
docs/assets/               marca do compilador e referência da sua origem
```

`target/`, `lib/`, `frontend/dist/` e `node_modules/` são gerados localmente e
ficam fora do Git. Código, esquema SQL, `deps.txt` e `package-lock.json` são
versionados para permitir reconstruir o projeto.

A marca do compilador acima reproduz o cabeçalho da página oficial; sua origem
está registrada em [docs/assets/README.md](docs/assets/README.md).
