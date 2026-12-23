# Seleção dos produtos da venda

Em 11/12/2026, o caminho de venda passou a consultar apenas os produtos com
quantidade válida no formulário. A consulta anterior carregava todo o catálogo
depois de obter o lock do caixa, mesmo para vender um único item.

`controller.caixa/vender` usa `venda/quantidades`, preservando a interpretação de
campos vazios, inválidos, repetidos e IDs com zeros à esquerda. A nova função
`repository.produtos/buscar-ids` remove duplicados, usa parâmetros SQL, mantém a
ordem por ID e limita cada consulta a 500 parâmetros. Uma lista vazia não faz SQL.
Os dados continuam sendo lidos diretamente do banco, dentro da transação.

A ordem dos locks, os preços vindos do banco, a validação de promoções, a baixa de
estoque, a outbox e a auditoria permanecem no mesmo fluxo transacional. As telas
do PDV, inclusive a resposta de erro que precisa exibir o catálogo, continuam
carregando seus dados completos.

## Resultado medido

Mesma imagem do compilador v0.0.4, flags padrão none/none, mesmo JRE Temurin 21 e
mesma imagem de execução para os dois binários. O teste monta o ELF anterior ou
otimizado em cada instância; não compara builds com bibliotecas ou flags diferentes.

AMD Ryzen 5 8600G, seis núcleos/doze CPUs lógicas; web limitado a 512 MiB, sem cota
de CPU. PostgreSQL 16 e Redis 7.4 numa stack descartável, HTTP/1.1 keep-alive e
socat com TCP_NODELAY. Sem perf/JFR durante as medições. A aplicação habitual
continuou rodando; não há isolamento exclusivo do host ou afinidade de CPU.

Foram sete pares alternados antes/depois por cenário, três segundos por rodada,
com aquecimento de quatro segundos por binário e tamanho de catálogo. A base
começou com 20 mil vendas históricas e cresceu com as vendas confirmadas do teste.
Os tamanhos foram executados na ordem 500, 5 e 5.000, nos mesmos processos; a RAM
inclui retenção das etapas anteriores. A tabela usa medianas das sete rodadas;
a coluna RAM é o maior pico amostrado entre elas.

| Produtos | Clientes | Vendas/s antes → depois | p99 ms antes → depois | CPU web ms/venda antes → depois | RAM web MiB antes → depois |
|---:|---:|---:|---:|---:|---:|
| 5 | 1 | 342,42 → 378,13 | 5,54 → 4,86 | 1,752 → 1,468 | 104,04 → 94,54 |
| 5 | 8 | 381,21 → 417,01 | 27,88 → 26,68 | 1,740 → 1,473 | 105,25 → 95,71 |
| 500 | 1 | 41,46 → 325,25 | 35,43 → 5,95 | 21,739 → 1,737 | 103,67 → 94,25 |
| 500 | 8 | 48,68 → 387,77 | 208,76 → 26,36 | 18,672 → 1,556 | 105,02 → 95,70 |
| 5.000 | 1 | 5,93 → 378,61 | 195,16 → 5,06 | 160,354 → 1,512 | 113,89 → 94,30 |
| 5.000 | 8 | 5,82 → 402,62 | 1.502,81 → 26,45 | 164,432 → 1,530 | 115,32 → 95,72 |

Com 500 produtos e oito clientes, a razão entre as medianas de vazão é 7,97×,
e a CPU do web por venda cai 91,7%. A mediana das razões calculadas dentro de cada
par é 8,19×; o resumo registra as duas informações sem misturá-las.

CPU é o tempo acumulado do cgroup do web, incluindo JVM e socat, dividido pelas
vendas; 100% de uso equivale a uma CPU lógica. A RAM é `memory.current` menos
`inactive_file`, amostrada a cada 500 ms. CPU do PostgreSQL e Redis aparece nos
artefatos brutos, separada do web. A medição por venda evita confundir maior vazão
com menor utilização absoluta. Os p99 são observações de janelas curtas, sem uma
promessa de SLO ou de desempenho em outras máquinas.

Para um item e 500 produtos, o limite inferior derivado do código para leitura das
linhas JDBC cai de 5.001 para 11 chamadas de ponte: getters, `wasNull` e `next`.
Metadados, preparação e demais consultas da venda ficam fora dessa conta. Esse
é um cálculo estático, não uma contagem por tracing.

## Verificação e reprodução

- `make test`: 200 verificações nativas e dez testes do frontend, sem falhas.
- Integração JDBC: 16 verificações, incluindo 5.000 produtos temporários, seleção
  vazia, ausentes, duplicados, mais de um lote e leitura da própria transação.
- Onze formulários HTTP executados nos dois binários: mesmos erros ou dados da
  venda/itens, incluindo descontos, promoções, CPF e campos repetidos.
- Rollback após falta de estoque e após falha forçada na outbox; três corridas
  entre venda e fechamento em processos distintos, com bloqueio de venda tardia.
- **84 rodadas e 65.584 vendas** com contagem exata de vendas, itens, movimentos,
  estoque, outbox e auditoria em cada rodada.

O teste JDBC da seleção é a suíte `repository.produtos` dos testes e2e
(`test/e2e/padaria/repository/produtos_test.clj`), que roda no `make check`
como parte de `make e2e-test`. Ele usa tabelas temporárias e não altera
produtos persistentes.

Para repetir a comparação, preserve o binário anterior antes de compilar a mudança:

```sh
mkdir -p target/performance-sale/baseline
cp target/padaria target/performance-sale/baseline/padaria
make build
```

Para compilar somente o teste sem executá-lo no banco padrão:

```sh
make "$PWD/target/e2e-test"
python3 scripts/benchmark-venda.py \
  --antes target/performance-sale/baseline/padaria --depois target/padaria \
  --teste target/e2e-test --saida target/performance-sale/nova-comparacao
```

O roteiro cria seu próprio banco, executa as verificações e remove somente os
containers/volume/rede descartáveis ao terminar. O ELF anterior original tem
SHA-256 `795ebadd59a2d69f73e855aa3752d2f72ff67310e192fe371d9130767e56eb33`;
o otimizado, `67f1ed2f7522ea68deafdfc22b0880c32310beee0767e887c8a61f0408c193cc`.

Resultados sanitizados: [JSON](resultados/otimizacao-vendas-2026-12-11.json).
Saídas originais: `target/performance-sale/`, incluindo medições de cgroup por rodada.
Entrega ligada à [issue #2](https://github.com/EwertonDCSilv/poc-pdv-padaria-clojure-compiled/issues/2).

O web local foi atualizado com a imagem
`sha256:c4676f8f552ce7010a3b64e993d489c0b568b140e33dbf60a97b057a539f4bf2`.
O hash do ELF no container confere com o otimizado acima; o healthcheck passou
e três chamadas a `/health` retornaram 200 no mesmo socket keep-alive da porta 8080.
