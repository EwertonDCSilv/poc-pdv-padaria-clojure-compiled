# Cache Redis e concorrência

Incremento da Fase 2 de `external_plan/ROADMAP_REDE_PADARIAS.md` (plano local).
O compilador usa `ghcr.io/ewertondcsilv/clojure-compiler:v0.0.4`, fixado por
digest em `docker/compilador.Dockerfile`.

## Execução

`make up` sobe também Redis 7.4 em `127.0.0.1:6380`. Em containers, os
processos usam `redis://redis:6379/0`. O cliente é o
[Jedis 8.1.0](https://redis.io/docs/latest/develop/clients/jedis/), síncrono,
com pool de até duas conexões e timeouts de conexão/socket de 200 ms. A
espera pelo pool também tem limite de 200 ms.

`CACHE_ATIVO=false` desliga o cache. `CACHE_PREFIXO` isola aplicações no mesmo
Redis (padrão `padaria:v4`). `REDIS_URL` aceita URI com autenticação, banco e
TLS (`rediss://`). Não grave credenciais no repositório.

| Camada | Conteúdo | TTL máximo |
|---|---|---|
| Repositório | Produtos por busca e por ID | 30 s |
| Consulta do painel | Cinco produtos mais vendidos nos últimos 30 dias | 60 s |
| Respostas HTTP | GET autenticado de `/produtos`, `/produtos/:id`, `/pedidos`, `/pedidos/:id`, `/painel` e `/relatorios` | 5 s |

O cache HTTP é privado no servidor: autorização e consulta da sessão ocorrem
em toda requisição. A identidade inclui usuário, papel, loja, terminal,
filtros ordenados, dia e representação HTML/JSON. Apenas respostas 200 sem
`Set-Cookie` são armazenadas. O navegador continua recebendo `no-store`.
Senhas, tokens e respostas de login não entram no cache.

## Consultas e atualizações

O ponto explícito de definição é `pg/com-cache`, ao lado da consulta no
repositório ou no adaptador HTTP. O valor é JSON, com chaves opacas SHA-256.
Miss calcula uma vez; falha no Redis consulta o banco e suspende novas
tentativas por cinco segundos. Exceções do cálculo propagam normalmente.

A geração da chave inclui banco, identidade JDBC, início do servidor
PostgreSQL e seu snapshot MVCC atual. Esse
[snapshot](https://www.postgresql.org/docs/16/functions-info.html#FUNCTIONS-PG-SNAPSHOT)
descreve a visibilidade das transações. Uma escrita confirmada muda a geração
que as próximas leituras usam. Isso cobre web, worker, tarefas e SQL direto,
inclusive commits fora de ordem. Rollback não publica dados intermediários.
Entradas antigas expiram pelo TTL; não há `KEYS`, `FLUSHDB`, nem necessidade
de invalidar Redis depois de um commit.

Dentro de `pg/transacao`, `pg/com-cache` sempre consulta o banco. A conexão
JDBC fica fixa até o commit/rollback, sem reconexão intermediária. Chamadas
internas a `pg/transacao` participam da transação externa e não fazem commit
independente; exceções devem chegar ao limite externo para desfazer a operação.

Esta estratégia prioriza coerência neste incremento: cada acesso cacheável
ainda consulta o snapshot no PostgreSQL e qualquer escrita no cluster pode
reduzir os acertos, mesmo sendo de outro domínio. Ela não atende, por si só,
à meta futura de 20 mil leituras/s sem chegar ao backend. Invalidação por
domínio, cache público no proxy, cache de sessão, idempotência de vendas e
medições de carga continuam como próximos itens da Fase 2.

## Locks e transações de escrita

Venda, confirmação de PIX, cancelamento, sangria/suprimento e fechamento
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
make cache-test
make cache-http-smoke
make smoke
make docker-smoke
make docker-cache-http-smoke
```

`cache-test` exige PostgreSQL e Redis reais: verifica round-trip JSON,
compartilhamento entre clientes, TTL, cache de nil, fallback, escrita em
outra conexão, rollback de transação interna, commits fora de ordem e
contenção de lock com `lock_timeout` de 100 ms. O teste cria tabela, terminal
e caixa próprios e remove esses dados no fim. Chaves de teste expiram.

`cache-http-smoke` usa dois processos web reais: confere acerto Redis,
separação HTML/JSON, atualização visível pela outra instância e três corridas
de venda contra fechamento no mesmo terminal, comparando totais e estoque.
Usa Python 3 (biblioteca padrão). `docker-cache-http-smoke` executa o mesmo
roteiro com duas instâncias em containers. O teste desativa seu terminal e
remove seu produto; os caixas, vendas e auditoria ficam no histórico.

`interop/probes/09_redis.clj` verifica o Jedis pela ponte JVM. `/metrics`
expõe `padaria_cache_acertos_total`, `padaria_cache_faltas_total` e
`padaria_cache_falhas_total` por processo. A indisponibilidade de Redis não
retira a prontidão da aplicação, pois o banco continua atendendo as leituras.
