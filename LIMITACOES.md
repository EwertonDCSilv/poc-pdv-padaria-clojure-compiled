# Limitações encontradas

Este documento registra o que o clojure-native (master `f699f62`, de
09/12/2026) não fez, ou fez de forma diferente do Clojure na JVM, durante a
construção deste projeto. Todos os casos foram observados em binários
compilados. A seção 10 trata de outra coisa: decisões de escopo da própria
aplicação.

As sondas de `interop/` reproduzem os casos da ponte Java. Rode
`make interop-probes`; o relatório fica em `target/interop/relatorio.txt`. Na
execução de 09/12/2026, o resultado foi:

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
  (23505), `setObject` com `nil` e `with-open`.
- **Kafka:** `KafkaProducer`/`KafkaConsumer`, `send` + `Future.get` com
  `TimeUnit`, `poll` com `Duration`, `commitSync` e `with-open`.
- **Jackson:** `readTree`, `path`/`get`, `asText`, `decimalValue`, `elements`,
  `ObjectNode.put` com cada sobrecarga, `putArray`, captura de
  `JsonProcessingException`.
- **Números e tempo:** `BigDecimal` (`add`, `multiply`, `setScale` com
  `RoundingMode`, `compareTo`, `ZERO`), `NumberFormat` pt-BR e `java.time`
  (`Instant`, `ZonedDateTime`, `DateTimeFormatter`, `ChronoUnit`,
  `Duration`).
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

## 5. Classes do registro nativo

`String`, `System`, `Thread`, `Integer`, `Math` e `Class` são atendidas pelo
runtime nativo e não caem na JVM, mesmo com `--jvm-interop`. Um membro fora do
registro dá erro de compilação:

- E0141 (`membro do host não suportado`): `String/join`, `String/format`,
  `System/currentTimeMillis`, `System/nanoTime`, `System/exit`,
  `Thread/sleep`, `Thread.`, `Math/round`, `Math/floorMod` e `Class/forName`.
- E0100 (`referência qualificada não resolvida`): `Integer/MAX_VALUE` e
  `Long/MAX_VALUE`.

Funcionam: `Long/parseLong`, `Integer/parseInt`, `Double/parseDouble`,
`Character/isDigit` e `System/getenv`.

Contornos usados:

- `clojure.string/join` no lugar de `String/join`;
- `Instant/now` no lugar de `System/currentTimeMillis`;
- `ThreadLocalRandom` para sorteios;
- `(throw (ex-info …))` não capturado no lugar de `System/exit`, o que dá
  código de saída 1.

## 6. clojure.core no binário nativo

| Caso | Observado | Contorno |
|---|---|---|
| `(set coll)` | Se comporta como `hash-set`: `(set [1 2 2])` devolve `#{[1 2 2]}` | `(into #{} coll)` |
| `shuffle` | Não existe (E0101) | Fisher-Yates com `ThreadLocalRandom` (`padaria.ifood/embaralhar`) |
| `(apply println …)` | E0100: `primitiva variádica println como valor ainda não é compilável` | `(println (str/join " " partes))` |
| `format "%.2f"` | `format: diretiva não suportada %.` | `BigDecimal.setScale` e `NumberFormat` |
| `clojure.test` | Não suportado | Verificador mínimo em `test/padaria/teste.clj` |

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
  absolutos. Mover `lib/` ou o projeto exige recompilar.
- O build da ponte exige um JDK, e a execução exige `JAVA_HOME` para
  localizar `libjvm`. O binário é nativo, mas cada processo que faz uma
  chamada Java carrega uma JVM inteira.

## 9. Servidor HTTP nativo

- É síncrono e single-thread: uma requisição lenta segura todas as outras.
  Neste projeto isso aparece em dois pontos:
  - o login calcula PBKDF2 (cerca de 80 ms);
  - com o Kafka fora do ar, cada publicação espera `max.block.ms` (5 s), e
    simular ou mudar status trava o servidor por esse tempo.
- Escuta só em `127.0.0.1`, sem TLS.
- Responde com `connection: close` (sem keep-alive) e limita cada requisição
  a 64 KiB.
- Os headers da resposta são um mapa com chaves keyword, então só cabe um
  `Set-Cookie` por resposta.
- Depois de 30 s ocioso, o `accept` lança `{:kind :accept-timeout}`. O laço
  em `padaria.http.server` trata isso e volta a esperar.
- SIGINT/SIGTERM fazem o `accept` devolver `nil`, e o servidor fecha o banco
  e o produtor Kafka no `finally`.
- O worker não usa o servidor HTTP e não tem esse tratamento: Ctrl+C encerra
  o processo com código 130 sem executar o `finally`. Os offsets do lote em
  andamento não são confirmados, o lote é reprocessado na execução seguinte, e
  a gravação idempotente absorve as repetições.

## 10. Limitações da aplicação (escopo, não do compilador)

- **iFood simulado.** O evento segue um formato inspirado no `PLACED` do
  iFood, mas não é o contrato oficial. Não há integração com a API real (OAuth,
  polling ou webhook); o simulador e o botão "Simular pedido" publicam
  diretamente em `ifood.pedidos`.
- **Sem outbox transacional.** A mudança de status é gravada no banco e o
  evento é publicado depois. Com o Kafka fora do ar, o evento se perde e a
  tela avisa (`status-sem-kafka`).
- **Entrega at-least-once.** O commit dos offsets acontece depois do lote.
  Duplicatas são descartadas por `ifood_id UNIQUE` com `ON CONFLICT DO
  NOTHING`, o que também consome valores da sequência: os ids dos pedidos
  podem pular números.
- **Um worker por vez.** `make worker` e `make smoke` usam o mesmo consumer
  group (`padaria-worker`); se rodarem juntos, um rouba partições do outro.
- **Estoque.** A baixa usa `GREATEST(estoque - qtd, 0)`: um pedido acima do
  estoque é aceito e zera o produto. Itens com `externalCode` desconhecido
  são gravados sem baixa.
- **Segurança.**
  - CSRF é mitigado apenas por `SameSite=Lax`, sem token anti-CSRF.
  - Não há limite de tentativas de login.
  - O cookie não tem `Secure`, porque o serviço é HTTP local.
  - Sessões expiradas só são apagadas no próximo login.
  - Não há troca de senha nem edição de usuário.
  - O admin inicial usa `ADMIN_EMAIL`/`ADMIN_SENHA` (padrão
    `admin@padaria.local` / `padaria123`). Defina outra senha antes da
    primeira execução.
