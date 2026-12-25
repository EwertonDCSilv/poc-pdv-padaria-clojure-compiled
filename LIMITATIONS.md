# Limitações encontradas

Referência atual de 22/12/2026: imagem Docker `clojure-compiler:edge` da
`master` no commit `82c07e0`, fixada por digest em
`docker/compiler.Dockerfile`. As observações foram levantadas em
`628676d` (11/12/2026) e revisadas em `82c07e0` em 23/12/2026, com uma sonda
mínima por limitação. **DONE** indica que a limitação descrita foi
superada no caso indicado. As observações anteriores à imagem atual são
identificadas como históricas.

O [changelog da revisão](https://github.com/EwertonDCSilv/clojure-compiler/blob/628676d1fdc6e16285d343c63f9f46adf5784cb5/CHANGELOG.md)
registra as mudanças do compilador. As questões de interoperabilidade estão
no épico [#593](https://github.com/EwertonDCSilv/clojure-compiler/issues/593).

`make interop-probes` gravou em `target/interop/report.txt` 108 casos
`OK` e 12 `FAILURE` (eram 105 e 15 em `628676d`). O relatório marca como
`OK` qualquer avaliação que retorne um valor, inclusive `nil`. Quatro dos
cinco programas em `interop/does_not_compile/` ainda falham na compilação;
`class_as_value` passou a compilar. Os cinco exemplos históricos em
`interop/fatal/` terminaram normalmente, incluindo o que capturou a
aritmética inválida com `BigDecimal`. As sondas complementares em
`target/limitations/validate.clj` verificaram os retornos exatos, incluindo
locale pt-BR, sobrecargas, fechamento de recursos e cabeçalhos HTTP.

## Limitações em aberto e issues

33 grupos de limitações do compilador, runtime e imagem oficial.
Cada linha agrupa sintomas da mesma área de acompanhamento. Requisitos da
aplicação ficam na seção 10. Varargs com array explícito já funciona, conforme
[#597](https://github.com/EwertonDCSilv/clojure-compiler/issues/597).

| Limitação | Issue |
|---|---|
| Conversão de coleções nativas para tipos Java | [#444](https://github.com/EwertonDCSilv/clojure-compiler/issues/444) |
| `Base64.Encoder.encodeToString` com receptor do registro nativo | [#739](https://github.com/EwertonDCSilv/clojure-compiler/issues/739) |
| `type` de handles e mensagem de algumas exceções Java | [#444](https://github.com/EwertonDCSilv/clojure-compiler/issues/444) |
| `instance?` falso para handle Java quando a classe é do registro nativo (`BigDecimal`, `Number`, `List`, `Exception`…) | [#1239](https://github.com/EwertonDCSilv/clojure-compiler/issues/1239) |
| `BigDecimal` da JVM (handle) e `T_BIGDEC` nativo não se convertem | [#1238](https://github.com/EwertonDCSilv/clojure-compiler/issues/1238) |
| `host-object` do registro nativo (`File`, `Path`, `ByteBuffer`) como argumento ou receptor Java | [#1240](https://github.com/EwertonDCSilv/clojure-compiler/issues/1240) |
| `String.` e `.getBytes` só com `"UTF-8"`; `Charset` da JVM rejeitado | [#1241](https://github.com/EwertonDCSilv/clojure-compiler/issues/1241) |
| Classe Java como valor é um símbolo (`str`, `symbol?`, `class`, `=`) | [#1242](https://github.com/EwertonDCSilv/clojure-compiler/issues/1242) |
| `reify` além de `IReduceInit` | [#540](https://github.com/EwertonDCSilv/clojure-compiler/issues/540) |
| `proxy` | [#538](https://github.com/EwertonDCSilv/clojure-compiler/issues/538) |
| Callbacks Java com função nativa | [#445](https://github.com/EwertonDCSilv/clojure-compiler/issues/445) |
| `future` síncrono e ausência de `promise` | [#55](https://github.com/EwertonDCSilv/clojure-compiler/issues/55) |
| `agent` | [#535](https://github.com/EwertonDCSilv/clojure-compiler/issues/535) |
| `locking` | [#537](https://github.com/EwertonDCSilv/clojure-compiler/issues/537) |
| Extensão de protocolos e tipos sobre classes Java | [#532](https://github.com/EwertonDCSilv/clojure-compiler/issues/532) |
| `memfn` e `cast` | [#555](https://github.com/EwertonDCSilv/clojure-compiler/issues/555) |
| Aritmética nativa com `BigDecimal` | [#528](https://github.com/EwertonDCSilv/clojure-compiler/issues/528) |
| Função pública `hash` | [#552](https://github.com/EwertonDCSilv/clojure-compiler/issues/552) |
| Membros JDK fora do registro nativo (`System`, `Thread`, `Math`, `String`, `Integer/MAX_VALUE`) | [#605](https://github.com/EwertonDCSilv/clojure-compiler/issues/605), [#606](https://github.com/EwertonDCSilv/clojure-compiler/issues/606) |
| Parâmetros desestruturados em `defmethod` | [#421](https://github.com/EwertonDCSilv/clojure-compiler/issues/421) |
| `shuffle` | [#556](https://github.com/EwertonDCSilv/clojure-compiler/issues/556) |
| `apply println` | [#548](https://github.com/EwertonDCSilv/clojure-compiler/issues/548) |
| `clojure.test` | [#541](https://github.com/EwertonDCSilv/clojure-compiler/issues/541), [#542](https://github.com/EwertonDCSilv/clojure-compiler/issues/542), [#543](https://github.com/EwertonDCSilv/clojure-compiler/issues/543), [#544](https://github.com/EwertonDCSilv/clojure-compiler/issues/544) |
| `sequence` e `into` com transdutor | [#553](https://github.com/EwertonDCSilv/clojure-compiler/issues/553) |
| `parse-double` | [#401](https://github.com/EwertonDCSilv/clojure-compiler/issues/401) |
| Demais funções core listadas na seção 6 | [#547](https://github.com/EwertonDCSilv/clojure-compiler/issues/547), [#554](https://github.com/EwertonDCSilv/clojure-compiler/issues/554), [#555](https://github.com/EwertonDCSilv/clojure-compiler/issues/555), [#556](https://github.com/EwertonDCSilv/clojure-compiler/issues/556), [#570](https://github.com/EwertonDCSilv/clojure-compiler/issues/570) |
| Conversão de maiúsculas/minúsculas Unicode | [#558](https://github.com/EwertonDCSilv/clojure-compiler/issues/558) |
| Saída relativa aninhada em `build -o` | [#339](https://github.com/EwertonDCSilv/clojure-compiler/issues/339), [#450](https://github.com/EwertonDCSilv/clojure-compiler/issues/450) |
| Classpath gravado no binário | [#608](https://github.com/EwertonDCSilv/clojure-compiler/issues/608) |
| Imagem do compilador sem JDK | [#648](https://github.com/EwertonDCSilv/clojure-compiler/issues/648) |
| Distribuição OCI limitada a `linux/amd64` | [#95](https://github.com/EwertonDCSilv/clojure-compiler/issues/95) |
| Servidor HTTP síncrono | [#62](https://github.com/EwertonDCSilv/clojure-compiler/issues/62) |
| Respostas HTTP em streaming e SSE | [#650](https://github.com/EwertonDCSilv/clojure-compiler/issues/650) |

## 1. Efeito na arquitetura

Várias decisões do projeto existem por causa das limitações abaixo:

| Decisão | Limitação que a motivou |
|---|---|
| Web e worker são binários separados; o worker consome o Kafka num laço de `poll` | O servidor HTTP é single-thread e bloqueia no `accept`; a ponte não aceita threads nem callbacks (seções 4 e 9) |
| `send` do produtor é síncrono (`Future.get` com 10 s de timeout) | Não há como passar um `Callback` Java (seção 4) |
| A configuração do Kafka usa `Properties` com `doto`/`.put`; tópicos vão em `List/of` | A ponte rejeita mapas e vetores nativos com `:jvm-unsupported-value` (seção 2) |
| Sais e tokens nascem em um array nativo, preenchido por `SecureRandom.nextBytes` | **DONE** — a ponte copia os bytes de volta; PBKDF2 e a comparação continuam na JCA (seção 2) |
| O adaptador JDBC converte cada linha em mapa com `long`/string, e nenhum handle sai dele | O adaptador entrega dados Clojure e controla a vida útil dos recursos JDBC (seções 2 e 3) |
| O JSON é lido com o parser streaming do Jackson e escrito com `JsonNodeFactory` | O streaming preserva a precisão decimal; a escrita converte os dados nativos em nós Java (seção 2) |
| Dinheiro circula como string decimal e só é calculado com métodos de `BigDecimal` | `+` com `BigDecimal` lança um erro capturável; `bigdec` existe desde `82c07e0`, mas a aritmética nativa continua recusando `BigDecimal` (seções 3 e 4) |
| Eventos de status, vendas e encomendas e todos os e-mails passam por uma outbox no PostgreSQL, entregue pelo binário `bakery-jobs` | Sem threads, enviar durante a requisição prenderia o servidor single-thread pelo timeout do Kafka ou do SMTP (seções 4 e 9) |
| O CRC16 do PIX é calculado com `quot`/`mod`, e as constantes são hexadecimais | **DONE** para literais hexadecimais e, desde `82c07e0`, para operações de bits (seção 6); o código ainda não migrou para `bit-xor` |
| O QR Code é lido célula a célula com `BitMatrix.get` e vira um caminho SVG | O zxing expõe a matriz por coordenadas com `BitMatrix.get` |
| Os métodos dos multimétodos recebem parâmetros simples e desestruturam num `let` | `defmethod` com parâmetros desestruturados não compila (seção 4) |

## 2. Ponte JVM: valores que cruzam a fronteira

A ponte copia escalares, strings e `byte[]`. Demais objetos Java chegam
como handles. Coleções e arrays Java oferecem operações do core conforme
o tipo do objeto.

| Caso | Estado na imagem atual | Uso no projeto |
|---|---|---|
| Mapa, vetor ou função nativa como argumento Java | **DONE** para a passagem silenciosa de `null`. A ponte rejeita o valor antes de chamar Java e informa `:index` e `:native-type` em `:jvm-unsupported-value`. O argumento explícito `nil` passa como `null` | `Properties`, `List/of` e árvore de `JsonNode` |
| `byte[]` nos dois sentidos | **DONE** — `String.getBytes`, `MessageDigest.digest`, `Arrays.toString` e cópia de volta de `SecureRandom.nextBytes` verificados | `bakery.util.security` usa `byte-array`; o cache mantém o `ByteBuffer` na JVM durante o hash |
| Arrays Java de outros tipos | **DONE** — `alength` de `char[]`, `vec` de `char[]` e `int[]`, e `count` do `int[]` de `executeBatch` verificados. `into-array`, `to-array`, `make-array`, `aget` e `aset` funcionam com a ponte | A aplicação continua executando instruções JDBC individualmente |
| Base64 via `Base64/getEncoder` em receptor do registro nativo | A codificação com `.encodeToString` falha com `:jvm-unsupported-value` no receptor ([#739](https://github.com/EwertonDCSilv/clojure-compiler/issues/739)). A decodificação com `Base64/getDecoder` passou. É um caso da família de [#1240](https://github.com/EwertonDCSilv/clojure-compiler/issues/1240) | `HexFormat` para transportar bytes como texto hexadecimal |
| `count` de `ArrayList` e `get` de `HashMap` | **DONE** — devolvem o tamanho e o valor do objeto | Disponíveis diretamente pelo core |
| `List`, `Iterable` e `Map` Java | **DONE** para iteração. `List` continua sendo um handle e `vector?` devolve `false`. A ponte percorre `Iterable` de forma ávida e converte entradas de `Map` em vetores `[k v]` | O consumidor Kafka percorre o resultado de `poll` |
| Igualdade e busca por handles equivalentes | **DONE** — listas Java de mesmo conteúdo comparam como iguais e uma lista equivalente recupera o valor de uma chave de mapa nativo | As contas monetárias continuam em `BigDecimal` |
| Sobrecargas ambíguas | **DONE** para a escolha dependente da ordem dos métodos. `(.print writer nil)` lança `:jvm-ambiguous-member` antes da chamada Java | Usar um argumento com tipo que identifique a sobrecarga |
| Keywords nativas como argumento Java | **DONE** — `:a/b` chega como a string `"a/b"` | Suporte verificado com `ArrayList.add` |
| `with-open` em recursos Java | **DONE** — a sonda confirmou o fechamento de um `PrintWriter` | `bakery.util.json/parse` usa `with-open` |
| `class` e `type` de handle | **DONE** para `class`, que devolve a classe real (`java.util.ArrayList`). `type` ainda devolve `java.lang.Object` | `class` ou `(.getName (.getClass x))` |
| Varargs Java | **DONE** — o array explícito funciona, como `(Paths/get "a" (into-array String ["b" "c"]))` e `(.locations (Flyway/configure) (into-array String [...]))`. `List/of` com 12 argumentos soltos também falha na JVM, que exige o array: não é limitação do compilador | `ArrayList` para a lista montada a partir de mais argumentos |
| Iterador de classe não pública | **DONE** — `hasNext` e `next` funcionam no iterador de `ObjectNode.fieldNames()` | A leitura JSON em streaming preserva a precisão decimal |
| `ex-message` em exceções Java | A sonda com `NumberFormatException` retorna a mensagem. Com `JsonEOFException`, `ex-message` retorna `nil` e `.getMessage` retorna a mensagem | `(or (ex-message e) (.getMessage e))` |
| `System/getProperty "java.version"` | **DONE** — devolve `"21"` (antes devolvia `nil`) | Sem uso na aplicação |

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
- **Sintaxe:** `doto`, `..`, `(. obj method)`, `new`, nome totalmente
  qualificado sem `import`, `instance?`, type hints e `pr-str` de handle.

## 3. Ponte JVM: operações antes fatais

- **DONE** — `seq`, `doseq`, `into` e `vec` funcionam com os objetos
  Java verificados em `interop/fatal/`: um `JsonNode` iterável, uma lista
  Java e um `char[]`.
- **DONE** — a aritmética nativa com `BigDecimal` lança a exceção capturável
  `:jvm-unsupported-operation` com `:op` e `:class`. Os cálculos do PDV
  continuam usando métodos de `BigDecimal`.

## 4. Ponte JVM: callbacks, threads e tipos

- `reify` só aceita `clojure.lang.IReduceInit` (E0100: `reify não suportado
  para Runnable`). Não há `Runnable`, `Function`, `Callback` do produtor
  Kafka nem `ConsumerRebalanceListener`.
- `proxy` não existe (E0101).
- `.forEach` com uma `fn` nativa lança `:jvm-unsupported-value`: a `fn` não
  vira `Consumer`.
- `future` existe (`@(future 1)` devolve 1), mas executa de forma síncrona.
  `promise`, `agent` e `locking` não existem (E0101).
- `extend-protocol`/`extend-type` para classe Java não compila (E0100: `tipo
  desconhecido em extend-type: java.util.Date`).
- **DONE** em `82c07e0` ([#604](https://github.com/EwertonDCSilv/clojure-compiler/issues/604)):
  uma classe usada como valor (`RoundingMode` ou `BigDecimal` sozinho)
  resolve. A classe é representada pelo símbolo do nome: `(str RoundingMode)`
  devolve `java.math.RoundingMode` (na JVM, `class java.math.RoundingMode`),
  `symbol?` é verdadeiro e `(class RoundingMode)` é `clojure.lang.Symbol`
  ([#1242](https://github.com/EwertonDCSilv/clojure-compiler/issues/1242)).
- **Regressão em `82c07e0` (22/12/2026):** `(instance? BigDecimal x)` sobre
  um handle de `java.math.BigDecimal` passou a devolver `false`; em `628676d`
  devolvia `true`. `ArrayList` e `SQLException` continuam reconhecidos, e
  `instance?` com superclasse ou interface (`Number`, `java.util.List`,
  `Exception`) já dava `false` nas duas versões. O padrão: `instance?` só
  consulta a JVM quando a classe não é do registro nativo, e `BigDecimal`
  entrou no registro com a torre numérica (#914). Com classes só da JVM, até
  interfaces acertam (`java.time.temporal.Temporal`). Issue [#1239](https://github.com/EwertonDCSilv/clojure-compiler/issues/1239).
  Na mesma revisão, `class` de handle passou a funcionar e `(= BigDecimal
  (class x))` dá `true`, mas `type` devolve `java.lang.Object`. Contorno em
  `bakery.util.json/node`, que compara a classe.
- Desde `82c07e0` há dois `BigDecimal`: `(BigDecimal. s)`, o JDBC e o Jackson
  devolvem um handle da JVM, e `1.5M`/`bigdec` produzem o `T_BIGDEC` nativo.
  O handle não satisfaz `decimal?` nem `=` com o nativo e não entra em `+`; o
  nativo não pode ser receptor nem argumento de método Java
  (`:native-type :value`). Issue [#1238](https://github.com/EwertonDCSilv/clojure-compiler/issues/1238). O PDV usa só handles e métodos de
  `BigDecimal`, nunca `bigdec` nem literais `M`.
- `(RecordHeader. "k" (.encode StandardCharsets/UTF_8 s))` dá `No matching
  ctor`. Correção do registro anterior: não é seleção por tipo exato.
  `RecordHeader` só tem `(String, byte[])` e `(ByteBuffer, ByteBuffer)`, e a
  JVM também recusa a chamada. Além disso, o `ByteBuffer` de `.encode` é um
  `host-object` do registro nativo, que não entra em métodos Java
  ([#1240](https://github.com/EwertonDCSilv/clojure-compiler/issues/1240)). Contorno em `bakery.infra.kafka`: `Headers.add(String, byte[])` com o
  `byte[]` criado no lado Java por `org.apache.kafka.common.utils.Utils/utf8`,
  que também decodifica o header na leitura. `(String. bytes charset)` com um
  objeto `Charset` falha, e com o nome de um charset só aceita `"UTF-8"`,
  porque `String` é do registro nativo (seção 5, [#1241](https://github.com/EwertonDCSilv/clojure-compiler/issues/1241)).
- **DONE** em `82c07e0` ([#603](https://github.com/EwertonDCSilv/clojure-compiler/issues/603)):
  campos públicos funcionam com `(.-x point)` e `(.x point)`, `(set! (.-x
  point) 5)` altera o campo e `(:x (bean point))` devolve o valor.
- `bigdec` existe desde `82c07e0` (`(bigdec "1.5")` devolve `1.5M`).
  `memfn`, `hash` e `cast` continuam indisponíveis (E0101).
- `defmethod` com parâmetros desestruturados, como `[{:keys [total]} received]`
  ou `[[_ v]]`, não compila. Em `82c07e0` a mensagem passou a ser clara:
  E0100 `defmethod requer parâmetros simples de aridade fixa`. Com
  parâmetros simples funciona, e o projeto desestrutura num
  `let` (`bakery.model.sale/settle`). Issue [#421](https://github.com/EwertonDCSilv/clojure-compiler/issues/421).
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
- E0100 (`referência qualificada não resolvida`): `Integer/MAX_VALUE`.

Funcionam: `Long/parseLong`, `Integer/parseInt`, `Double/parseDouble`,
`Character/isDigit`, `System/getenv` e, desde `82c07e0`, `Long/MAX_VALUE` e
`System/getProperty`.

`java.io.File` também fica no lado nativo em `82c07e0`: `(.toPath (File. d))`
devolve um `host-object`, e passá-lo a `Files/newDirectoryStream` dá
`:jvm-unsupported-value` (argumento 0 sem equivalente Java). O `:import` não
muda isso, e `(FileInputStream. (File. p))` falha do mesmo jeito. Contorno:
`(.getPath (FileSystems/getDefault) d (into-array String []))`, que cria o
`Path` na JVM (teste das migrações em `migrations_test`). Issue [#1240](https://github.com/EwertonDCSilv/clojure-compiler/issues/1240).

Contornos usados:

- `clojure.string/join` no lugar de `String/join`;
- `Instant/now` no lugar de `System/currentTimeMillis` e de `System/nanoTime`
  (a latência de `/metrics` vem de `bakery.observability.metrics/now-us`, em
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
| `(set coll)` | **DONE** — `(set (keys {:a 1 :b 2}))` devolve `#{:a :b}`. Issue [#609](https://github.com/EwertonDCSilv/clojure-compiler/issues/609) | O contorno histórico era `(into #{} coll)` |
| `shuffle` | Não existe (E0101) | Fisher-Yates com `ThreadLocalRandom` (`bakery.ifood/scramble`) |
| `(apply println …)` | E0100: `primitiva variádica println como valor ainda não é compilável` | `(println (str/join " " parts))` |
| `format "%.2f"` | **DONE** — precisão funciona com `%f` e `%e`; `(format "%.2f" 2.675)` devolve `"2.68"` | Valores monetários continuam em `BigDecimal` e `NumberFormat` |
| `clojure.test` | Não suportado | Verificador mínimo em `test/support/bakery/test_support.clj` |
| Operações de bits (`bit-and`, `bit-xor`, `bit-shift-left`) | **DONE** em `82c07e0`: `[(bit-and 6 3) (bit-xor 6 3) (bit-shift-left 1 4)]` devolve `[2 5 16]`. A issue [#526](https://github.com/EwertonDCSilv/clojure-compiler/issues/526) continua aberta | `bakery.util.pix/xor` ainda usa o XOR aritmético com `quot`/`mod` |
| `rem` | **DONE** em `82c07e0`: `(rem 7 3)` devolve 1. A issue [#525](https://github.com/EwertonDCSilv/clojure-compiler/issues/525) continua aberta | Nenhum |
| Literal hexadecimal (`0x8000`) | E0022 `número inválido` no master `f699f62`. **DONE** desde a imagem `sha-eb27a75` (issue [#17](https://github.com/EwertonDCSilv/clojure-compiler/issues/17)): `0x1021`, octal `017` e `\u00e9` são lidos como na JVM | Nenhum: `bakery.util.pix` usa `0x1021` e `0xFFFF` |
| Comparação com três argumentos | **DONE** — `(<= 0 1 2)` compilou e devolveu `true` | O código de promoções ainda usa duas comparações com `and` |
| Transdutores | **DONE** para `transduce` em `82c07e0`: `(transduce (map inc) + [1 2])` devolve 5. `sequence` não existe (E0101) e `(into [] (map inc) xs)` ainda dá E0103 `aridade errada ao chamar into: recebeu 3`. Issue [#553](https://github.com/EwertonDCSilv/clojure-compiler/issues/553) | `(into #{} (map f xs))`, `mapv` e `reduce` |
| `parse-long`, `parse-double` | **DONE** para `parse-long` em `82c07e0`. `parse-double` não existe (E0101). Issue [#401](https://github.com/EwertonDCSilv/clojure-compiler/issues/401) | `Long/parseLong` dentro de `try` |
| `update-vals`, `update-keys`, `not-empty`, `partition-all`, `cycle`, `keep-indexed`, `max-key`, `tree-seq`, `trampoline`, `run!`, `rand-nth`, `random-uuid` | Não existem (E0101). **DONE** para `frequencies`, `iterate` e `abs` em `82c07e0`. Issues [#547](https://github.com/EwertonDCSilv/clojure-compiler/issues/547) e [#554](https://github.com/EwertonDCSilv/clojure-compiler/issues/554) | `reduce`, `group-by`, `loop`/`recur`, `doseq` e `(when (seq x) x)` |
| `str/upper-case`, `str/lower-case` e `.toUpperCase` | Só convertem ASCII: `"pão de queijo"` vira `"PãO DE QUEIJO"`, e `"PÃO"` vira `"pÃo"`. Revisado em `82c07e0`. Issue [#558](https://github.com/EwertonDCSilv/clojure-compiler/issues/558) | O payload do PIX remove os acentos antes de converter (`bakery.util.pix/ascii`) |

Funcionaram sem contorno: `group-by`, `reduce-kv`, `juxt`, `cond->`, `keep`,
`merge-with`, `zipmap`, `partition-by`, `sort-by`, `distinct`, `mapcat`,
`map-indexed`, `split-with`, `some-fn`, `every-pred`, `fnil`, `reduced`,
`volatile!`, `letfn`, `condp`, `case`, `for` com `:when`, `sorted-map`,
`re-seq`, `str/replace` com função e `format` com `%s` e `%05d`.

## 7. Locale

**DONE** — com `LC_NUMERIC=pt_BR.UTF-8` e sem `LC_ALL`, a sonda
imprimiu `12.5` antes e depois da inicialização da JVM. Nas imagens
anteriores, a mesma saída podia virar `12,5.0` após a primeira chamada
Java. A ponte restaura o locale numérico C ao iniciar a JVM
([#607](https://github.com/EwertonDCSilv/clojure-compiler/issues/607)).
O Makefile ainda exporta `LC_NUMERIC=C.UTF-8`.

## 8. Build

- **DONE** para `build relative.clj -o ./relative` a partir de um
  subdiretório. Com `-o nested/relative`, mesmo com a pasta de destino
  criada, o build ainda falha na escrita do objeto temporário
  ([#339](https://github.com/EwertonDCSilv/clojure-compiler/issues/339),
  [#450](https://github.com/EwertonDCSilv/clojure-compiler/issues/450)).
  O Makefile usa caminhos absolutos.
- O classpath de `--jvm-classpath` fica embutido no binário com caminhos
  absolutos. Mover `lib/` ou o projeto exige recompilar, ou definir
  `CLJN_JVM_CLASSPATH` na execução, que substitui o classpath gravado. A
  imagem da aplicação (`docker/app.Dockerfile`) usa o segundo caminho: o
  ponto de entrada aponta `CLJN_JVM_CLASSPATH` para os jars de `/app/lib`, na ordem de
  `deps.lock`: versões antigas que continuem em `lib/` ficam de fora.
- O build da ponte exige um JDK (`javac` para a classe da ponte e os headers
  JNI), e a execução exige `JAVA_HOME` para localizar `libjvm`. O binário é
  nativo, mas cada processo que faz uma chamada Java carrega uma JVM inteira.
- A imagem publicada do compilador (`ghcr.io/ewertondcsilv/clojure-compiler`)
  não traz JDK; a documentação dela avisa que `--jvm-interop` precisa de um.
  Contorno: `docker/compiler.Dockerfile` copia o JDK 21 do Eclipse Temurin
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
  salto a mais por conexão. **DONE** para a restrição do compilador ao
  loopback: desde a v0.0.4, `http-server-open` aceita um endereço IPv4
  explícito. O PDV ainda usa loopback e `socat`.
- **DONE** desde a v0.0.4: o servidor mantém HTTP/1.1
  persistente por padrão e multiplexa as conexões com epoll. Foi comprovado
  o reuso do mesmo socket no servidor em execução. `Connection: close` do
  cliente, HTTP/1.0 e rejeições de protocolo fecham a conexão. O runtime limita cada conexão a 1.000 respostas e 30 s ociosa,
  mantendo o limite de 64 KiB por requisição. O comparativo explícito fica
  em `docs/keepalive.md`.
- **DONE** desde a v0.0.4 — `serialize-http-response` aceita um vetor de
  strings em `:set-cookie` e emite uma linha por valor.
- Não há streaming nem SSE: cada resposta sai inteira. A lista de pedidos e o
  painel consultam o backend a cada 5 s e 30 s, respectivamente.
- Depois de 30 s ocioso, o `accept` lança `{:kind :accept-timeout}`. O laço
  em `bakery.http.server` trata isso e volta a esperar.
- SIGINT/SIGTERM fazem o `accept` devolver `nil`, e o servidor fecha o banco
  e o produtor Kafka no `finally`.
- **DONE** no compilador ([#647](https://github.com/EwertonDCSilv/clojure-compiler/issues/647)):
  programas sem HTTP podem instalar `process-stop-handler!` e consultar
  `process-stop-requested?` para sair pelo caminho normal. O worker e o
  `bakery-jobs` ainda não usam essas primitivas (revisado em 23/12/2026): Ctrl+C encerra
  o processo com código 130 sem executar o `finally`. Os offsets do lote em
  andamento não são confirmados, o lote é reprocessado na execução seguinte, e
  a gravação idempotente absorve as repetições.
- Em container, o `docker stop` manda SIGTERM, e o efeito é o mesmo: worker e
  tarefas saem na hora, com código 143, enquanto o web sai com 0. Sem o
  `close`, o consumidor não sai do grupo, e o Kafka só o remove quando a
  sessão expira (45 s). Até lá, um worker novo não recebe partições. Esse atraso afeta a retomada de um consumidor no mesmo grupo.

## 10. Limitações da aplicação (escopo, não do compilador)

- **iFood simulado.** O evento segue um formato inspirado no `PLACED` do
  iFood, mas não é o contrato oficial. Não há integração com a API real (OAuth,
  polling ou webhook); o simulador e o botão "Simular pedido" publicam
  diretamente em `ifood.orders`.
- **Outbox com entrega at-least-once.** Eventos e e-mails são gravados na
  mesma transação da mudança e entregues pelo `bakery-jobs`, com novas
  tentativas a cada 2^n s (no máximo 5 min). Se o processo cair entre o envio
  e a marcação, a mensagem sai de novo. Só o botão "Simular pedido" publica
  direto no Kafka; com o Kafka fora do ar, a tela avisa (`no-kafka`).
- **Entrega at-least-once.** O commit dos offsets acontece depois do lote.
  Duplicatas são descartadas por `ifood_id UNIQUE` com `ON CONFLICT DO
  NOTHING`, o que também consome valores da sequência: os ids dos pedidos
  podem pular números.
- **DONE** para a colisão padrão entre o smoke e o worker. O smoke usa
  um grupo próprio (`bakery-smoke-<pid>`), configurável com
  `SMOKE_KAFKA_GROUP`. Foi executado em containers com esse grupo.
- **Estoque.** O saldo é por loja (`store_stock`, uma linha por produto em
  cada loja) e toda mudança passa pelo livro `stock_movements`. Venda no
  caixa e perda acima do saldo da loja são recusadas (422). Já o pedido do
  iFood é aceito mesmo acima do estoque e zera o produto. Todo pedido do
  iFood cai na primeira loja (`min(id)` de `stores`): ainda não há
  roteamento de pedidos por loja. Itens com `externalCode`
  desconhecido são gravados sem baixa.
- **Fiscal.** O cupom do caixa não é documento fiscal: não há NFC-e, SAT nem
  integração com a SEFAZ.
- **Pagamentos.** O BR Code do PIX é estático, gerado a partir de
  `PIX_KEY`. Não há PSP, cobrança dinâmica nem webhook: o operador confirma
  o recebimento na tela da venda. Débito e crédito são registrados como pagos,
  sem integração com a maquininha (TEF).
- **Caixa.** **DONE** para vários terminais: cada loja tem terminais, e o
  índice único parcial permite um caixa aberto por terminal (V5). Não há
  caixa por operador.
- **E-mail.** O SMTP de desenvolvimento (Mailpit) não usa autenticação nem
  TLS, e os e-mails são texto puro.
- **Tarefas diárias.** O alerta de estoque e o resumo do dia rodam uma vez,
  no primeiro ciclo a partir da hora configurada. Se o `bakery-jobs`
  ficar parado o dia inteiro, a tarefa daquele dia não é recuperada depois.
  O lembrete sai para retiradas nas próximas 24 h.
- **Fuso.** Cada loja tem a coluna `timezone`, escolhida no cadastro, mas
  nada a usa ainda: relatórios (`bakery.repository.reports`), encomendas
  (`bakery.repository.preorders`), a formatação de datas
  (`bakery.util.format`) e as vendas do dia em `bakery.http.routes` usam o
  fuso fixo `America/Sao_Paulo`.
- **Segurança.**
  - **DONE** — toda escrita autenticada (POST, PUT, PATCH, DELETE) exige o
    token anti-CSRF da sessão no header `X-CSRF-Token`, além do cookie
    `SameSite=Lax`. O servidor é só uma API JSON sob `/api`; o front React é
    separado.
  - **DONE** — o login bloqueia por 15 min o e-mail após 5 senhas erradas
    seguidas e o IP após 20 (o IP só conta quando o proxy é confiável); a
    resposta é 429.
  - O cookie não tem `Secure`, porque o serviço é HTTP local.
  - Sessões expiradas só são apagadas no próximo login.
  - A troca de senha fica em `/account`. O admin cria e remove usuários, mas
    não os edita, e não há recuperação de senha por e-mail.
  - O admin inicial usa `ADMIN_EMAIL`/`ADMIN_PASSWORD` (padrão
    `admin@bakery.local` / `padaria123`). Defina outra senha antes da
    primeira execução.
