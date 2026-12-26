# Cache Redis e concorrência

Incremento da Fase 2 de `external_plan/ROADMAP_BAKERY_NETWORK.md` (plano local).
O compilador usa `ghcr.io/ewertondcsilv/clojure-compiler:v0.0.4`, fixado por
digest em `docker/compiler.Dockerfile`.

## Execução

`make up` sobe também Redis 7.4 em `127.0.0.1:6380`. Em containers, os
processos usam `redis://redis:6379/0`. O cliente é o
[Jedis 8.1.0](https://redis.io/docs/latest/develop/clients/jedis/), síncrono,
com pool de até duas conexões e timeouts de conexão/socket de 200 ms. A
espera pelo pool também tem limite de 200 ms.

`CACHE_ENABLED=false` desliga o cache. `CACHE_PREFIX` isola aplicações no mesmo
Redis (padrão `bakery:v4`). `REDIS_URL` aceita URI com autenticação, banco e
TLS (`rediss://`). Não grave credenciais no repositório.

| Camada | Conteúdo | TTL máximo |
|---|---|---|
| Repositório | Produtos por busca e por ID | 30 s |
| Consulta do painel | Cinco produtos mais vendidos nos últimos 30 dias | 60 s |
| Respostas HTTP | GET autenticado de `/api/products`, `/api/products/:id`, `/api/orders`, `/api/orders/:id`, `/api/dashboard` e `/api/reports` | 5 s |

O cache HTTP é privado no servidor: autorização e consulta da sessão ocorrem
em toda requisição. A identidade inclui usuário, papel, loja, terminal,
filtros ordenados e dia; desde a separação do front a API só responde JSON,
então não há mais variação por representação. Apenas respostas 200 sem
`Set-Cookie` são armazenadas. O navegador continua recebendo `no-store`.
Senhas, tokens e respostas de login não entram no cache.

## Consultas e atualizações

O ponto explícito de definição é `pg/with-cache`, ao lado da consulta no
repositório ou no adaptador HTTP. As chaves são opacas (SHA-256). Consultas
armazenam JSON. Respostas HTTP usam uma chave de formato versionada e um
único valor Redis: uma linha JSON com status, cabeçalhos e tamanho, seguida
do corpo textual bruto. O Jackson lê apenas a primeira linha num acerto.
`PSETEX` grava a resposta inteira e o TTL. Entradas inválidas ou incompatíveis
são tratadas como miss e recalculadas.

Miss calcula uma vez. Falha no Redis consulta o banco e suspende novas
tentativas por cinco segundos. Exceções do cálculo propagam normalmente.

### Comparação do catálogo

Sete pares de rodadas de 3 s, alternando a ordem das imagens, com 500 produtos,
20 mil vendas, oito conexões HTTP persistentes e o web limitado a 512 MiB.
Os status, cabeçalhos e corpos conferidos foram idênticos para JSON
(66.026 bytes) e HTML (197.170 bytes). A carga JSON completou 36.276 respostas
sem erros HTTP ou de socket.

| Mediana por rodada | Envelope JSON | Corpo bruto |
|---|---:|---:|
| Requisições/s | 750 | 1.024 |
| CPU do web por requisição | 1.393 µs | 1.044 µs |
| Bytes enviados pelo Redis por requisição | 76.473 | 66.351 |
| GET no Redis por requisição | 1,004 | 1,003 |
| RAM útil média do web | 112,1 MiB | 108,2 MiB |
| p99 | 775,31 ms | 773,28 ms |

O p99 variou de 21 a 819 ms com o envelope JSON e de 12 a 795 ms com o
corpo bruto. São medições locais em janelas curtas. Os dados brutos desta
execução estão em `target/cache-body-benchmark/results.json`.

Em gravações JFR separadas de 5 s, o Jackson apareceu em
`_decodeEscaped` em 21 de 39 amostras de execução antes da mudança e em
zero de sete depois. A amostra curta serve para inspecionar o caminho de
leitura. As gravações ficam em `target/cache-body-profile/`.

### Geração e invalidação

A geração da chave inclui banco, identidade JDBC, início do servidor
PostgreSQL e seu snapshot MVCC atual. Esse
[snapshot](https://www.postgresql.org/docs/16/functions-info.html#FUNCTIONS-PG-SNAPSHOT)
descreve a visibilidade das transações. Uma escrita confirmada muda a geração
que as próximas leituras usam. Isso cobre web, worker, tarefas e SQL direto,
inclusive commits fora de ordem. Rollback não publica dados intermediários.
Entradas antigas expiram pelo TTL; não há `KEYS`, `FLUSHDB`, nem necessidade
de invalidar Redis depois de um commit.

Dentro de `pg/transaction`, `pg/with-cache` sempre consulta o banco. A conexão
JDBC fica fixa até o commit/rollback, sem reconexão intermediária. Chamadas
internas a `pg/transaction` participam da transação externa e não fazem commit
independente; exceções devem chegar ao limite externo para desfazer a operação.

Esta estratégia prioriza coerência neste incremento: cada acesso cacheável
ainda consulta o snapshot no PostgreSQL e qualquer escrita no cluster pode
reduzir os acertos, mesmo sendo de outro domínio. Ela não atende, por si só,
à meta futura de 20 mil leituras/s sem chegar ao backend. Invalidação por
domínio, cache público no proxy, cache de sessão, idempotência de vendas e
medições de carga continuam como próximos itens da Fase 2.

## Locks e transações de escrita

Venda, confirmação de PIX, cancelamento, withdrawal/deposit e fechamento
adquirem lock de linha no caixa na transação. O fechamento verifica PIX e
calcula totais depois de adquirir o lock; uma venda concorrente não entra
depois dessa conferência. O registro de venda também recusa caixa fechado.

As operações seguem a ordem caixa → venda → produtos; itens e estornos são
processados por ID de produto. O estoque mantém o `UPDATE` condicional que
impede saldo negativo e o `FOR UPDATE` já existente nas edições. O
cancelamento compara também o status esperado para não autorizar com um
estado antigo da venda. Edição/criação/exclusão de produtos e auditoria
participam da mesma transação. Outbox e auditoria das vendas mantêm a
atomicidade com estoque e itens.

## Verificação

```sh
make up
make test
make e2e-test
make cache-http-smoke
make smoke
make docker-smoke
make docker-cache-http-smoke
```

`e2e-test` (suítes `cache`, `http.cache`, `db.postgres` e `repository.register`
em `test/e2e/`) exige PostgreSQL e Redis reais: verifica round-trip JSON,
compartilhamento entre clientes, TTL, cache de nil, fallback, escrita em
outra conexão, rollback de transação interna, commits fora de ordem e
contenção de lock com `lock_timeout` de 100 ms. O teste cria tabela, terminal
e caixa próprios e remove esses dados no fim. Chaves de teste expiram.

`cache-http-smoke` usa dois processos web reais: confere acerto Redis,
resposta JSON `no-store`, atualização visível pela outra instância e três corridas
de venda contra fechamento no mesmo terminal, comparando totais e estoque.
Usa Python 3 (biblioteca padrão). `docker-cache-http-smoke` executa o mesmo
roteiro com duas instâncias em containers. O teste desativa seu terminal e
remove seu produto; os caixas, vendas e auditoria ficam no histórico.

`interop/probes/09_redis.clj` verifica o Jedis pela ponte JVM. `/metrics`
expõe `bakery_cache_hits_total`, `bakery_cache_misses_total` e
`bakery_cache_failures_total` por processo. A indisponibilidade de Redis não
retira a prontidão da aplicação, pois o banco continua atendendo as leituras.
