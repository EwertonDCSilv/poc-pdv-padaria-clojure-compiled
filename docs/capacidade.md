# Capacidade e resiliência HTTP — 11/12/2026

A aplicação mostrou capacidade útil para um piloto, com recuperação de
dependências e transações consistentes. O principal limite medido é o tempo
de espera pelo processo HTTP: mais conexões aumentam a latência sem aumentar
proporcionalmente a vazão. Separar carga entre processos ajuda. Operações
lentas de banco ou Kafka ainda atrasam todas as outras chamadas da instância.

**Correção sobre keep-alive:** a v0.0.4 já mantém conexões HTTP/1.1 por
padrão. A classificação inicial desta bateria como "sem keep-alive" estava
errada: o roteiro antigo não registrava o modo nem comprovava o reuso do
socket. O `wrk` não forçava fechamento; os clientes Python de escrita, sim,
fechavam sua conexão depois de cada operação. Os números abaixo permanecem
como registro da primeira bateria, sem constituir um controle `Connection:
close`. O [comparativo explícito](keepalive.md) mede os dois modos e verifica
a persistência.

Foram concluídas **146.601 requisições de carga**, em 21 casos de leitura,
escrita e escala, além de 15 cenários de falha/protocolo. A imagem de produção
e os fontes da aplicação foram preservados; as mudanças desta avaliação são
o roteiro, o alvo Make e este relatório. O servidor original na porta 8080
permaneceu saudável. Os ensaios usaram PostgreSQL, Redis, rede e containers
próprios, removidos ao terminar.

## Ambiente e método

- Ryzen 5 8600G, 6 núcleos/12 threads lógicas, aproximadamente 31 GB de RAM;
  máquina compartilhada com outros processos.
- Imagem da aplicação `sha256:896fc80e6c9afa4e3705006d34edcc43457492160d6a670a78756aed78e287f7`,
  compilada com `clojure-compiler:v0.0.4`.
- Cada web em Docker tinha limite de 512 MiB, sem cota de CPU. Mesmo ponto
  de entrada da aplicação: `socat` na porta externa e servidor nativo na
  porta interna. O tráfego foi local, sem TLS. O modo de conexão do `wrk`
  não foi registrado nessa bateria; as chamadas Python abriam uma conexão
  nova a cada operação.
- Base sintética com 500 produtos, 20.000 vendas e 20.000 itens de venda.
  As vendas de carga tinham um produto e pagamento em débito.
- `wrk` com até duas threads por instância, amostras de 6 s por caso,
  timeout de 3 s e percentis obtidos do histograma. Aquecimento de três GETs.
  Uma amostra de 30 s confirmou o ponto com oito conexões.
- A primeira série de leituras/escala usou PostgreSQL em tmpfs; as séries
  de confirmação, falhas e escrita usaram volume Docker próprio. O teste
  de 30 s em volume obteve resultado próximo à leitura inicial.
- As réplicas receberam carga diretamente de clientes `wrk` simultâneos,
  mantendo **32 conexões totais**. Não havia HAProxy. O resultado de escala
  mede a distribuição direta entre instâncias; inclui ajustes ainda
  necessários para colocar um balanceador na aplicação.

Os números são uma triagem local. Não são certificação de SLO, teste de
horas, medição de rede WAN ou capacidade de uma frota de lojas. Os percentis
de leitura descrevem respostas concluídas; timeouts são contados à parte.
Nas réplicas, o p99 informado é o maior p99 entre as instâncias, e não um
percentil agregado.

## Leituras em uma instância

Todas as requisições de catálogo/painel/relatório usavam uma sessão real.

