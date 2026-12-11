# Limitações encontradas

Este documento registra o que o clojure-native (master `f699f62`, de
09/12/2026) não fez, ou fez de forma diferente do Clojure na JVM, durante a
construção deste projeto. Todos os casos foram observados em binários
compilados. A seção 10 trata de outra coisa: decisões de escopo da própria
aplicação.

Desde 10/12/2026, o projeto compila com a imagem Docker publicada do merge
`eb27a75` do master (tag `sha-eb27a75`, ver a seção 8), que traz o reader
novo. Com ela, os literais hexadecimais passaram a funcionar, e
`padaria.pix` os usa. As outras limitações da seção 6 e as das seções 5 e 8
foram sondadas de novo na mesma data e continuam iguais: `(set (keys m))`,
comparação com três argumentos, operações de bits, `System/nanoTime` e `-o`
relativo.

Em 11/12/2026, o build passou à imagem `v0.0.4` (digest no Dockerfile).
A nova sonda `interop/probes/09_redis.clj` confirmou `RedisClient` do Jedis
8.1.0, configuração de timeout, `psetex`, `get`, `pttl` e `close`. Para gerar
as chaves SHA-256 do cache, `String.getBytes` não atravessou de volta como
`byte[]` para `MessageDigest` (recebido como null). O contorno usa
`StandardCharsets.UTF_8.encode` e `MessageDigest.update(ByteBuffer)`, mantendo
o buffer na JVM. `make cache-test` valida esse caminho no binário nativo.
As contagens de sondas abaixo são históricas, de 09 e 10/12.

