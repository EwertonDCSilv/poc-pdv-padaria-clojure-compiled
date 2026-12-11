# Keep-alive comprovado e comparativo — 11/12/2026

**Correção do diagnóstico anterior:** `clojure-compiler:v0.0.4` já oferece
persistência HTTP/1.1 por padrão. O servidor que estava em execução atendeu
três requisições no mesmo socket, sem `Connection: close`. O roteiro antigo
não forçava fechamento no `wrk`; portanto suas leituras não constituem um
baseline sem keep-alive. Os clientes Python de venda abriam e fechavam uma
conexão por chamada.

O trabalho desta rodada tornou o modo de conexão explícito no benchmark e
habilitou o reuso também nos clientes Python de escrita. No servidor da
aplicação, foi ajustado o relay `socat` com **TCP_NODELAY nos dois lados**.
O keep-alive continua sendo provido pelo runtime v0.0.4, sem alterar a versão
do compilador nem acrescentar um servidor JVM.

## Prova da conexão persistente

O teste `persistencia` verifica a identidade do objeto de socket e a porta
local, além de ler cada corpo inteiro antes de enviar a próxima requisição:

- Seis GETs, alternando `/health` e catálogo autenticado, no mesmo socket.
- Mil requisições HTTP/1.1 em uma conexão: apenas a resposta 1.000 pediu
  fechamento, seguida por EOF, conforme o limite do runtime.
- `Connection: close` e HTTP/1.0 encerraram a conexão após uma resposta.
- GET/POST fragmentados, header incompleto, requisições inválidas e uma
  rajada de 80 desconexões foram repetidos na imagem final; o web permaneceu
  vivo. Os GETs fragmentados retornaram 200 e o POST de login com credenciais
  inválidas retornou 401.

Além disso, o `wrk` registra os headers de resposta e os contadores TCP da
namespace de rede. No primeiro controle do catálogo, 5.134 respostas em
`close` geraram 10.286 aberturas TCP passivas; 4.924 respostas persistentes
geraram 18. Os contadores incluem os dois segmentos TCP do `socat`.

## Resultado na imagem final

Mesma base sintética (500 produtos e 20.000 vendas), PostgreSQL e Redis
próprios, web limitado a 512 MiB, sem cota de CPU. Cada caso durou 8 s.
O `wrk` enviou explicitamente `Connection: close` ou `Connection: keep-alive`.
Os dois modos usaram o mesmo binário e o mesmo relay com TCP_NODELAY.

Imagem final:
`sha256:75b458c4e88bce2177b5e9874e995b9cc0b7763ed9373fbc5d151746f575c8d4`.

| Cenário | Conexões | Respostas/s close | Respostas/s keep-alive | p99 close | p99 keep-alive |
|---|---:|---:|---:|---:|---:|
| `/health` | 16 | 2.261,63 | 2.742,18 | 757,28 ms | 1.023,53 ms |
| `/produtos` | 8 | 545,52 | 615,50 | 73,94 ms | 57,00 ms |
| `/produtos` | 32 | 564,04 | 654,36 | 1.392,51 ms | 1.100,50 ms |
| `/produtos` | 128 | 629,30 | 668,00 | 1.453,92 ms | 2.284,35 ms |
| `/produtos`, 4 webs | 32 totais | 1.494,69 | 1.931,37 | 392,32 ms | 113,39 ms |

Nas quatro instâncias, os clientes distribuíram a carga diretamente, oito
conexões por web, sem balanceador. O p99 da linha é o maior p99 entre os
webs, e não o percentil agregado. Houve 15 timeouts no catálogo persistente
com 128 conexões, e nenhum nesse caso com `close`; os percentis consideram
respostas concluídas. Não houve status HTTP inesperado nos casos de leitura.

## CPU e memória

Contadores de cgroup v2 coletados a cada 500 ms. CPU média: 100% representa
uma CPU lógica. RAM: maior amostra de memória útil, descontando cache de
arquivos inativo, como no `docker stats` Linux.

| Cenário | CPU web close | CPU web keep-alive | RAM web close | RAM web keep-alive |
|---|---:|---:|---:|---:|
| `/health`, 16 conexões | 216,86% | 92,87% | 104,99 MiB | 102,73 MiB |
| Catálogo, 8 conexões | 140,88% | 101,27% | 117,25 MiB | 113,50 MiB |
| Catálogo, 32 conexões | 135,95% | 100,59% | 118,92 MiB | 119,34 MiB |
| Catálogo, 128 conexões | 140,30% | 101,62% | 138,04 MiB | 135,68 MiB |
| Catálogo, 4 webs somados | 561,73% | 410,29% | 458,37 MiB | 444,89 MiB |

O catálogo com oito conexões ganhou aproximadamente 13% de vazão e consumiu
28% menos CPU no web. As quatro instâncias ganharam aproximadamente 29%
de vazão e consumiram 27% menos CPU nos webs. Com PostgreSQL e Redis,
o conjunto de quatro webs usou CPU média de 600,78% em `close` e 448,53%
em keep-alive; maiores amostras de RAM de 510,45 e 496,96 MiB.

## Vendas em conexão persistente

Cada thread mantém seu próprio socket; o controle `close` abre uma nova
conexão por venda. Os quatro casos confirmaram **1.582 vendas**, com
variações de estoque, outbox e auditoria exatamente iguais aos sucessos HTTP.

| Clientes | Vendas/s close | Vendas/s keep-alive | p99 close | p99 keep-alive |
|---|---:|---:|---:|---:|
| 1 | 46,82 | 48,84 | 32,21 ms | 33,44 ms |
| 8 | 49,77 | 50,34 | 208,45 ms | 204,01 ms |

Durante o diagnóstico com o relay antigo, uma conexão persistente de venda
obteve apenas 22,75 vendas/s. A repetição do mesmo binário com TCP_NODELAY
obteve 48,75/s. O ajuste foi incorporado ao ponto de entrada e a imagem
final confirmou 48,84/s. Não há evidência de que persistência, sozinha,
aumente muito a vazão desse caminho de escrita; o trabalho do handler e a
fila continuam presentes.

## Interpretação e reprodução

O benefício claro é a redução do trabalho de conexão e da CPU, com ganho
de vazão em leitura distribuída. Keep-alive não eliminou a cauda de latência
sob alta concorrência nem os timeouts. São rodadas curtas em máquina
compartilhada, com `close` antes de keep-alive em cada par, sem intervalo de
confiança. Não representam ganho garantido de SLO em produção.

```sh
make keepalive

# Somente a prova funcional de persistência e os testes de protocolo:
python3 scripts/resiliencia.py --cenarios persistencia,protocolo \
  --saida target/keepalive-protocolo

# Modo explícito numa rodada específica:
python3 scripts/resiliencia.py --cenarios sustentada --conexao keep-alive \
  --saida target/keepalive-sustentada
```

Evidências:

- [Comparativo final e recursos](resultados/keepalive-final-2026-12-11.json).
- [Controle anterior ao ajuste do relay](resultados/keepalive-2026-12-11.json).
- [Diagnóstico TCP_NODELAY sem trocar o binário](resultados/keepalive-nodelay-2026-12-11.json).
- [Verificação de protocolo na imagem final](resultados/keepalive-protocolo-2026-12-11.json).

Os arquivos brutos de `wrk`, contadores TCP, amostras de recursos e logs
estão nas pastas `target/keepalive-*` do workspace. Os ensaios criam e removem
seus próprios containers, banco e rede. O alvo `make keepalive` constrói a
imagem, mas não substitui automaticamente o web do Compose principal.