| Rota/cenário | Conexões | Respostas/s | p50 | p99 | Erros observados |
|---|---:|---:|---:|---:|---|
| `/health` | 1 | 2.266,85 | 0,38 ms | 2,86 ms | 0 |
| `/health` | 16 | 2.751,62 | 5,24 ms | 900,28 ms | 0 |
| `/health` | 64 | 2.781,79 | 21,95 ms | 1.838,35 ms | 0 |
| `/produtos`, cache | 1 | 110,39 | 2,68 ms | 54,39 ms | 0 |
| `/produtos`, cache | 8 | 638,43 | 7,08 ms | 51,10 ms | 0 |
| `/produtos`, cache | 32 | 726,71 | 36,02 ms | 1.075,95 ms | 0 |
| `/produtos`, cache | 64 | 710,54 | 77,43 ms | 1.489,98 ms | 0 |
| `/produtos`, cache | 128 | 734,49 | 146,04 ms | 2.025,93 ms | 6 timeouts |
| `/produtos`, sem cache | 1 | 20,30 | 39,91 ms | 89,38 ms | 0 |
| `/produtos`, sem cache | 16 | 24,10 | 634,02 ms | 1.831,73 ms | 0 |
| `/painel`, cache | 1 | 1.484,01 | 0,58 ms | 3,00 ms | 0 |
| `/painel`, cache | 16 | 1.664,35 | 9,19 ms | 871,53 ms | 0 |
| `/relatorios`, cache | 1 | 1.427,74 | 0,60 ms | 3,05 ms | 0 |
| `/relatorios`, cache | 16 | 1.593,83 | 9,64 ms | 922,42 ms | 0 |
| `/produtos`, cache, **30 s** | 8 | **627,96** | 7,21 ms | **51,98 ms** | **0** |

A leitura de todo o catálogo inclui os 500 produtos. O cache aumenta muito
a vazão desse caminho. Na configuração medida, elevar a concorrência de 8
para 128 aumentou a vazão em aproximadamente 15%, enquanto o p99 passou de
51 ms para 2 s e apareceram timeouts. Oito conexões foi um ponto de trabalho
mais favorável para essa carga. Conexões não equivalem a usuários simultâneos.

Painel e relatórios quentes também tiveram boa vazão; a cauda subiu perto
de um segundo com 16 conexões. Esses resultados não medem somente a consulta
analítica fria: o cache HTTP tem TTL de cinco segundos e participou do teste.

## Escala de processos

Catálogo com cache, 32 conexões totais, mesmo PostgreSQL e Redis:

| Webs ativas | Conexões por web | Respostas/s somadas | Maior p99 por web | Ganho sobre uma | Eficiência de escala |
|---|---:|---:|---:|---:|---:|
| 1 | 32 | 730,28 | 1.089,52 ms | 1,00× | 100% |
| 2 | 16 | 1.279,51 | 915,64 ms | 1,75× | 87,6% |
| 4 | 8 | 1.813,44 | 123,68 ms | 2,48× | 62,1% |

Quatro processos deram a melhor combinação desta série: mais respostas e
cauda menor. A eficiência de 62,1% fica abaixo dos 80% previstos no roadmap
para a passagem de uma para quatro réplicas. Faltam perfil de CPU/JNI/JDBC,
isolamento de recursos e medições com o balanceador para atribuir a perda.
Não há evidência para projetar escala linear até dezenas de milhares de req/s.

Após o teste de 30 s, o container web usava **118,1 MiB**, contra 95,65 MiB
antes. Após a série de escala, as quatro instâncias com cache tinham amostras
entre **92,35 e 114,6 MiB**. São amostras após a carga, não picos nem prova
de ausência de vazamento. O teste não foi longo o suficiente para isso.

## CPU e RAM durante a carga — medição adicional

Uma rodada adicional coletou os contadores de cgroup v2 a cada 500 ms,
durante o trabalho. A média de CPU vem da diferença do tempo acumulado de
CPU dividida pelo tempo real da janela. **100% equivale a uma CPU lógica**;
o consumo pode passar de 100% porque o container inclui o código nativo,
a JVM e os processos `socat`. O gerador de carga fica fora desses números.

| Cenário | CPU média dos webs | Maior amostra de RAM dos webs | CPU média com PostgreSQL e Redis | Maior amostra de RAM com PostgreSQL e Redis |
|---|---:|---:|---:|---:|
| Uma instância ociosa, 5 s | 0,06% | 94,30 MiB | 0,32% | 134,16 MiB |
| Uma instância lendo catálogo, 15 s | 96,70% | 118,40 MiB | 106,41% | 158,77 MiB |
| Uma instância vendendo, 20 s | 93,91% | 126,15 MiB | 103,00% | 169,97 MiB |
| Quatro instâncias lendo catálogo, 15 s | 435,51% | 439,67 MiB | 473,69% | 490,56 MiB |

