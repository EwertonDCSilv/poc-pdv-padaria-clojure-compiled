# Server and JVM interop performance investigation

Measured on 2026-12-11. This investigation diagnoses the existing server; it does
not change application behavior or compiler optimization defaults.

The largest actionable mechanisms are repeated reflective member enumeration,
copied-string conversion on response-cache hits, and reading the entire product
catalog while holding the cashier transaction. Four implementation issues are open:

| Owner | Issue | Finding |
|---|---|---|
| Compiler | [#717](https://github.com/EwertonDCSilv/clojure-compiler/issues/717) | Resolve/cache Java methods instead of enumerating members on every call; refinement of #444 |
| Compiler | [#718](https://github.com/EwertonDCSilv/clojure-compiler/issues/718) | Optimize the measured ASCII/WTF-8/UTF-16 string-conversion path |
| Application | [#1](https://github.com/EwertonDCSilv/poc-pdv-padaria-clojure-compiled/issues/1) | Keep cached response bodies opaque instead of parsing their JSON envelope repeatedly |
| Application | [#2](https://github.com/EwertonDCSilv/poc-pdv-padaria-clojure-compiled/issues/2) | Fetch only purchased products within a sale transaction |

The compiler's native GC work remains with existing
[#345](https://github.com/EwertonDCSilv/clojure-compiler/issues/345#issuecomment-7629124884),
where the new measurements were added. The method-cache refinement is also linked
from [#444](https://github.com/EwertonDCSilv/clojure-compiler/issues/444#issuecomment-7629124432). String literal
reuse (#669) and generic calling-convention/root-stack issues also already have
owners; static pattern counts alone do not establish their share of this workload.

## Control and provenance

- AMD Ryzen 5 8600G, Zen 4, six cores/twelve logical CPUs; no affinity pinning or
  exclusive-host claim. The normal application stayed running throughout the test.
- Compiler v0.0.4 image digest
  `sha256:d14805418dcc898f257cd3774878778cf40a60062343083df202eb399d352ec9`,
  OCI revision `732efac24c90762393915ae18d768f57f940c19e`.
- Matching compiler source/tools: `/home/ewert/github/clojure-compiled` at that
  revision. The separate release004 checkout was inspected first; its different
  HEAD is not the source revision claimed for the measurements.
- Application source commit `ae3468249b6a741c7b4d782fc73bd66a6e9370f6`;
  ELF SHA-256 `795ebadd59a2d69f73e855aa3752d2f72ff67310e192fe371d9130767e56eb33`.
  The container ELF hash was checked against the local executable.
- Build profile: `--jvm-interop --opt-level none --ir-opt none`. These are the
  application's existing defaults; results do not describe the speed/safe profile.
- Application image
  `sha256:75b458c4e88bce2177b5e9874e995b9cc0b7763ed9373fbc5d151746f575c8d4`;
  container JVM Temurin 21.0.13.1+2. Offline libjvm SHA-256:
  `f6c4dcd984093b304b5222ab0cc316adcc5e84e5e7e9c9dfb92b6cf4d1c315a2`.
- Disposable PostgreSQL 16 and Redis 7.4; 500 products, 20,000 historical sales.
  Web memory limit 512 MiB, no CPU quota. Database durability settings were kept.
- HTTP/1.1 keep-alive, tuned socat TCP_NODELAY relay. Profiling containers ran as
  the host UID to permit attachment; no privileged containers were used.
- `JAVA_TOOL_OPTIONS=-XX:+PreserveFramePointer` for diagnostics; JVM heap/collector
  otherwise ergonomic. Host Java-only/string probes used OpenJDK 21.0.9, separately
  from the container measurement.

## Workload measurements

These are **profiled diagnostic runs**, not replacement capacity benchmarks.
Use `keepalive.md` for the earlier unprofiled throughput/CPU/RAM comparison.

| Workload | Successful operations | Rate/s | p99 ms | Native string conversion self cycles | Native GC self cycles |
|---|---:|---:|---:|---:|---:|
| Cached catalog, 8 connections | 11,310 | 706.60 | 101.819 | 18.93% | 6.02% |
| Health, 8 connections | 42,230 | 2,638.70 | 6.352 | 1.13% | 15.93% |
| Uncached catalog, 1 connection | 339 | 21.16 | 79.341 | 0.81% | 8.18% |
| One-item sales, 1 connection | 716 | 44.70 | 31.01 | Combined sale profile below | Combined sale profile below |
| One-item sales, 8 connections | 744 | 46.03 | 222.14 | 0.57% combined | 9.35% combined |

Health performs a database check, so it is not a bare HTTP ceiling. Cached and
uncached catalog rates differ in concurrency and Java warm-up history and are not
a controlled cache-speedup ratio. The uncached server received a health warm-up,
not a prolonged catalog warm-up; first-use/JIT effects remain in that profile.

All requests in these rounds returned the expected status. Both sale rounds
matched sale, stock, audit and outbox deltas. Catalog responses matched before and
after profiling and across cache settings: 66,026 bytes, SHA-256
`d6450ac5b3d61516b5cc275803bdd663ebd9849d7fe9e5675068ac65db6d2ddf`.

`perf record -F 499 -e cycles:u --call-graph dwarf,16384 -p PID` sampled all process
threads. Every recording reports zero lost samples. Percentages above are self
userspace cycle samples, resolved from the exact ELF and libjvm, not wall-time
fractions. JIT code remains unresolved in perf; no assignment of all Java CPU to
reflection is made. Kernel, PostgreSQL and relay CPU are outside these percentages.

## Findings

### Reflective member resolution and allocation

`Invoke.invoke` calls `Class.getMethods()` and selects a member on every invocation.
The C bridge already caches the JNI IDs of the generic dispatcher methods, which
does not cache the target method. The method cache already belongs to #444; #717
refines that item into a bounded implementation slice.

JFR attributes approximately 83.0% / 97.9% / 98.2% of estimated sampled allocation
weight to `getMethods/copyMethods` stacks for cached catalog / uncached catalog /
sales. Their recordings contain 3,056 / 12,474 / 21,981 Java GC events respectively;
the sale recording covers both client counts and setup. This is evidence of
allocation churn, not retained memory or a reflection CPU percentage. JFR weights
are estimates and should not be treated as exact per-request allocated bytes.

The JDK-only `InteropCost.java` probe compiles the exact v4 `Invoke.java`. It uses
three warm-up pairs followed by seven alternating pairs of 100,000 calls, with
`-Xms128m -Xmx128m` and per-thread allocation from ThreadMXBean:

| Path | Median ns/call | Range ns/call | Bytes/call | Checksum per arm |
|---|---:|---:|---:|---:|
| v4 resolver, ArrayList.size | 1,105.557 | 793.873–1,353.981 | 4,832 | 100,000 |
| Reused reflective Method | 6.442 | 5.272–9.990 | 0 | 100,000 |

The cached control is deliberately monomorphic and benefits from JIT optimization.
It is not a candidate general-purpose compiler cache, does not include JNI and
does not predict the server's speedup. The allocation difference independently
confirms the mechanism visible in JFR.

### Strings and response-cache envelope

On a response-cache hit, Jedis returns the stored JSON envelope to native code;
the application passes that string back to Jackson, which decodes the escaped body
and returns it across the boundary. Thus caching SQL/rendering still leaves full
body copies and JSON unescaping.

`jb_string` accounts for 11.91% and `jb_text` for 7.02% of userspace self cycles in
the cached-catalog recording. A further 5.16% falls in `jni_GetStringChars`.
JFR has Jackson `getText` in 117/155 execution samples and `_decodeEscaped` as the
leaf in 74. Small, safepoint-biased Java sample counts are supporting evidence,
not global CPU shares. #1 addresses this application-level round trip while #718
addresses the generic conversion implementation.

The native identity-string probe returns its input through a tiny Java helper.
Three warm-up rounds and seven measured rounds, 1,000 calls per size, alternate
size order; all full-string equality checks pass:

| ASCII bytes | Median microseconds/call | Observed range |
|---:|---:|---:|
| 64 | 1.272 | 1.115–2.313 |
| 1,024 | 4.498 | 4.095–5.734 |
| 66,026 | 187.043 | 184.793–216.662 |

The loop and generic bridge remain in these timings. The probe excludes Redis,
JDBC and Jackson, but it does not isolate each individual string copy.

### Catalog read inside sale lock

The sale controller locks the open cashier and calls `produtos/listar tx ""`.
Transactions intentionally bypass the cache. Six fields across 500 rows entail
at least 5,001 row-reading bridge calls: 3,000 getters, 1,500 null checks and 501
`next` calls, before metadata and statement work. This lower bound is derived from
source, not a dynamic trace count. It explains why the cost grows with total
catalog size even for one purchased item. Application #2 keeps transactional
correctness while reducing the fetched set.

Other visible application costs remain: connection validation and snapshot SQL
on cache lookups, synchronous request logging/flush, and a single synchronous
handler. This investigation does not assign independent speedups to them.

## Assembly and OSACA

Used the compiler's `scripts/asm-patterns.py` and `scripts/analyze-osaca-v2.sh`.
Largest static functions are mostly rendering views, but cached responses bypass
them; static size/call-site counts are not sufficient to rank hot paths.

The exact ELF contains `jb_string` at 0x224e70 (463 bytes) and `jb_text` at
0x225340 (411 bytes). The latter executes 15 scalar instructions per ASCII UTF-16
unit, through blocks 0x2253dd..0x225404 and 0x225420..0x22542c, including surrogate
and ASCII branches. Analysis inputs retain original disassembly plus a transcription
of that executed path with branch targets relabeled; the executable is unchanged.

OSACA 0.7.1, architecture ZEN4, lacks a latency/throughput model for this exact
`movzwl` form and refuses a final normal estimate. The ignore-unknown output omits
the load's cost. Neither output supplies a valid server cycle/speedup forecast.

References consulted: Cooper/Torczon, *Engineering a Compiler*, chapter 8 (local
redundancy), and Kusswurm, *Modern X86 Assembly Language Programming*, chapter 21
(optimization/branch layout). Current ABI, GC and Unicode contracts take precedence
over generic compiler transformations and historical x86 timing examples.

## Reproduce and inspect

Requires Docker, perf, wrk, Python 3, and JDK 21 tools. Run from this repository:

```sh
python3 scripts/performance_jvm.py --duracao 16
python3 scripts/performance_jvm_summary.py

COMPILER=/home/ewert/github/clojure-compiled
mkdir -p target/performance-jvm/java
javac -d target/performance-jvm/java \
  "$COMPILER/src/compiler/clojure-codegen/jvm_bridge/Invoke.java" scripts/InteropCost.java
java -Xms128m -Xmx128m -cp target/performance-jvm/java InteropCost

javac -d target/performance-jvm/java scripts/InteropEcho.java
scripts/clojure-native-docker.sh build scripts/interop_strings.clj \
  -o "$PWD/target/performance-jvm/interop-strings" --jvm-interop \
  --jvm-classpath "$PWD/target/performance-jvm/java" --opt-level none --ir-opt none
JAVA_HOME=/usr/lib/jvm/java-21-openjdk-amd64 LC_ALL=C.UTF-8 \
  target/performance-jvm/interop-strings

python3 "$COMPILER/scripts/asm-patterns.py" target/padaria --top 18 --sort icall
bash "$COMPILER/scripts/analyze-osaca-v2.sh" --bin "$PWD/target/padaria" \
  --start-address 0x225340 --stop-address 0x2254db --arch ZEN4 \
  --osaca "$COMPILER/.venv/bin/osaca" --out "$PWD/target/performance-jvm/osaca-jb-text" \
  --no-callees --no-full-disasm --no-print-kernel
```

Use a fresh `--saida` for additional server runs to preserve the original profiles.
Raw evidence is ignored under `target/performance-jvm/`: perf data/reports, exact
ELF/library symbol tree, JFR, raw wrk metrics, checksums, probe outputs and assembly.
The compact sanitized snapshot is in `resultados/performance-jvm-2026-12-11.json`.
Raw wrk Lua inputs contain disposable test session cookies and are not published.

Only investigation scripts and reports changed. No compiler fix, production
deployment, compiler-profile promotion or unmeasured capacity gain is claimed.
