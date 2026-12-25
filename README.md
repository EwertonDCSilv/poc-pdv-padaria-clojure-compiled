# Poc: Pdv para padaria com Clojure compilado para nativo

**Clojure nativo na aplicação. Bibliotecas JVM nas integrações. React no navegador.**

Prova de conceito de um sistema de gestão para uma padaria, com backend em
Clojure compilado para código nativo e interface estática em React. Cobre o
dia de uma rede de padarias: lojas e terminais de caixa, PDV com PIX,
promoções e CPF na nota, livro de estoque, encomendas com aviso ao cliente por
e-mail, pedidos do iFood simulados por eventos Kafka, relatórios com exportação
CSV, auditoria, usuários com papéis e métricas para monitoramento.

A proposta é combinar **código de aplicação nativo com bibliotecas prontas do
ecossistema JVM**: aproveitar JDBC, Kafka, Jackson, zxing, Jakarta Mail,
Caelum Stella e as APIs do Java, mantendo
a possibilidade de otimizar a parte da aplicação compilada para nativo.

Construído com o `clojure-native`, do projeto **clojure-compiler**:

<a href="https://ewertondcsilv.github.io/clojure-compiler/">
  <img src="docs/assets/clojure-native.svg" alt="clojure-native — compilador utilizado nesta POC" width="330" height="76">
</a>