Nessa rodada, uma instância entregou 600,56 leituras/s; quatro entregaram
1.852,96/s somadas. As vendas ficaram entre 47,27 e 48,91/s, com 969 vendas
conferidas. Os números confirmam consumo próximo de uma CPU lógica por web
em carga, com aproximadamente 100–126 MiB de memória útil por instância
nesse ambiente limitado a 512 MiB por web. No conjunto de quatro webs,
PostgreSQL consumiu 29,13% de CPU em média e Redis, 9,05%.

A RAM usa a convenção do `docker stats` no Linux: memória atual do cgroup
menos `inactive_file`, que é cache de arquivos recuperável. A coleta também
preserva o valor completo do cgroup no JSON. Os máximos da tabela são os
maiores valores amostrados a cada 500 ms; não capturam necessariamente picos
mais curtos. Para os quatro webs, a soma de RAM foi calculada na mesma
amostra, evitando somar picos ocorridos em instantes diferentes.

Kafka e Mailpit não participaram dessa stack de medição. Uma amostra
separada dos cinco containers do Compose principal mostrou aproximadamente
**1,22 GiB de RAM**, incluindo web (396,6 MiB), PostgreSQL (54,64 MiB), Redis
(3,59 MiB), Kafka (757,4 MiB) e Mailpit (33,89 MiB). O web desse Compose está
**sem limite explícito de RAM**, enquanto a rodada isolada usou 512 MiB por
web. Essa amostra de serviços em execução não representa pico nem média
durante carga e não inclui processos externos aos containers.

Dados adicionais: [CPU/RAM em JSON](resultados/recursos-2026-12-11.json).
Para repetir somente essa coleta:

```sh
python3 scripts/resiliencia.py --cenarios recursos --saida target/resiliencia-recursos
```

A leitura dos contadores exige acesso aos cgroups dos containers no host
Linux do Docker. A CPU registrada nas amostras anteriores, feitas depois
da carga, indicava ociosidade e não foi usada para estimar CPU sob carga.

## Escritas, autenticação e carga mista

| Cenário | Clientes | Sucessos/s | p50 | p99 | Conferência |
|---|---:|---:|---:|---:|---|
| Vendas com um item | 1 | 46,80 | 20,57 ms | 31,36 ms | 281/281 coerentes |
| Vendas com um item | 8 | 48,71 | 160,22 ms | 213,30 ms | 301/301 coerentes |
| Login correto, 24 operações | 8 | 37,73 | 193,48 ms | 251,61 ms | 24 respostas 303 |
| Catálogo + 5 vendas/s oferecidas | 8 leitores | 378,23 leituras/s | 21,51 ms | 112,01 ms | 30 vendas confirmadas |

Nas **582 vendas**, as diferenças no banco foram exatamente: uma venda,
uma baixa de uma unidade, uma mensagem de outbox e uma auditoria para cada
resposta de venda confirmada. Não houve resposta de erro nesses dois casos.
O Kafka estava indisponível no ambiente de teste; a gravação das vendas
continuou usando a outbox. Sua entrega posterior não foi medida nesta bateria.

A fila aparece também na escrita: oito clientes aumentaram pouco a vazão
de vendas e elevaram o p99. A meta do roadmap de venda p99 abaixo de 150 ms
passou com um cliente e não passou com oito neste cenário centralizado.

Na carga mista, as 30 vendas atingiram 4,99/s, com máximo de 35,34 ms, e
as leituras ficaram aproximadamente 40% abaixo da amostra somente de leitura.
Foram registrados 2.250 acertos e 60 faltas de cache no processo. A geração
global do cache muda com as transações: uma taxa alta de acertos ainda pode
ter custo considerável quando uma falta recompõe todo o catálogo.

## Falhas controladas e protocolo HTTP