As limitações da ponte estão detalhadas no épico
[#593](https://github.com/EwertonDCSilv/clojure-compiler/issues/593) do compilador e nas suas sub-issues (#594 a #609). As
lacunas do núcleo apontam para as issues de compatibilidade correspondentes.

As sondas de `interop/` reproduzem os casos da ponte Java. Rode
`make interop-probes`; o relatório fica em `target/interop/relatorio.txt`. As
execuções de 09/12/2026, com o binário local, e de 10/12/2026, com a imagem,
deram o mesmo resultado:

- 97 casos OK e 22 FALHA;
- 5 programas que, como esperado, não compilam (`interop/nao_compila/`);
- 5 programas que derrubam o processo (`interop/fatais/`).

Cada linha do relatório tem o formato `OK | caso | valor` ou
`FALHA | caso | erro`.

## 1. Efeito na arquitetura

Várias decisões do projeto existem por causa das limitações abaixo:

| Decisão | Limitação que a motivou |
|---|---|
| Web e worker são binários separados; o worker consome o Kafka num laço de `poll` | O servidor HTTP é single-thread e bloqueia no `accept`; a ponte não aceita threads nem callbacks (seções 4 e 9) |
| `send` do produtor é síncrono (`Future.get` com 10 s de timeout) | Não há como passar um `Callback` Java (seção 4) |
| A configuração do Kafka usa `Properties` com `doto`/`.put`; tópicos vão em `List/of` | Mapas e vetores nativos chegam ao Java como `null` (seção 2) |
| Hash de senha e tokens ficam inteiramente do lado Java; só hexadecimal cruza a ponte | Arrays de bytes não atravessam a ponte em nenhum sentido (seção 2) |
| O adaptador JDBC converte cada linha em mapa com `long`/string, e nenhum handle sai dele | Handles Java são opacos para o core e alguns usos derrubam o processo (seções 2 e 3) |
| O JSON é lido com o parser streaming do Jackson e escrito com `JsonNodeFactory` | `writeValueAsString` não aceita dados nativos e iterar `fieldNames()` falha (seção 2) |
| Dinheiro circula como string decimal e só é calculado com métodos de `BigDecimal` | `+` com `BigDecimal` é fatal e `bigdec` não existe (seções 3 e 4) |
| Eventos de status, vendas e encomendas e todos os e-mails passam por uma outbox no PostgreSQL, entregue pelo binário `padaria-tarefas` | Sem threads, enviar durante a requisição prenderia o servidor single-thread pelo timeout do Kafka ou do SMTP (seções 4 e 9) |
| O CRC16 do PIX é calculado com `quot`/`mod`, e as constantes são decimais | Não há operações de bits, e o master não lê literais hexadecimais (seção 6) |
| O QR Code é lido célula a célula com `BitMatrix.get` e vira um caminho SVG | Arrays e coleções Java não atravessam a ponte (seção 2) |
| Os métodos dos multimétodos recebem parâmetros simples e desestruturam num `let` | `defmethod` com parâmetros desestruturados não compila (seção 4) |

## 2. Ponte JVM: valores que cruzam a fronteira

Objetos Java chegam ao código nativo como handles opacos. Escalares e strings
são copiados. O que não for escalar nem string não atravessa para o Java.

| Caso | Observado | Contorno no projeto |
|---|---|---|
| Vetor ou mapa nativo como argumento Java (`ArrayList.`, `HashMap.`, `KafkaProducer` com `Map`, `subscribe` com vetor) | Chega como `null`, e o Java lança `NullPointerException`. Com o `null`, a escolha de sobrecarga também varia: `subscribe` caiu ora em `subscribe(Pattern)` (`Topic pattern to subscribe to cannot be null`), ora em `subscribe(Collection)` (`Topic collection …`), em execuções diferentes do mesmo binário | `doto (ArrayList.) (.add …)`, `Properties`, `List/of`, `Collections/singletonList` |
| Mapa ou vetor nativo em `ObjectMapper.writeValueAsString` | `{:kind :jvm-unsupported-value, :message "valor nativo sem equivalente Java na ponte"}` | Árvore de `JsonNode` montada nó a nó (`padaria.json/escrever`) |
| Array de bytes nativa passada ao Java (`MessageDigest`, `Arrays/toString`, `SecureRandom.nextBytes`) | `:jvm-unsupported-value` ou `NullPointerException` | Os bytes nascem no Java: `HexFormat.parseHex` cria o `byte[]`, e `nextBytes` o preenche (`padaria.seguranca`) |
| `byte[]`, `char[]` ou `int[]` devolvido pelo Java | Fica como handle. `count` dá 0; `alength`/`aget` falham com `:unsupported-host-call`; o `int[]` de `executeBatch` é ilegível | `HexFormat.formatHex` para ler bytes; o projeto não usa `executeBatch` |
| Base64 do registro nativo com `byte[]` Java | O handle chega como `nil` | `HexFormat` |
| `count` sobre handle (`ArrayList`) | Devolve 0, sem erro | `.size` |
| `get` sobre handle de `HashMap` | Devolve `nil`, sem erro | `.get` |
| `List` devolvida pelo Java | Continua handle (`vector?` dá `false`) | `.iterator` + `.hasNext`/`.next` num `loop` |
| `=` entre handles equivalentes | Compara referência: `(= (List/of "a") (List/of "a"))` dá `false`. Dois UUIDs iguais em `into #{}` dão 2 elementos, e um handle usado como chave de mapa nativo não é encontrado | Comparar `str`; usar `.compareTo` em `BigDecimal`; não usar handles como chave |
| `class`/`type` de handle | `"java.lang.Object"` | `(.getName (.getClass x))` |
| Método varargs (`List/of` com 12 argumentos) | `No matching method of found taking 12 args`. Só as sobrecargas de aridade fixa do JDK (até 10) funcionam | Montar com `ArrayList` |
| Iterador de classe não pública (`ObjectNode.fieldNames()` → `LinkedHashMap$LinkedHashIterator`) | `IllegalAccessException` | Parser streaming do Jackson (`padaria.json/ler`) |
| `ex-message` de algumas exceções Java (ex.: `JsonEOFException`) | `nil` | `(or (ex-message e) (.getMessage e))` |
| `System/getProperty "java.version"` | Compila, mas devolve `nil` | Não usado |

Funcionou sem contorno:

- **JDBC:** `PreparedStatement`, `ResultSet` e metadados, transação com
  `setAutoCommit`/`commit`/`rollback`, `getGeneratedKeys`, `getSQLState`
  (23505), `setObject` com `nil` e `with-open`. `createStatement` + `execute`
  roda os scripts DDL de várias instruções das migrações.
- **Kafka:** `KafkaProducer`/`KafkaConsumer`, `send` + `Future.get` com
  `TimeUnit`, `poll` com `Duration`, `commitSync` e `with-open`.
- **Jackson:** `readTree`, `path`/`get`, `asText`, `decimalValue`, `elements`,
  `ObjectNode.put` com cada sobrecarga, `putArray`, captura de
  `JsonProcessingException`.
- **Números e tempo:** `BigDecimal` (`add`, `multiply`, `divide` e `setScale`
  com `RoundingMode`, `compareTo`, `ZERO`), `NumberFormat` pt-BR e `java.time`
  (`Instant`, `ZonedDateTime`, `LocalDate/parse`, `DateTimeFormatter`,
  `ChronoUnit`, `Duration`).
- **QR Code (zxing 3.5):** `QRCodeWriter.encode` com `BarcodeFormat/QR_CODE`,
  `BitMatrix.getWidth` e `BitMatrix.get`.
- **E-mail (Jakarta Mail com Eclipse Angus):** `Session/getInstance` com
  `Properties`, `MimeMessage`, `Transport/send` e a classe aninhada
  `Message$RecipientType/TO`, tanto por `:import` quanto pelo nome
  qualificado. O `InternetAddress[]` de `InternetAddress/parse` volta ao Java
  como handle sem problema.
- **Outros:** `UUID`, constantes de enum, `ThreadLocalRandom`,
  `SecureRandom`, PBKDF2 com handles (cerca de 80 ms para 120 mil iterações),
  `MessageDigest/isEqual`.
- **Exceções:** `catch` por classe Java, `getCause` e `throw` de exceção Java
  criada no nativo.
- **Sintaxe:** `doto`, `..`, `(. obj metodo)`, `new`, nome totalmente
  qualificado sem `import`, `instance?`, type hints e `pr-str` de handle.

## 3. Ponte JVM: erros fatais

Os casos abaixo encerram o processo com código 1, mesmo dentro de
`try`/`catch Throwable`. Não há como tratá-los:

| Forma | Mensagem |
|---|---|
| `seq`, `doseq`, `into` ou `vec` sobre handle Java (`Iterable` do Jackson, array Java) | `erro: first: não é uma sequência` |
| `(+ big-decimal 1)` | `erro: argumento não-numérico em +` |

Regra adotada no projeto: um handle nunca é passado a funções de sequência ou
de aritmética do core. Os laços usam `.iterator`, e as contas usam métodos de
`BigDecimal`.

## 4. Ponte JVM: callbacks, threads e tipos

- `reify` só aceita `clojure.lang.IReduceInit` (E0100: `reify não suportado
  para Runnable`). Não há `Runnable`, `Function`, `Callback` do produtor
  Kafka nem `ConsumerRebalanceListener`.
- `proxy` não existe (E0101).
- `.forEach` com uma `fn` nativa lança `NullPointerException`: a `fn` não
  vira `Consumer`.
- `future` existe, mas executa de forma síncrona. `promise`, `agent` e
  `locking` não existem (E0101).
- `extend-protocol`/`extend-type` para classe Java não compila (E0100: `tipo
  desconhecido em extend-type: java.util.Date`).
- Uma classe usada como valor (`java.util.Date` ou `RoundingMode` sozinho)
  não resolve (E0101). Membros estáticos funcionam, como `RoundingMode/HALF_UP`
  e `RoundingMode/valueOf`.
- Campos públicos não funcionam: `(.-x ponto)` e `(.x ponto)` dão `No
  matching method -x`. `set!` não existe.
- `bean`, `memfn`, `into-array`, `bigdec`, `hash` e `cast` não existem.
- `defmethod` com parâmetros desestruturados, como `[{:keys [total]} recebido]`
  ou `[[_ v]]`, não compila. A mensagem engana: E0101 `função não resolvida:
  defmethod`. Com parâmetros simples funciona, e o projeto desestrutura num
  `let` (`padaria.model.venda/liquidar`). Issue [#421](https://github.com/EwertonDCSilv/clojure-compiler/issues/421).
- Funcionam: `defmulti`/`defmethod` com despacho por string e `:default`,
  `defprotocol` com `defrecord`, `delay`, `memoize` e `atom`.

## 5. Classes do registro nativo

`String`, `System`, `Thread`, `Integer`, `Math` e `Class` são atendidas pelo
runtime nativo e não caem na JVM, mesmo com `--jvm-interop`. Um membro fora do
registro dá erro de compilação:

- E0141 (`membro do host não suportado`): `String/join`, `String/format`,
  `System/currentTimeMillis`, `System/nanoTime`, `System/exit`,
  `Thread/sleep`, `Thread.`, `Math/round`, `Math/floorMod`, `Class/forName`,
  `Long/toHexString` e `Integer/toHexString`.
- E0100 (`referência qualificada não resolvida`): `Integer/MAX_VALUE` e
  `Long/MAX_VALUE`.

Funcionam: `Long/parseLong`, `Integer/parseInt`, `Double/parseDouble`,
`Character/isDigit` e `System/getenv`.

Contornos usados:

- `clojure.string/join` no lugar de `String/join`;
- `Instant/now` no lugar de `System/currentTimeMillis` e de `System/nanoTime`
  (a latência de `/metrics` vem de `padaria.metricas/agora-us`, em
  microssegundos);
- `ThreadLocalRandom` para sorteios;
- `(throw (ex-info …))` não capturado no lugar de `System/exit`, o que dá
  código de saída 1;
- `TimeUnit/SECONDS` + `.sleep` no lugar de `Thread/sleep`.

Issues: [#605](https://github.com/EwertonDCSilv/clojure-compiler/issues/605) (membros fora do registro sob `--jvm-interop`) e
[#606](https://github.com/EwertonDCSilv/clojure-compiler/issues/606) (`System`, `Thread` e limites de `Long`/`Integer`).

## 6. clojure.core no binário nativo

| Caso | Observado | Contorno |
|---|---|---|
| `(set coll)` | Se comporta como `hash-set`: `(set [1 2 2])` devolve `#{[1 2 2]}`, e `(set (keys m))` devolve `#{(:a :b)}`. Issue [#609](https://github.com/EwertonDCSilv/clojure-compiler/issues/609) | `(into #{} coll)` |
| `shuffle` | Não existe (E0101) | Fisher-Yates com `ThreadLocalRandom` (`padaria.ifood/embaralhar`) |
| `(apply println …)` | E0100: `primitiva variádica println como valor ainda não é compilável` | `(println (str/join " " partes))` |
| `format "%.2f"` | `format: diretiva não suportada %.` | `BigDecimal.setScale` e `NumberFormat` |
| `clojure.test` | Não suportado | Verificador mínimo em `test/padaria/teste.clj` |
| Operações de bits (`bit-and`, `bit-xor`, `bit-shift-left`) | Não existem (E0101). Issue [#526](https://github.com/EwertonDCSilv/clojure-compiler/issues/526) | XOR aritmético com `quot`/`mod` (`padaria.pix/xor`) |
| `rem` | Não existe (E0101). Issue [#525](https://github.com/EwertonDCSilv/clojure-compiler/issues/525) | `mod` e `quot`, com operandos não negativos |
| Literal hexadecimal (`0x8000`) | E0022 `número inválido` no master `f699f62`. **Resolvido** na imagem `sha-eb27a75` (issue [#17](https://github.com/EwertonDCSilv/clojure-compiler/issues/17)): `0x1021`, octal `017` e `\u00e9` são lidos como na JVM | Nenhum: `padaria.pix` usa `0x1021` e `0xFFFF` |
| Comparação com 3 ou mais argumentos (`(<= 0 h 23)`) | E0105 `aridade inválida para primitiva (3 args)` | Duas comparações com `and` (`padaria.model.promocao`) |
| Transdutores | `transduce` e `sequence` não existem (E0101). `(into [] (map inc) xs)` dá E0103 `aridade errada ao chamar into: recebeu 3`. Issue [#553](https://github.com/EwertonDCSilv/clojure-compiler/issues/553) | `(into #{} (map f xs))`, `mapv` e `reduce` |
| `parse-long`, `parse-double` | Não existem (E0101). Issue [#401](https://github.com/EwertonDCSilv/clojure-compiler/issues/401) | `Long/parseLong` dentro de `try` |
| `frequencies`, `update-vals`, `update-keys`, `not-empty`, `partition-all`, `iterate`, `cycle`, `keep-indexed`, `max-key`, `tree-seq`, `trampoline`, `run!`, `rand-nth`, `random-uuid`, `abs` | Não existem (E0101). Issues [#547](https://github.com/EwertonDCSilv/clojure-compiler/issues/547) e [#554](https://github.com/EwertonDCSilv/clojure-compiler/issues/554) | `reduce`, `group-by`, `loop`/`recur`, `doseq` e `(when (seq x) x)` |
| `str/upper-case`, `str/lower-case` e `.toUpperCase` | Só convertem ASCII: `"pão de queijo"` vira `"PãO DE QUEIJO"`. Issue [#558](https://github.com/EwertonDCSilv/clojure-compiler/issues/558) | O payload do PIX remove os acentos antes de converter (`padaria.pix/ascii`) |

Funcionaram sem contorno: `group-by`, `reduce-kv`, `juxt`, `cond->`, `keep`,
`merge-with`, `zipmap`, `partition-by`, `sort-by`, `distinct`, `mapcat`,
`map-indexed`, `split-with`, `some-fn`, `every-pred`, `fnil`, `reduced`,
`volatile!`, `letfn`, `condp`, `case`, `for` com `:when`, `sorted-map`,
`re-seq`, `str/replace` com função e `format` com `%s` e `%05d`.

## 7. Locale

Depois que a JVM é carregada, o runtime nativo passa a formatar doubles
conforme o `LC_NUMERIC` do processo. Com `LC_NUMERIC=pt_BR.UTF-8`, que é o
valor desta máquina:

```text
antes da JVM:  12.5 0.1
depois da JVM: 12,5.0 0,1.0 2,5.0
```

Com `LC_NUMERIC=C.UTF-8`, a saída continua `12.5 0.1 2.5`. A causa provável é
que a JVM chama `setlocale` ao iniciar e o runtime formata doubles com a
biblioteca C; isso não foi verificado no código.

Contorno: o `Makefile` exporta `LC_NUMERIC=C.UTF-8`. Ao rodar os binários
fora do `make`, exporte a mesma variável. A aplicação evita doubles de
qualquer forma: dinheiro circula como string decimal.

## 8. Build

- `build -o` com caminho relativo dentro de um subdiretório falha com `erro
  ao escrever objeto: No such file or directory (os error 2)`, mesmo quando o
  diretório existe. Com caminho absoluto funciona, e o `Makefile` usa só
  caminhos absolutos.
- O classpath de `--jvm-classpath` fica embutido no binário com caminhos
  absolutos. Mover `lib/` ou o projeto exige recompilar, ou definir
  `CLJN_JVM_CLASSPATH` na execução, que substitui o classpath gravado. A
  imagem da aplicação (`docker/app.Dockerfile`) usa o segundo caminho: o
  ponto de entrada aponta `CLJN_JVM_CLASSPATH` para os jars de `/app/lib`, na ordem de
  `deps.txt`: versões antigas que continuem em `lib/` ficam de fora.
- O build da ponte exige um JDK (`javac` para a classe da ponte e os headers
  JNI), e a execução exige `JAVA_HOME` para localizar `libjvm`. O binário é
  nativo, mas cada processo que faz uma chamada Java carrega uma JVM inteira.
- A imagem publicada do compilador (`ghcr.io/ewertondcsilv/clojure-compiler`)
  não traz JDK; a documentação dela avisa que `--jvm-interop` precisa de um.
  Contorno: `docker/compilador.Dockerfile` copia o JDK 21 do Eclipse Temurin
  para dentro da imagem publicada.
- O Makefile passa caminhos absolutos do host em `-o` e em
  `--jvm-classpath`. Por isso o container do compilador monta o projeto no
  mesmo caminho do host (`scripts/clojure-native-docker.sh`). Montado em
  `/work`, como no exemplo da imagem, o `-o` apontaria para um diretório que
  não existe dentro do container.
- A imagem é só linux/amd64. Os binários gerados nela dependem apenas da
  `libc` e pedem glibc 2.34 ou mais nova no host.

## 9. Servidor HTTP nativo

- É síncrono e single-thread: uma requisição lenta segura todas as outras.
  Neste projeto isso aparece em dois pontos:
  - o login calcula PBKDF2 (cerca de 80 ms);
  - com o Kafka fora do ar, cada publicação espera `max.block.ms` (5 s), e
    simular ou mudar status trava o servidor por esse tempo.
- A aplicação abre o listener em `127.0.0.1`, sem TLS. Num container, essa porta não é
  alcançável de fora, nem pelo `ports` do Compose. Contorno do modo container
  (`docker/app-entrypoint.sh`): o web escuta em `127.0.0.1:8081`, e um
  `socat` em `0.0.0.0:8080` repassa as conexões. O custo é um processo e um
  salto a mais por conexão. A v0.0.4 também oferece bind IPv4 explícito na
  primitiva `http-server-open`; a aplicação ainda usa o loopback.
- **Atualização verificada em 11/12/2026:** a v0.0.4 mantém HTTP/1.1
  persistente por padrão e multiplexa as conexões com epoll. Foi comprovado
  o reuso do mesmo socket no servidor em execução. O relato anterior de
  `connection: close` obrigatório era histórico e não descrevia essa imagem.
  `Connection: close` do cliente, HTTP/1.0 e rejeições de protocolo fecham a
  conexão. O runtime limita cada conexão a 1.000 respostas e 30 s ociosa,
  mantendo o limite de 64 KiB por requisição. O comparativo explícito fica
  em `docs/keepalive.md`.
- Os headers da resposta são um mapa com chaves keyword, então só cabe um
  `Set-Cookie` por resposta.
- Não há streaming nem SSE: cada resposta sai inteira. A lista de pedidos e o
  painel consultam o backend a cada 5 s e 30 s, respectivamente.
- Depois de 30 s ocioso, o `accept` lança `{:kind :accept-timeout}`. O laço
  em `padaria.http.server` trata isso e volta a esperar.
- SIGINT/SIGTERM fazem o `accept` devolver `nil`, e o servidor fecha o banco
  e o produtor Kafka no `finally`.
- O worker não usa o servidor HTTP e não tem esse tratamento: Ctrl+C encerra
  o processo com código 130 sem executar o `finally`. Os offsets do lote em
  andamento não são confirmados, o lote é reprocessado na execução seguinte, e
  a gravação idempotente absorve as repetições.
- Em container, o `docker stop` manda SIGTERM, e o efeito é o mesmo: worker e
  tarefas saem na hora, com código 143, enquanto o web sai com 0. Sem o
  `close`, o consumidor não sai do grupo, e o Kafka só o remove quando a
  sessão expira (45 s). Até lá, um worker novo não recebe partições. Um smoke
  rodado logo após `make docker-down` falhou assim; `make docker-smoke`
  agora espera o grupo ficar vazio.

## 10. Limitações da aplicação (escopo, não do compilador)

- **iFood simulado.** O evento segue um formato inspirado no `PLACED` do
  iFood, mas não é o contrato oficial. Não há integração com a API real (OAuth,
  polling ou webhook); o simulador e o botão "Simular pedido" publicam
  diretamente em `ifood.pedidos`.
- **Outbox com entrega at-least-once.** Eventos e e-mails são gravados na
  mesma transação da mudança e entregues pelo `padaria-tarefas`, com novas
  tentativas a cada 2^n s (no máximo 5 min). Se o processo cair entre o envio
  e a marcação, a mensagem sai de novo. Só o botão "Simular pedido" publica
  direto no Kafka; com o Kafka fora do ar, a tela avisa (`sem-kafka`).
- **Entrega at-least-once.** O commit dos offsets acontece depois do lote.
  Duplicatas são descartadas por `ifood_id UNIQUE` com `ON CONFLICT DO
  NOTHING`, o que também consome valores da sequência: os ids dos pedidos
  podem pular números.
- **Um worker por vez.** `make worker` e `make smoke` usam o mesmo consumer
  group (`padaria-worker`); se rodarem juntos, um rouba partições do outro.
- **Estoque.** Toda mudança passa pelo livro `movimentos_estoque`. Venda no
  caixa e perda acima do saldo são recusadas (422). Já o pedido do iFood é
  aceito mesmo acima do estoque e zera o produto. Itens com `externalCode`
  desconhecido são gravados sem baixa.
- **Fiscal.** O cupom do caixa não é documento fiscal: não há NFC-e, SAT nem
  integração com a SEFAZ.
- **Pagamentos.** O BR Code do PIX é estático, gerado a partir de
  `PIX_CHAVE`. Não há PSP, cobrança dinâmica nem webhook: o operador confirma
  o recebimento na tela da venda. Débito e crédito são registrados como pagos,
  sem integração com a maquininha (TEF).
- **Caixa.** Só um caixa fica aberto por vez, para a loja inteira (índice
  único parcial). Não há vários terminais nem caixa por operador.
- **E-mail.** O SMTP de desenvolvimento (Mailpit) não usa autenticação nem
  TLS, e os e-mails são texto puro.
- **Tarefas diárias.** O alerta de estoque e o resumo do dia rodam uma vez,
  no primeiro ciclo a partir da hora configurada. Se o `padaria-tarefas`
  ficar parado o dia inteiro, a tarefa daquele dia não é recuperada depois.
  O lembrete sai para retiradas nas próximas 24 h.
- **Fuso.** Relatórios, agenda e horários usam o fuso fixo
  `America/Sao_Paulo`.
- **Segurança.**
  - CSRF é mitigado apenas por `SameSite=Lax`, sem token anti-CSRF.
  - Não há limite de tentativas de login.
  - O cookie não tem `Secure`, porque o serviço é HTTP local.
  - Sessões expiradas só são apagadas no próximo login.
  - A troca de senha fica em `/conta`. Não há edição de usuário pelo admin
    nem recuperação de senha por e-mail.
  - O admin inicial usa `ADMIN_EMAIL`/`ADMIN_SENHA` (padrão
    `admin@padaria.local` / `padaria123`). Defina outra senha antes da
    primeira execução.