- [Página do projeto clojure-compiler](https://ewertondcsilv.github.io/clojure-compiler/)
- [Código-fonte e documentação do compilador](https://github.com/EwertonDCSilv/clojure-compiler)

Este repositório contém a aplicação da padaria. O compilador é uma ferramenta
externa de build, fornecida pelo projeto acima.

> [!TIP]
> **Novo no PDV: rede de lojas, promoções e CPF na nota.** Cada loja tem
> terminais de caixa próprios, e o painel compara as vendas do dia por loja.
> O PDV aplica sozinho promoções "leve 3, pague 2" e descontos por horário,
> aceita CPF na nota (validado e mascarado no cupom) e bloqueia o login após
> 5 senhas erradas. `/ready` e `/metrics` (formato Prometheus) dão prontidão e
> métricas para monitoramento. Veja [Operação do dia](#operação-do-dia).

> [!TIP]
> **A aplicação também roda em containers.** `make docker-up` sobe o
> painel, o worker e as tarefas em containers, junto com PostgreSQL, Kafka e
> Mailpit, sem Java no host. O painel abre em http://127.0.0.1:8080, e o smoke
> completo passa em uma stack isolada de containers (`make docker-smoke`). Veja
> [Rodar em containers](#rodar-em-containers).

[Telas](#telas-do-sistema) · [Começar](#como-rodar) · [Containers](#rodar-em-containers) ·
[Arquitetura](#arquitetura-em-execução) ·
[Operação do dia](#operação-do-dia) · [Pedidos e eventos](#fluxo-dos-pedidos) · [Testes](#testes) ·
[Rotas](#rotas) · [Limitações](LIMITATIONS.md)

## O que a POC demonstra

| Área | O que é possível fazer |
|---|---|
| Painel | Ver o dia num relance: vendas do balcão e do iFood, vendas por loja, caixas abertos na rede, encomendas de hoje e de amanhã, produtos abaixo do mínimo e situação das integrações |
| Rede de lojas | Cadastrar lojas (CNPJ validado, região, endereço, fuso e horário) e terminais de caixa. Cada terminal tem o seu caixa, e cada venda fica ligada à loja |
| Caixa (PDV) | Escolher o terminal, abrir o caixa com fundo de troco, vender com promoções automáticas, desconto manual e CPF na nota em quatro formas de pagamento, gerar o PIX "copia e cola" com QR Code, lançar sangria e suprimento e fechar com conferência da gaveta |
| Promoções | Cadastrar "leve X, pague Y" por produto e descontos percentuais por faixa de horário (produto, categoria ou venda toda), com vigência por data, e ativá-las ou desativá-las |
| Produtos e estoque | Cadastrar, editar e buscar produtos. O estoque é de cada loja; cada entrada, perda, ajuste, venda e estorno fica num livro de movimentos da loja, com estoque mínimo por produto |
| Encomendas | Agendar bolos e salgados com sinal, acompanhar a produção e avisar o cliente por e-mail na confirmação, na véspera e quando a encomenda fica pronta |
| Pedidos iFood | Simular a chegada de pedidos, filtrar por status e acompanhar as etapas até a entrega |
| Gestão | Consultar relatórios por período com gráficos, exportar as vendas em CSV, receber o resumo do dia por e-mail e consultar a auditoria |
| Equipe | Autenticar usuários, bloquear o e-mail por 15 min após 5 senhas erradas, separar permissões de administrador e atendente e trocar a própria senha |
| Operação | Expor prontidão (`/ready`: banco, versão do esquema e outbox) e métricas no formato Prometheus (`/metrics`: requisições por rota, latência, caixas abertos, vendas, outbox e pedidos) |
| Eventos e e-mail | Consumir Kafka num worker separado, enviar mensagens inválidas à DLQ e publicar eventos e e-mails por uma outbox transacional |
| Interface | Operar por um front React separado, com rotas próprias, sobre uma API REST JSON (`/api`) que não conhece telas |

O fluxo de iFood é uma **simulação local por eventos**, sem conexão com a API
comercial do serviço. O projeto também registra os limites encontrados ao usar
o compilador em uma aplicação com bibliotecas Java: [LIMITATIONS.md](LIMITATIONS.md).

## Telas do sistema

Capturas reais do sistema em execução local, com produtos e pedidos de
demonstração. As telas desktop foram capturadas em uma janela de 1440 × 1000;
a versão mobile, em 390 × 844. Clique nas imagens para abrir em tamanho maior.

### Painel do dia

Vendas do balcão e do iFood, caixa aberto, encomendas de hoje e de amanhã,
produtos para repor, mais vendidos e situação da outbox.

![Painel do dia com vendas, caixa aberto, encomendas, reposição de estoque e mais vendidos](docs/screenshots/dashboard.png)

### Caixa (PDV)

Catálogo por categoria, venda atual com desconto e forma de pagamento,
últimas vendas e conferência do caixa.

![Caixa aberto com catálogo, venda atual, últimas vendas e conferência da gaveta](docs/screenshots/register.png)

<details>
<summary>Venda PIX</summary>

BR Code "copia e cola" com QR Code, itens da venda e confirmação do
recebimento pelo operador.

![Venda PIX pendente com QR Code, código copia e cola e itens](docs/screenshots/sale-pix.png)

</details>

<details>
<summary>Relatórios</summary>

Indicadores do período, faturamento por dia (balcão e iFood), vendas por hora,
formas de pagamento, mais vendidos e exportação CSV.

![Relatórios com indicadores, gráficos de faturamento e formas de pagamento](docs/screenshots/reports.png)

</details>

<details>
<summary>Encomendas</summary>

Agenda por dia de retirada, com sinal, saldo e filtros por status.

![Agenda de encomendas para amanhã com valores, saldo e status](docs/screenshots/preorders.png)

</details>

<details>
<summary>Produtos e estoque</summary>

Catálogo com busca, preços, saldo de estoque e ações de cadastro, edição e exclusão.

![Catálogo de produtos da padaria, com resumo de estoque e tabela de preços](docs/screenshots/products.png)

</details>

<details>
<summary>Login</summary>

Tela de acesso à conta da padaria.

![Tela de login com campos de e-mail e senha](docs/screenshots/login.png)

</details>

<details>
<summary>Pedidos recebidos pelo Kafka</summary>

Listagem filtrada por pedidos recebidos, com cliente, total, status e horário.

![Pedidos iFood de demonstração recebidos pelo worker, filtrados pelo status RECEBIDO](docs/screenshots/orders.png)

</details>

<details>
<summary>Detalhe de um pedido</summary>

Itens, quantidades, preços, taxa de entrega e ações disponíveis para um pedido confirmado.

![Detalhe de um pedido confirmado, com itens, total e ações de despacho e cancelamento](docs/screenshots/order-detail.png)

</details>

<details>
<summary>Visualização no celular</summary>

Cards de estoque e catálogo adaptados à tela pequena, com rolagem horizontal na tabela.

<a href="docs/screenshots/products-mobile.png">
  <img src="docs/screenshots/products-mobile.png" alt="Catálogo de produtos na versão mobile, com cards de estoque e menu recolhido" width="320">
</a>

</details>

Os arquivos originais estão em [`docs/screenshots/`](docs/screenshots/).

## Código nativo e interoperabilidade com a JVM

O código Clojure da aplicação é compilado antecipadamente (AOT) para
executáveis nativos: servidor web, worker, tarefas e simulador. O servidor HTTP e o
runtime das operações nativas fazem parte desses executáveis.

```mermaid
flowchart LR
    Clojure["Código Clojure<br/>src/bakery"] --> Compiler["clojure-native na imagem Docker<br/>build --jvm-interop"]
    Compiler --> Web["target/bakery<br/>Servidor web"]
    Compiler --> Worker["target/bakery-worker<br/>Consumidor Kafka"]
    Compiler --> Jobs["target/bakery-jobs<br/>Outbox, e-mails e rotinas"]
    Compiler --> Sim["target/ifood-sim<br/>Simulador de pedidos"]
    React["React + CSS<br/>frontend/src"] --> Esbuild["esbuild"]
    Esbuild --> Assets["frontend/dist<br/>JS e CSS estáticos"]
    Assets -. "servidos pelo nginx<br/>(ou make frontend-dev)" .-> Front["Painel React<br/>fala com /api"]
    Front -. "JSON" .-> Web

    classDef native fill:#e8f4ec,stroke:#175e48,color:#163e31
    class Compiler,Web,Worker,Jobs,Sim native
```

O compilador participa do **build**: por padrão, roda num container da imagem
publicada no GHCR (veja [Compilador](#compilador)). Os executáveis gerados
rodam no host, atendem HTTP ou processam eventos; cada processo que usa
bibliotecas Java carrega sua própria JVM.

Assim como Clojure na JVM permite usar bibliotecas Java existentes, esta POC
reaproveita componentes prontos em vez de reimplementar drivers de banco,
clientes Kafka, JSON, QR Code, e-mail ou criptografia. Aqui, as chamadas Java atravessam a
ponte `--jvm-interop`: o binário carrega uma JVM no próprio processo, sob
demanda, para executar essas bibliotecas.

| Executado nativamente | Executado na JVM pela ponte |
|---|---|
| Código Clojure compilado da aplicação e servidor HTTP | Driver PostgreSQL/JDBC e clientes Kafka |
| Operações e estruturas de dados suportadas pelo runtime nativo | Jackson, APIs criptográficas da JCA, `BigDecimal` e `java.time` |
| Regras de caixa, encomendas, relatórios e o CRC16 do PIX | zxing (QR Code) e Jakarta Mail (SMTP) |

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

O navegador abre o painel React, servido à parte (nginx no Compose ou
`make frontend-dev` no desenvolvimento), no mesmo endereço que repassa `/api`
para o servidor Clojure. O servidor é só uma API JSON: não entrega HTML,
estáticos nem redirects, e o React decide a navegação. PostgreSQL, Kafka e
Mailpit são serviços separados, executados pelo Docker Compose. Os processos
web, worker e tarefas rodam no host ou, com `make docker-up`, como containers
do mesmo Compose ([Rodar em containers](#rodar-em-containers)).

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

    subgraph JobsProcess["Processo jobs"]
        NativeJobs["Outbox, lembretes e rotinas diárias<br/>Execução nativa"]
        JvmJobs["Ponte JVM sob demanda<br/>JDBC, Kafka e Jakarta Mail"]
        NativeJobs --> JvmJobs
    end

    Browser <-->|"HTTP · /api · JSON"| NativeWeb
    JvmWeb -->|"JDBC · mudança + outbox<br/>na mesma transação"| Postgres[(PostgreSQL)]
    JvmWeb -->|"Pedido simulado"| Kafka["Kafka"]
    Kafka -->|"Consumo de ifood.orders"| JvmWorker
    JvmWorker -->|"JDBC · transações"| Postgres
    JvmWorker -->|"RECEBIDO e mensagens inválidas"| Kafka
    Postgres -->|"Outbox · SKIP LOCKED"| JvmJobs
    JvmJobs -->|"Status, vendas e encomendas"| Kafka
    JvmJobs -->|"SMTP"| Mailpit["Mailpit"]

    classDef native fill:#e8f4ec,stroke:#175e48,color:#163e31
    classDef java fill:#fff4de,stroke:#b7791f,color:#6b4d16
    class NativeWeb,NativeWorker,NativeJobs native
    class JvmWeb,JvmWorker,JvmJobs java
```

O worker fica fora do processo HTTP porque o servidor nativo é síncrono e
single-thread. Isso permite consumir eventos enquanto o painel atende requisições.
Pelo mesmo motivo, a requisição não fala com o Kafka nem com o SMTP: ela grava
a mensagem na tabela `outbox`, na mesma transação da mudança, e o
`bakery-jobs` faz a entrega.

### Tecnologias utilizadas

| Peça | Tecnologia |
|---|---|
| Compilador | `clojure-native` da imagem `ghcr.io/ewertondcsilv/clojure-compiler:edge` (master `628676d`, digest fixado em 11/12/2026), mais o JDK 21 do Eclipse Temurin para `--jvm-interop` |
| Containers da aplicação | Imagem `randon-cljn-app` sobre `eclipse-temurin:21-jre` (fixada por digest), com `socat` para publicar a porta do web e o `tini` do Docker (`init: true`) como PID 1 |
| HTTP | Servidor nativo do runtime (`http-server-open/accept/respond/close`), chamado diretamente, sem Pedestal |
| Banco | PostgreSQL 16 em Docker, via JDBC (`org.postgresql` 42.7.15) |
| Cache | Redis 7.4 em Docker, via Jedis 8.1.0 síncrono; consultas e respostas privadas com TTL e versão do PostgreSQL |
| Eventos | Kafka em modo KRaft. Cliente `kafka-clients` 4.4.0, broker 3.9 por padrão e 4.4 com o Compose complementar |
| JSON | Jackson 2.23 (parser streaming e `JsonNodeFactory`) |
| CPF e CNPJ | Caelum Stella 2.2.2 (`CPFValidator`, `CNPJValidator`) |
| Métricas | Formato de texto do Prometheus gerado em Clojure (contadores, histograma de latência e medidores), sem biblioteca |
| Senhas | PBKDF2-HMAC-SHA256 da JCA, `SecureRandom` e `HexFormat` |
| Dinheiro e datas | `BigDecimal`, `NumberFormat` pt-BR e `java.time` |
| QR Code | zxing 3.5.4 (`QRCodeWriter`), convertido em caminho SVG |
| E-mail | Jakarta Mail 2.1 com Eclipse Angus Mail 2.0; Mailpit 1.21 em Docker no desenvolvimento |
| Esquema | `db/init.sql` e migrações SQL versionadas com Flyway 13.14 (`db/migrations/`), aplicadas na subida |
| Conexões | Pool HikariCP 7.1 (3 conexões, espera de 2 s; `DB_POOL_MAX`, `DB_POOL_TIMEOUT_MS`), com reconexão após restart do banco |
| Interface | React 19 + CSS responsivo, compilados em arquivos estáticos com esbuild |

As bibliotecas Java rodam numa JVM que o binário carrega na primeira chamada
Java, pela ponte `build --jvm-interop`. O Maven resolve as dependências
diretas de `deps/pom.xml` e as transitivas em um container com Java 21.
`deps.lock` fixa o classpath e o SHA-256 de cada jar. O build no host e a
imagem da aplicação usam esse mesmo lock.

Ao alterar o POM, rode `make deps-lock` para regenerar o lock, revise o diff
e rode `make deps` para instalar as dependências verificadas em `lib/`.

## Requisitos

O fluxo `make docker-up`, `make ci` e `make interop-phase0` usa Linux amd64,
Docker com Compose v2.24.4 ou mais recente e `make`. Node.js, Maven, Java,
Python, curl e jq usados nesse fluxo vêm das imagens.

O modo host (`make run`, `make test` e `make check`) usa glibc 2.34 ou
mais nova, Java 21, Node.js 20+ com npm e, nos smokes locais, curl, jq e
Python 3. A ponte localiza a JVM por `JAVA_HOME`.

### Compilador

O Makefile usa como `CLJN` o script `scripts/clojure-native-docker.sh`, que
executa o `clojure-native` da imagem publicada pelo projeto do compilador:

- **Imagem.** `docker/compiler.Dockerfile` parte de
  `ghcr.io/ewertondcsilv/clojure-compiler`, fixada pelo digest da tag
  `edge` para o commit `628676d` da `master`. Esse snapshot inclui as
  correções da ponte JVM registradas em [Unreleased](https://github.com/EwertonDCSilv/clojure-compiler/blob/628676d1fdc6e16285d343c63f9f46adf5784cb5/CHANGELOG.md).
  A imagem publicada não traz
  JDK, e `--jvm-interop` precisa de `javac` e dos headers JNI no build; por
  isso o Dockerfile copia o JDK 21 do Eclipse Temurin, também fixado por
  digest. Nada é instalado: só arquivos são copiados.
- **Execução.** Cada compilação roda sem rede, com o seu UID/GID, e com o
  projeto montado no mesmo caminho absoluto do host. Assim os caminhos de `-o`
  e o classpath gravado no binário continuam válidos fora do container. O
  projeto fica somente leitura, exceto `target/`.
- **Atualização.** Para trocar de versão, altere o digest em
  `docker/compiler.Dockerfile`. A imagem local é etiquetada com o hash
  desse arquivo, então a próxima compilação a reconstrói, e o Makefile
  recompila os binários.

```bash
make compiler                                        # prepara a imagem e mostra a versão
make CLJN=/path/clojure-native build                # usa um binário local, sem Docker
docker pull ghcr.io/ewertondcsilv/clojure-compiler:edge  # versão mais recente publicada
```

## Como rodar

### 1. Preparar e iniciar o painel

```bash
git clone https://github.com/EwertonDCSilv/poc-pdv-padaria-clojure-compiled.git
cd poc-pdv-padaria-clojure-compiled

make deps        # instala os jars em lib/ e confere o SHA-256
make up          # PostgreSQL (5544), Redis (6380), Kafka (9094) e Mailpit (8025), mais os tópicos
make run         # painel em http://127.0.0.1:8080
```

Na primeira compilação, o Makefile prepara a imagem do compilador (veja
[Compilador](#compilador)). Para compilar com um binário local, use
`make CLJN=/path/clojure-native run` e passe o mesmo `CLJN` aos outros
comandos que compilam binários.

### 2. Consumir os pedidos

Em outro terminal, na raiz do projeto:

```bash
make worker
```

### 3. Entregar eventos e e-mails

Em um terceiro terminal:

```bash
make jobs
```

O `bakery-jobs` entrega a outbox ao Kafka e ao SMTP, enfileira os
lembretes de encomenda e roda o alerta de estoque e o resumo do dia. Os
e-mails enviados aparecem no Mailpit, em **http://127.0.0.1:8025**.

### 4. Simular e acompanhar

Em um quarto terminal:

```bash
make sim N=5
```

Abra **http://127.0.0.1:5173** (`make frontend-dev`) ou, com a stack em
containers, **http://127.0.0.1:8080**. Na primeira execução, o servidor aplica as
migrações pendentes e cria o administrador `admin@bakery.local` com a senha
`padaria123`. Você pode definir `ADMIN_EMAIL` e `ADMIN_PASSWORD` antes da criação
inicial para usar outras credenciais.

Na tela **Pedidos iFood**, o botão **Simular pedido** também publica um evento.
A listagem consulta o backend a cada cinco segundos enquanto está visível, e o
painel, a cada 30 segundos.
O worker precisa estar ativo para gravar os pedidos recebidos.

`make run` sobe só a API JSON (em `127.0.0.1:8080/api`). O painel React roda à
parte: em outro terminal, `make frontend-dev` instala as dependências do front,
recompila a cada edição e serve o painel em **http://127.0.0.1:5173**,
repassando `/api` para o `make run` (`API_URL` muda o destino). Execute os
comandos na raiz do projeto. Node só é necessário para o front.

### Rodar em containers

A imagem `randon-cljn-app` é gerada a partir das fontes. O Maven resolve e
verifica os jars do lock e o `clojure-native` compila os quatro binários sem
rede. O estágio final usa o JRE 21 e não leva o front. O painel é a imagem
`randon-cljn-frontend`: o Node compila o React e o nginx serve os estáticos,
repassando `/api/` para o web.

Web, frontend, worker e tarefas são serviços do perfil `app` do `docker-compose.yml`.
Sem esse perfil, `make up` sobe só a infraestrutura.

```bash
make docker-up       # constrói a imagem e sobe o PDV em http://127.0.0.1:8080
make docker-sim N=5  # publica pedidos simulados a partir de um container
make docker-logs     # acompanha os logs de web, worker e tarefas
make docker-down     # para a aplicação e mantém a infraestrutura
```

- **Porta.** O servidor HTTP do runtime só escuta em `127.0.0.1`. Dentro do
  container, o web escuta em `127.0.0.1:8081`, e um `socat` iniciado pelo
  ponto de entrada publica a porta 8080. No host, o painel fica em
  `127.0.0.1:8080`; `WEB_PORT=8090 make docker-up` escolhe outra porta. O
  modo host e o modo container disputam a porta 8080: pare o `make run` antes,
  ou use `WEB_PORT`.
- **Configuração.** Os serviços usam `postgres:5432`, `kafka:9092` e
  `mailpit:1025` na rede do Compose, com o mesmo banco do modo host. As outras
  variáveis de [Configuração](#configuração) entram pelo `environment` do
  serviço, por exemplo num `docker-compose.override.yml`.
- **Classpath.** O build grava os caminhos de `/app/lib`. O ponto de entrada
  monta `CLJN_JVM_CLASSPATH` na ordem de `deps.lock`.
- **Ordem de subida.** Worker e tarefas esperam o web ficar saudável, porque é
  ele que aplica as migrações. Os tópicos são criados pelo `make up`.
- **Encerramento.** No `docker stop`, o web fecha o banco e o produtor Kafka e
  sai com código 0. Worker e tarefas não tratam SIGTERM e saem na hora, com
  código 143. O Kafka mantém o worker parado no grupo até a sessão expirar,
  em até 45 s ([Limitações](LIMITATIONS.md#9-servidor-http-nativo)).

### Kafka 4.4 opcional

O broker grava os logs em `/var/lib/kafka/data`, no volume `kafka-data` do
Compose. `KAFKA_IMAGE` troca a imagem; mantenha o mesmo valor (num `.env`)
para subir os serviços, criar os tópicos e rodar o smoke. `make reset`
apaga esse volume junto com o banco.

```bash
export KAFKA_IMAGE=apache/kafka:4.4.0@sha256:833b867a9585a141da455dc2b57431c65cbccb27f11c91f694444cca9f777e0f
make up
```

Num ambiente existente, consulte o caminho efetivo com `kafka-log-dirs.sh`.
Antes de trocar a imagem, pare a publicação e o consumo, encerre o broker
e copie o diretório completo, incluindo `meta.properties`, para um backup e
para o volume de destino. Preserve o proprietário dos arquivos e passe
`CLUSTER_ID` com o valor salvo em `meta.properties`. Confirme os tópicos,
os offsets e o consumo antes de voltar a publicar. Valide a migração com
a versão de metadados anterior antes de finalizá-la.
[Guia de upgrade do Apache Kafka](https://kafka.apache.org/44/getting-started/upgrade/)

### Interface React

O visual usa como referência o [exemplo de menu lateral do Flowbite React](https://flowbite-react.com/docs/components/sidebar),
adaptado com CSS próprio, sem instalar a biblioteca de componentes. Tem menu
lateral com a seção ativa, resumo de estoque, tabelas com rolagem em telas
pequenas e uma tela de login própria. Os arquivos, fontes do sistema e ícones
SVG são locais; a interface não usa CDN.

O front e o back são separados. O React tem as próprias rotas
(`frontend/src/router.js`, History API): `/dashboard`, `/register`,
`/products/12/edit`, `/preorders/new` etc. existem só no navegador. O servidor
Clojure expõe recursos JSON sob `/api` ([Rotas](#rotas)) e não sabe quais telas
existem: não monta HTML, não guarda texto de tela e nunca redireciona.

- **Contrato.** O corpo das escritas é JSON; as respostas são 200/201 com o
  recurso, 202 para trabalho enfileirado, 204 sem corpo, 401
  `{error: "unauthenticated"}`, 403, 404, 409 `{error, message}` para conflitos
  de estado (caixa já aberto, terminal obrigatório, pedido que mudou) e 422
  `{error: "validation", errors: {campo: mensagem}}`.
- **Navegação.** Sem sessão, o React leva ao login com o destino legível
  (`/login?next=/products/3`; o painel vai para `/login` puro). Depois de uma
  ação, ele navega e mostra o aviso; a API não devolve `?msg=`.
- **Regras.** Papéis, validação, categorias, ações possíveis de um pedido e
  cálculos ficam no Clojure. Os rótulos (status, formas de pagamento, tipos),
  datas por extenso, "Hoje/Amanhã" da agenda, formato do CNPJ e a descrição
  das promoções ficam no front (`frontend/src/labels.js`); `GET /api/options`
  entrega os valores aceitos.
- **Mesmo endereço.** Em produção, o nginx serve o painel e repassa `/api`; no
  desenvolvimento, `frontend/dev-server.mjs` faz o mesmo. Não há CORS.

As telas são componentes em `frontend/src/` (`pages.jsx`, `register.jsx`,
`preorders.jsx`, `management.jsx`, `stores.jsx`, `promotions.jsx`), com os
componentes comuns de `ui.jsx`: `Form` envia JSON e mostra os erros 422 nos
campos; `useResource` carrega e, no painel e nos pedidos, atualiza sozinho.
Os gráficos dos relatórios são barras em CSS, com legenda, dica ao passar o
mouse e a tabela equivalente em "Ver tabela".

Durante o desenvolvimento, rode `make run` (API) e `make frontend-dev` (painel
em http://127.0.0.1:5173, recompilado a cada edição).

## Testes

```bash
make test           # unitários Clojure (test/unit) + testes do front (cliente da API, rotas, rótulos e valores)
make e2e-test       # e2e com PostgreSQL e Redis reais (test/e2e): TTL, commits fora de ordem,
                    # rollback, locks e seleção da venda; `target/e2e-test cache` roda uma suíte
make cache-http-smoke # duas instâncias web: cache compartilhado e venda versus fechamento (Python 3)
make smoke          # HTTP, JSON, permissões, CRUD, caixa, PIX, promoções, CPF, lojas e
                    # terminais, estoque, encomendas, relatórios, /ready, /metrics,
                    # bloqueio de login, Kafka, worker, outbox, e-mail (Mailpit) e banco
make check          # test + e2e-test + cache-http-smoke + smoke
make ci             # build e testes em containers com infraestrutura descartável
make docker-smoke   # apenas o smoke nessa mesma stack isolada
make docker-cache-http-smoke # cache e concorrência entre duas instâncias em containers
make resilience    # carga HTTP, escala e falhas em uma stack descartável (Docker + Python 3 + wrk)
make keepalive      # keep-alive vs close, reuso do socket, CPU, RAM e vendas
make interop-probes # sondas da ponte JVM; relatório em target/interop/relatorio.txt
make interop-phase0  # sondas HikariCP, Flyway, Micrometer e OpenTelemetry em containers
```

`make test` dispensa PostgreSQL e Kafka, mas usa a JVM do host nas chamadas Java.
`make smoke` exige os serviços de `make up` e inicia seu próprio worker e seu
próprio `bakery-jobs`. O worker usa um grupo Kafka exclusivo do smoke
(`SMOKE_KAFKA_GROUP` permite defini-lo). O smoke também exige `jq`.

`make ci` sobe PostgreSQL, Redis, Kafka e Mailpit em um projeto Compose
descartável. A suíte executa os testes do frontend, os unitários nativos,
as integrações JDBC e Redis e os dois smokes HTTP em containers. O projeto
não publica portas e usa banco e tópicos próprios. Para validar só um
smoke, use `make docker-smoke` ou `make docker-cache-http-smoke`.

`make interop-phase0` compila e executa quatro sondas em uma imagem de teste,
com um PostgreSQL descartável e um receptor OTLP HTTP em loopback dentro
do container. O POM e o lock em `interop/probes/phase0/` mantêm os jars das
sondas fora da aplicação. `make interop-phase0-lock` atualiza esse lock.

As medições de vazão, latência, escala e falhas estão em
[Capacidade e resiliência HTTP](docs/capacity.md), com resultados e limites
do ambiente de teste.

A imagem v0.0.4 já oferece keep-alive HTTP/1.1 por padrão. O
[comparativo de conexões persistentes](docs/keepalive.md) comprova o reuso do
socket e mede explicitamente `Connection: keep-alive` e `Connection: close`.

Web, worker e tarefas escrevem em stdout uma linha JSON por evento
(`bakery.observability.log`), com `timestamp` UTC, `service` e `event`. O web registra
cada resposta com `trace_id`, status, método, caminho sem query string e
duração do handler. Se o cliente envia um `traceparent` W3C válido, o log
reutiliza o ID do trace. Toda resposta HTTP processada pelo handler devolve o
ID de correlação em `X-Trace-Id`. Os logs não levam SQL, parâmetros, senhas
nem endereços de e-mail.

O contexto W3C segue o caminho assíncrono mesmo sem SDK: cada mensagem da
outbox guarda o `traceparent` da requisição que a criou (coluna
`outbox.traceparent`, migração 6). O `bakery-jobs` continua esse trace
ao entregar (evento `outbox.delivered` com o mesmo `trace_id`) e envia o
`traceparent` como header da mensagem Kafka. O worker registra o `trace_id`
dos registros que chegam com o header.

### Observabilidade em Docker

`make obs-up` sobe a aplicação com o perfil `obs`. O Grafana abre em
`http://127.0.0.1:3000`; use `GRAFANA_PORT` para escolher outra porta.
O web envia spans HTTP e JDBC por OTLP HTTP ao Collector, e o tarefas envia
o span `outbox kafka <tópico>` (PRODUCER) do relay, filho do span HTTP que
gravou a mensagem. No Grafana,
consulte o ID de `X-Trace-Id` na fonte Tempo. A configuração de
desenvolvimento usa o Grafana LGTM com dados persistidos em volume.
[Documentação do Grafana LGTM](https://grafana.com/docs/opentelemetry/docker-lgtm/)

`make obs-smoke` roda em uma stack Docker isolada e consulta o Tempo para
conferir, no trace de uma venda, o span HTTP, o span JDBC filho e o span do
relay da outbox emitido pelo `bakery-jobs`. A stack padrão
mantém o SDK desativado até que `BAKERY_OTLP_URL` receba a URL completa
do endpoint `/v1/traces`.

## Configuração

O cache compartilhado e as transações com locks estão descritos em
[Cache Redis e concorrência](docs/CACHE.md), incluindo TTLs, invalidação por
escritas e os testes de integração.

Variáveis de ambiente e valores padrão:

| Variável | Padrão |
|---|---|
| `PORT` | `8080` |
| `DB_URL` | `jdbc:postgresql://127.0.0.1:5544/bakery` |
| `DB_USER` / `DB_PASSWORD` | `bakery` |
| `DB_POOL_MAX` / `DB_POOL_TIMEOUT_MS` | `3` / `2000` (pool HikariCP; espera máxima por conexão) |
| `DB_MIGRATIONS` | `db/migrations` (diretório das migrações Flyway, relativo ao diretório de trabalho) |
| `REDIS_URL` | `redis://127.0.0.1:6380/0` (no Compose: `redis://redis:6379/0`) |
| `CACHE_ENABLED` / `CACHE_PREFIX` | `true` / `bakery:v4`; `false` desliga o cache |
| `KAFKA_BOOTSTRAP` | `127.0.0.1:9094` |
| `KAFKA_GROUP` | `bakery-worker` (o smoke escolhe um grupo próprio) |
| `ADMIN_EMAIL` / `ADMIN_PASSWORD` | `admin@bakery.local` / `padaria123` |
| `WORKER_MAX_CYCLES` | sem limite (o worker encerra após n polls de 1 s) |
| `PIX_KEY` / `PIX_NAME` / `PIX_CITY` | `pix@bakery.local` / `Bakery Randon` / `Sao Paulo` |
| `SMTP_HOST` / `SMTP_PORT` | `127.0.0.1` / `1025` (Mailpit) |
| `EMAIL_SENDER` | `bakery@bakery.local` |
| `MANAGER_EMAIL` | `manager@bakery.local` (fechamento de caixa, alerta de estoque e resumo do dia) |
| `JOBS_INTERVAL_S` | `5` (segundos entre ciclos do `bakery-jobs`) |
| `JOBS_MAX_CYCLES` | sem limite (encerra após n ciclos) |
| `DAILY_JOBS` | ligadas; `false` desliga o alerta de estoque e o resumo |
| `STOCK_ALERT_HOUR` / `SUMMARY_HOUR` | `7` / `21` (hora local a partir da qual cada tarefa diária roda) |

Ao rodar os binários fora do `make`, exporte `LC_NUMERIC=C.UTF-8`. O motivo
está em [LIMITATIONS.md](LIMITATIONS.md#7-locale).

## Operação do dia

### Lojas e terminais

- **Rede.** O admin cadastra lojas em `/stores`: nome, CNPJ opcional,
  cidade, região, endereço, fuso horário e horário de funcionamento. O CNPJ
  é conferido pelo Caelum Stella e guardado só com dígitos. Uma região
  digitada pela primeira vez é criada na hora; sem região, a loja fica em
  "Sem região". O fuso vem de uma lista dos fusos do Brasil e define o "hoje"
  das vendas da loja no painel.
  A migração 5 cria a loja "Matriz" com o terminal "Caixa 1" e liga a ela os
  caixas e as vendas que já existiam. A Matriz é a loja de menor id.
- **Estoque por loja.** Cada produto tem um saldo em cada loja
  (`store_stock`). Gatilhos no banco criam o saldo 0 quando nasce um
  produto ou uma loja. A sessão trabalha na loja do terminal escolhido, ou
  na Matriz sem terminal: a lista de produtos, o lançamento manual, a edição
  e o livro mostram e mudam o estoque dessa loja. A venda baixa o estoque da
  loja do caixa, e o estorno devolve à loja de onde saiu. A página do produto
  mostra o saldo em cada loja. O painel do atendente lista o estoque baixo
  da sua loja; o do admin, o da rede inteira, com o nome da loja. Entram só
  os produtos que a loja trabalha (com algum movimento nela), para que uma
  loja recém-aberta, com saldo 0 de tudo, não encha a lista. A migração
  8 move o saldo antigo de `products.stock` para a Matriz.
- **Terminal.** Cada terminal é um caixa físico. O PDV guarda o terminal
  escolhido na sessão; com um único terminal ativo na rede, a escolha é
  automática. "Trocar terminal" no PDV volta à escolha.
- **Desativação.** Um terminal só é desativado sem caixa aberto, e deixa de
  aparecer na escolha.
- **Painel.** O painel soma as vendas pagas do dia por loja e conta os
  caixas abertos na rede.

### Promoções e CPF na nota

- **Tipos.** "Leve X, pague Y" vale para um produto: a cada X unidades, X−Y
  saem de graça. O desconto por horário é um percentual sobre um produto,
  uma categoria ou a venda toda, entre a hora inicial (inclusive) e a final
  (exclusive). As duas podem ter início e fim de vigência.
- **Aplicação.** O PDV mostra a regra no card do produto e a prévia no
  cupom. O servidor recalcula tudo ao registrar a venda: cada item recebe a
  promoção vigente de maior desconto, sem acumular. O desconto manual incide
  sobre o valor já com promoções. Item, promoção e desconto ficam gravados na
  venda e no evento `SALE_RECORDED`.
- **CPF.** O campo é opcional; um CPF inválido devolve 422. A venda guarda os
  11 dígitos, e a tela e o JSON mostram só `***.982.247-**`. O evento informa
  apenas que houve CPF na nota.

### Caixa e vendas

- **Abertura.** Cada terminal tem no máximo um caixa aberto, que começa com
  o fundo de troco informado pelo operador.
- **Venda.** O operador escolhe os produtos no catálogo, aplica desconto em
  valor (`2,00`) ou percentual (`10%`) e escolhe a forma de pagamento:
  - em dinheiro, o troco é calculado, e o campo vazio significa valor exato;
  - débito e crédito entram como pagos;
  - PIX fica pendente até o operador confirmar o recebimento.
- **Estoque.** A venda, os itens e a baixa no livro de estoque são gravados
  numa única transação. Sem saldo suficiente, a venda é recusada (422).
- **PIX.** A tela da venda mostra o BR Code estático (padrão EMV, com
  `txid` `PDV<id>` e CRC16) e o QR Code correspondente, em SVG.
- **Cancelamento.** O atendente cancela uma venda PIX pendente; uma venda paga
  só pode ser cancelada pelo admin. O estorno devolve o estoque, e o motivo
  fica na auditoria.
- **Fechamento.** O dinheiro esperado na gaveta é o fundo, mais as vendas em
  dinheiro e os suprimentos, menos as sangrias. O operador informa o valor
  contado, o sistema registra a diferença e envia o resumo por e-mail ao
  gerente.
- **Eventos.** `SALE_RECORDED`, `SALE_PAID` e `SALE_CANCELLED` vão para
  `bakery.sales` pela outbox.

### Encomendas

```mermaid
stateDiagram-v2
    [*] --> AGENDADA: Registrar com sinal
    AGENDADA --> IN_PRODUCTION: Iniciar produção
    AGENDADA --> PRONTA: Marcar pronta
    IN_PRODUCTION --> PRONTA: Marcar pronta
    PRONTA --> ENTREGUE: Entregar ao cliente
    AGENDADA --> CANCELADA: Cancelar
    IN_PRODUCTION --> CANCELADA: Cancelar
    PRONTA --> CANCELADA: Cancelar
    ENTREGUE --> [*]
    CANCELADA --> [*]
```

- A agenda agrupa as encomendas abertas por dia de retirada e destaca as que
  passaram do horário.
- Quando o cliente informa e-mail, ele recebe a confirmação, o lembrete nas
  24 h antes da retirada e os avisos de encomenda pronta ou cancelada.
- Cada criação e mudança de status vai para `bakery.preorders` pela outbox.

### Outbox e tarefas

- **Gravação.** Toda mensagem para fora (evento Kafka ou e-mail) é gravada
  na tabela `outbox`, na mesma transação da mudança que a originou.
- **Entrega.** A cada ciclo (5 s por padrão), o `bakery-jobs` reserva
  um lote com `FOR UPDATE SKIP LOCKED`, envia e marca cada mensagem como
  enviada. Uma falha agenda nova tentativa em 2^n s, no máximo a cada 5 min.
  O painel mostra as pendentes, as que estão com erro e as enviadas no dia.
- **Rotinas diárias.** Uma vez por dia, registradas em `job_runs`:
  o alerta de estoque abaixo do mínimo, a partir das 7 h, e o resumo do dia
  para o gerente, a partir das 21 h. O admin também pode enviar o resumo pela
  tela de relatórios.

### Esquema e auditoria

- **Esquema.** `db/init.sql` cria as tabelas iniciais num volume novo. As
  migrações `db/migrations/V<n>__<description>.sql` são aplicadas pelo Flyway na
  subida do web e do `bakery-jobs`, cada uma numa transação e com o lock
  do próprio Flyway. As versões ficam em `flyway_schema_history`; uma
  migração aplicada nunca é editada (o checksum muda e a subida falha).
  Ao adotar o Flyway, um banco que já tinha `schema_migracoes` (V1–V5 do
  mecanismo anterior) recebe baseline na maior versão registrada ali; um
  banco novo recebe baseline 0 e aplica V1 em diante.
- **Nomes em inglês.** `db/init.sql` e V1–V8 criam o esquema com nomes em
  português e ficam como foram aplicados. A V9 renomeia tabelas, colunas,
  índices, constraints, sequências, funções e triggers para inglês e traduz
  os valores de domínio (status, formas de pagamento, tipos de movimento,
  papéis, ações de auditoria, tópicos da outbox). Os arquivos V1–V8 também
  trocaram de nome; `apply!` atualiza as descrições antigas em
  `flyway_schema_history` antes de migrar, porque o Flyway as compara. Ao criar uma versão,
  atualize `bakery.db.migrations/current-version`: `/ready` compara o banco com
  ela e o teste unitário confere os arquivos.
- **Auditoria.** A tabela `audit` registra:
  - login, falha de login, bloqueio por tentativas e logout;
  - lojas, terminais (criação e desativação) e promoções (criação, ativação);
  - criação, exclusão e troca de senha de usuários;
  - criação, edição e exclusão de produtos e lançamentos de estoque;
  - abertura, movimentos e fechamento de caixa;
  - vendas, confirmações de PIX e cancelamentos;
  - encomendas, mudanças de status de pedidos e o envio do resumo.

  A tela de auditoria filtra por ação e por usuário.

## Fluxo dos pedidos

```mermaid
sequenceDiagram
    autonumber
    participant S as Simulador ou painel
    participant K as Kafka
    participant W as Worker nativo + JVM
    participant DB as PostgreSQL

    S->>K: PLACED em ifood.orders
    K->>W: Lote de eventos via poll
    W->>W: Validar JSON, itens e totais
    alt Mensagem inválida
        W->>K: Erros e mensagem original em ifood.orders.dlq
    else Mensagem válida
        W->>DB: Transação de pedido, itens e estoque
        alt Pedido novo
            DB-->>W: Identificador do pedido
            W->>K: RECEBIDO em bakery.orders.status
        else ifood_id já registrado
            DB-->>W: Duplicata ignorada
        end
    end
    Note over W,K: Confirmar offsets somente após<br/>o sucesso do lote inteiro
    W->>K: Commit dos offsets
```

- **Recebimento.** O worker é um processo separado, porque o servidor HTTP é
  single-thread e a ponte não aceita callbacks. Ele lê `ifood.orders`, valida
  o evento e recalcula os totais com `BigDecimal`. Um total divergente é
  rejeitado. O pedido, os itens e a baixa de estoque são gravados numa única
  transação. Por enquanto o iFood está ligado à Matriz: o pedido é dela e
  baixa o estoque dela.
- **Idempotência.** `ifood_id` é `UNIQUE`, então reprocessar o tópico desde o
  início não duplica pedidos.
- **Mensagens inválidas.** JSON malformado ou evento incompleto vai para
  `ifood.orders.dlq`, com os erros e a mensagem original.
- **Status.** RECEBIDO → CONFIRMADO → DESPACHADO → ENTREGUE. O cancelamento é
  permitido em RECEBIDO ou CONFIRMADO e devolve o estoque. O `UPDATE` exige o
  status anterior (controle otimista); um clique concorrente vira "conflito".
  Cada mudança grava `{"orderId","status","at"}` na outbox, na mesma
  transação do `UPDATE`, e o `bakery-jobs` publica em
  `bakery.orders.status`.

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
próprias, descritas em [LIMITATIONS.md](LIMITATIONS.md#10-limitações-da-aplicação-escopo-não-do-compilador).

## Usuários e acesso

| Papel | Pode |
|---|---|
| `clerk` | Ver o painel; operar o caixa (abrir, vender, confirmar PIX, cancelar PIX pendente, lançar sangria e suprimento e fechar); listar, criar e editar produtos e lançar movimentos de estoque; criar e acompanhar encomendas; ver, simular e mudar o status de pedidos; trocar a própria senha |
| `admin` | Tudo o que o atendente pode, mais cancelar venda paga, ver relatórios, exportar CSV, enviar o resumo do dia, consultar a auditoria, excluir produtos e criar ou excluir usuários |

- **Sessão.** É um token aleatório de 32 bytes (hex), guardado na tabela
  `sessions` com validade de 8 h, junto com o terminal escolhido no PDV. O cookie `bakery_session` é `HttpOnly`,
  `SameSite=Lax`.
- **CSRF.** Todo POST, PUT, PATCH e DELETE de rota autenticada exige o token
  anti-CSRF da sessão no header `X-CSRF-Token`; sem ele, 403
  `{error: "csrf"}`. Um campo no corpo não vale. O token é o SHA-256 de
  `csrf:` seguido dos bytes do token de sessão: fica fixo durante a sessão,
  não precisa de tabela e não revela o cookie. `POST /api/session` e
  `GET /api/session` o devolvem em `csrf_token`, e toda resposta a um usuário
  logado o repete no header `X-CSRF-Token`.
- **Senhas.** São guardadas como
  `pbkdf2-sha256$120000$salt$hash`. A comparação é em tempo constante, e
  quando o e-mail não existe o hash é calculado mesmo assim, para não revelar
  isso pelo tempo de resposta.
- **Tentativas.** Após 5 senhas erradas para o mesmo e-mail em 15 min, o login
  responde 429 sem calcular o PBKDF2, e o bloqueio fica na auditoria. Um login
  certo zera a contagem do e-mail. Atrás de um proxy confiável
  (`BAKERY_TRUST_PROXY=true`, ligado no Compose, onde o nginx sobrescreve
  `X-Real-IP`), 20 senhas erradas do mesmo IP em 15 min, para qualquer
  e-mail, também bloqueiam aquele IP. Sem proxy confiável o header é
  ignorado, porque qualquer cliente poderia forjá-lo.
- **Respostas de acesso.** Rota protegida sem sessão responde 401
  `{error: "unauthenticated"}`, sem redirect: quem leva ao login é o React.
  Papel insuficiente responde 403. Um e-mail duplicado é detectado pelo
  SQLState 23505 e volta como 422 no campo `email`.

## Rotas

Fora de `/api` só existem as rotas de operação; qualquer outro caminho
responde 404 JSON. Os caminhos abaixo, exceto os três primeiros, ficam sob
`/api` (ex.: `GET /api/products`).

| Método | Caminho | Acesso | Ação |
|---|---|---|---|
| GET | `/health` | público | liveness: `ok` enquanto o processo atende, sem consultar o banco |
| GET | `/ready` | público | JSON com banco, versão do esquema e outbox; 503 se o banco cai ou falta migração |
| GET | `/metrics` | público | métricas no formato de texto do Prometheus |
| GET | `/session` | público | usuário logado e `csrf_token`; 401 sem sessão |
| POST | `/session` | público | login `{email, password}`: 200 com o usuário e o cookie; 401 ou 429 |
| DELETE | `/session` | logado | logout (204) |
| PUT | `/session/terminal` | logado | escolhe o terminal do PDV `{terminal_id}` (422 se inativo) |
| PUT | `/account/password` | logado | troca de senha `{current, new, confirmation}` (204; 422) |
| GET | `/options` | logado | valores aceitos: categorias, formas de pagamento, papéis, fusos, status… |
| GET | `/dashboard` | logado | resumo do dia |
| GET | `/terminals` | logado | terminais ativos e o atual da sessão |
| GET | `/register` | logado | caixa do terminal: aberto (catálogo, promoções, conferência) ou `register: null` com o histórico; 409 `terminal-required` sem terminal |
| POST | `/register` | logado | abre o caixa `{cash_float}` (201; 409 `already-open`) |
| POST | `/register/sales` | logado | venda `{items: [{product_id, quantity}], discount, method, received, cpf}` (201; 422) |
| POST | `/register/movements` | logado | sangria ou suprimento `{kind, value, reason}` (201; 422) |
| GET | `/register/closing` | logado | conferência antes de fechar (409 `no-register`) |
| POST | `/register/closing` | logado | fecha `{counted, note}` (201; 409 `pix-pending`) |
| GET | `/registers/:id` | logado | resumo de um caixa |
| GET | `/sales/:id` | logado | cupom, com a cobrança PIX quando pendente |
| POST | `/sales/:id/pix-confirmation` | logado | confirma o PIX |
| POST | `/sales/:id/cancellation` | logado | cancela `{reason}` (PIX pendente: atendente; paga: admin) |
| GET | `/preorders?status=` | logado | agenda por dia (`today` para o front nomear os dias) ou lista por status |
| POST | `/preorders` | logado | registra (201; 422) |
| GET | `/preorders/:id` | logado | detalhe com as ações possíveis |
| POST | `/preorders/:id/transitions` | logado | `{action: produce\|ready\|deliver\|cancel, from}` (409 se mudou) |
| GET | `/products?q=` | logado | lista com busca e resumo do estoque da loja |
| POST | `/products` | logado | criação (201; 422) |
| GET | `/products/:id` | logado | detalhe, livro de estoque e saldo por loja |
| PUT | `/products/:id` | logado | atualiza; diferença de estoque vira ajuste |
| DELETE | `/products/:id` | admin | exclui (204) |
| POST | `/products/:id/movements` | logado | entrada, perda ou ajuste `{kind, quantity, reason}` (201; 422) |
| GET | `/orders?status=` | logado | pedidos com filtro e contagem por status |
| POST | `/orders/simulations` | logado | publica um pedido de teste no Kafka (202; 503 sem Kafka) |
| GET | `/orders/:id` | logado | detalhe com itens e ações |
| POST | `/orders/:id/transitions` | logado | `{action: confirm\|dispatch\|deliver\|cancel, from}` (409 se mudou) |
| GET/POST | `/stores` | admin | lojas com terminais e regiões; cadastro (201; 422) |
| POST | `/stores/:id/terminals` | admin | adiciona um terminal `{name}` (201; 422) |
| DELETE | `/terminals/:id` | admin | desativa um terminal sem caixa aberto (204; 409) |
| GET/POST | `/promotions` | admin | promoções e catálogo; cadastro (201; 422) |
| PUT | `/promotions/:id/active` | admin | `{active: true\|false}` |
| GET/POST | `/users` | admin | lista; criação (201; 422) |
| DELETE | `/users/:id` | admin | exclui (204; 409 `own` para si mesmo) |
| GET | `/reports?from=&to=` | admin | relatório do período (padrão: últimos 7 dias; máximo 366) |
| GET | `/reports/sales.csv?from=&to=` | admin | vendas do período em CSV (`;`, para planilhas pt-BR) |
| POST | `/reports/summary` | admin | enfileira o resumo de hoje por e-mail ao gerente (202) |
| GET | `/audit?action=&user=` | admin | trilha de auditoria (últimos 200 registros) |

Exemplo com `curl`, direto na API do `make run`:

```bash
api=http://127.0.0.1:8080/api
token="$(curl -s -c /tmp/bakery.cookies -H 'Content-Type: application/json' \
  --data '{"email":"admin@bakery.local","password":"padaria123"}' "$api/session" | jq -r .csrf_token)"
curl -s -b /tmp/bakery.cookies -X POST -H "X-CSRF-Token: $token" -o /dev/null -w '%{http_code}\n' \
  "$api/orders/simulations"
curl -s -b /tmp/bakery.cookies "$api/orders" | jq '.counts'
```

## Estrutura

```text
src/bakery/
  main.clj                 binário web: config, migrações, admin inicial, servidor
  worker.clj               binário worker: consumidor Kafka -> banco
  jobs.clj                 binário jobs: outbox -> Kafka/SMTP, lembretes, rotinas diárias
  ifood_sim.clj            binário simulador: publica pedidos (ou um inválido)
  http/                    servidor nativo, roteador, requisição/cookies, respostas, cache HTTP
  http/routes.clj          rotas com nível de acesso, sessão por cookie, /ready e /metrics
  controller/              API JSON: lê o corpo e a sessão, chama o service, responde o
                           recurso ou o status (session, products, users, orders, register,
                           preorders, stores, promotions, management)
  services/                regras de negócio e transações (dados, outbox e auditoria juntos):
                           register, sales, products, preorders, orders, stores, promotions,
                           users (login e senha), dashboard, reports e ifood (processamento
                           dos pedidos, evento simulado e DLQ)
  model/                   regras puras: product, user, order, sale (multimétodo de
                           pagamento), promotion, store, preorder (estados e avisos) e
                           report (períodos, CSV)
  repository/              SQL de produtos, usuários, pedidos, estoque (livro), caixa,
                           vendas, lojas, promoções, encomendas, outbox, auditoria e relatórios
  db/postgres.clj          adaptador JDBC sobre pool HikariCP: linhas viram mapas, transações, SQLState
  db/migrations.clj        Flyway: baseline sobre o mecanismo anterior e versão esperada
  infra/                   integrações externas do processo:
    config.clj             variáveis de ambiente
    cache.clj              cache Redis via Jedis, TTL, fallback e contadores
    kafka.clj              produtor e consumidor (Properties, poll, commitSync)
    events.clj             produtor preguiçoso compartilhado pelo processo
    email.clj              SMTP com Jakarta Mail
  observability/           log JSON (log.clj), trace W3C (trace.clj) e métricas no
                           formato de texto do Prometheus (metrics.clj)
  util/                    funções puras de apoio:
    money.clj              contas com BigDecimal sobre strings decimais
    format.clj             moeda pt-BR e datas no fuso de São Paulo
    json.clj               Jackson: leitura streaming e escrita por JsonNode
    documents.clj          CPF e CNPJ (Caelum Stella), formatação e máscara
    security.clj           PBKDF2, tokens, comparação em tempo constante
    pix.clj                BR Code do PIX (EMV) e CRC16 em Clojure
    qrcode.clj             QR Code com zxing, convertido em caminho SVG
frontend/
  src/app.jsx              layout React, sessão, mapa de rotas e avisos
  src/router.js            rotas do navegador (History API), Link e destino do login
  src/labels.js            rótulos pt-BR, datas, CNPJ e descrição das promoções
  src/pages.jsx            login, produtos, usuários e pedidos
  src/register.jsx         caixa (PDV), venda, PIX e fechamento
  src/preorders.jsx        agenda, formulário e detalhe das encomendas
  src/management.jsx       painel, relatórios com gráficos, auditoria e conta
  src/stores.jsx           lojas e terminais
  src/promotions.jsx       promoções (regras em promotions.js)
  src/ui.jsx               componentes comuns: Form (JSON e erros 422), useResource
  dev-server.mjs           desenvolvimento: recompila, serve o painel e repassa /api
  src/money.js             valores em centavos para a prévia da venda
  src/api.js               cliente da API: JSON, cookie, token anti-CSRF e ApiError
  src/app.css              estilos responsivos compartilhados
  dist/                    JS e CSS gerados (fora do Git)
test/unit/bakery/          unitários: <caminho>_test.clj testa o namespace de mesmo caminho em src/
test/e2e/bakery/           e2e com PostgreSQL e Redis reais, na mesma estrutura de src/
test/support/bakery/       verificador mínimo comum (sem clojure.test)
interop/                   sondas dos limites da interop Java
scripts/                   deps.sh, smoke.sh, interop-probes.sh, clojure-native-docker.sh
                           e in-container.sh (binário num container descartável)
docker/compiler.Dockerfile imagem do compilador: a publicada no GHCR mais o JDK 21
docker/app.Dockerfile      imagem da API: binários e jars sobre o JRE 21 (sem o front)
docker/frontend.Dockerfile imagem do painel: React compilado servido pelo nginx
docker/app-entrypoint.sh   escolhe o binário, ajusta o classpath e sobe o socat do web
db/init.sql                esquema base em português, como foi criado (a V9 traduz)
db/migrations/             migrações Flyway V<n>__<description>.sql
docs/assets/               marca do compilador e referência da sua origem
```

`target/`, `lib/`, `frontend/dist/` e `node_modules/` são gerados localmente e
ficam fora do Git. Código, esquema SQL, `deps/pom.xml`, `deps.lock` e
`package-lock.json` são versionados para permitir reconstruir o projeto.

A marca do compilador acima reproduz o cabeçalho da página oficial; sua origem
está registrada em [docs/assets/README.md](docs/assets/README.md).