| Cenário | Resultado medido |
|---|---|
| Redis pausado, sem responder | Todas as leituras observadas continuaram em 200. Primeira: 452 ms; seguintes: 37–51 ms pelo banco. Após a retomada e o intervalo de retentativa, acertos em cerca de 2,6 ms. |
| PostgreSQL parado e iniciado | `/health` e `/ready` em 503; catálogo autenticado em 500; formulário público de login em 200. Recuperação automática em aproximadamente 10 s, sem reiniciar o web; catálogo voltou a 200. |
| Lock de produto por 4 s | Escrita demorou 4.002 ms; `/health` chamado durante a escrita demorou 3.953 ms. |
| Kafka indisponível ao simular pedido | Redirecionamento para `msg=sem-kafka` após 5.104 ms; `/health` concorrente esperou 4.704 ms. |
| Linha HTTP inválida | 400; web continuou atendendo. |
| `Content-Length` negativo | 400; web continuou atendendo. |
| Header acima de 64 KiB | 400; web continuou atendendo. |
| Método desconhecido `BOGUS` | 404; web continuou atendendo. |
| GET fragmentado com intervalo de 200 ms | 200. |
| POST fragmentado com intervalo de 200 ms | 401 esperado para as credenciais inválidas enviadas. |
| Cliente segurando header incompleto | Outra chamada a `/health` respondeu em 1,8 ms. Nesse teste, a conexão incompleta não bloqueou a instância. |
| 80 clientes desconectando com RST | Processo permaneceu vivo; chamada seguinte em 200, 132 ms. |
| SIGKILL durante venda com transação aberta e bloqueada | Desconexão do cliente; banco desfez tudo. Contagens de vendas, itens, estoque, auditoria e outbox permaneceram exatamente iguais. Reinício do container de teste até prontidão em 612 ms. |
| SIGTERM com servidor ocioso | Saída com código 0 em 174 ms. |

O tratamento de clientes lentos no transporte foi melhor que o tratamento
de um handler lento: o primeiro caso permitiu outra chamada, enquanto os
handlers esperando SQL/Kafka seguraram a instância. O teste de RST foi uma
rajada curta e não substitui uma avaliação prolongada de abuso de conexões.

Dois problemas operacionais ficaram claros. Uma falha transitória do banco
vira 500 no catálogo, e `/health` depende do próprio banco. Além disso, o
timeout de 200 ms configurado no cliente Redis não é um limite de 200 ms
para toda a requisição: o primeiro fallback levou aproximadamente 452 ms.

## Prioridades para aproveitar a capacidade

1. Limitar o tempo de espera por locks e consultas, e tratar indisponibilidade
   com resposta 503 controlada. Separar liveness de prontidão e registrar
   também os erros 500 nas métricas HTTP.
2. Colocar fila e limite de conexões por web no HAProxy, medindo o mesmo
   ensaio com 1, 2 e 4 réplicas atrás dele. A saturação acima mostrou que
   aceitar mais conexões por processo prejudica a cauda.
3. Retirar a publicação direta do botão de simulação do handler HTTP,
   usando a outbox. O fluxo de vendas já manteve gravação sem Kafka.
4. Na venda, consultar apenas os produtos solicitados: hoje ela lê o
   catálogo inteiro dentro da transação. Manter a validação e o lock no
   banco para estoque e estado do caixa.
5. Separar catálogo/preço de disponibilidade, reduzir o escopo da invalidação
   e medir custo de autenticação, snapshot e serialização. O cache atual
   continua exigindo PostgreSQL em cada acesso.
6. Repetir com mistura real de operações, mais terminais, períodos maiores,
   limites de CPU, falhas de rede e proxy. A meta de 20 mil leituras/s do
   roadmap exige cache no proxy e outra avaliação.

## Reprodução e evidência

```sh
make resiliencia

# Somente cenários específicos, com outra pasta de resultados:
python3 scripts/resiliencia.py --cenarios postgres_falha,morte_transacao \
  --saida target/resiliencia-repeticao
```

Requisitos: Docker, Python 3 e `wrk`. O alvo constrói a imagem atual da
aplicação e o roteiro cria uma stack isolada, incluindo volume anônimo de
banco. Ao terminar, remove seus containers, volume e rede. Não interrompe
os serviços do Compose principal. O alvo é diagnóstico: falhas observadas
ficam no JSON, e erro do próprio roteiro encerra com código diferente de zero.

O [JSON consolidado](resultados/resiliencia-2026-12-11.json) registra ambiente,
identidade da imagem/fontes, números e cenários válidos. As saídas completas
do `wrk` e logs estão em `target/resiliencia*/` no workspace.

Nas tentativas iniciais, o roteiro perdeu a base de teste ao reiniciar um
container com tmpfs e manteve uma porta efêmera antiga após reiniciar o web.
Esses resultados foram descartados, o roteiro foi corrigido e os cenários
foram repetidos com armazenamento persistente durante o restart e atualização
da porta. O consolidado preserva o registro dos erros do roteiro; as tabelas
de falhas acima usam as repetições válidas.
