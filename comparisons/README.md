# DI startup comparison

Side-by-side cold-start measurement of six wiring approaches doing the same observable work as
`tiko-examples/05_multi_module`: four singletons split across two modules, the same constructor and `@PostConstruct`
`println`s, the same first-`get()` calls.

The point is to compare **what cold startup actually costs today** — `java -cp ... Main` from the user's terminal,
default JVM, default GC. Not steady-state. Not native-image. Not memory.

## Lineup

| Project     | Wiring                                        | DI style                     |
|-------------|-----------------------------------------------|------------------------------|
| `plain`     | manual `new` chain in `Main`                  | none — floor cost            |
| `tiko`      | `Tiko.create()`                               | compile-time, lazy           |
| `dagger`    | `DaggerAppComponent.create()`                 | compile-time, lazy           |
| `avaje`     | `BeanScope.builder().build()`                 | compile-time, eager          |
| `guice`     | `Guice.createInjector(...)`                   | runtime, reflection, lazy    |
| `hk2`       | `ServiceLocatorUtilities.bind(...)`           | runtime, reflection, lazy    |
| `spring`    | `new AnnotationConfigApplicationContext(...)` | runtime, reflection, eager   |
| `micronaut` | `BeanContext.run()` (inject-only)             | compile-time, eager          |

Each project is its own self-contained Maven multi-module build (own parent pom, no relation to the root reactor).
`mvn install` at the repo root does **not** descend into `comparisons/`.

## Components (identical across all eight)

- **Module A**
    - `UserRepository` — singleton; `@PostConstruct` seeds two users with a `println` per save
    - `UserService` — singleton; depends on `UserRepository`; constructor + `@PostConstruct` `println`
- **Module B**
    - `EmailSender` — singleton; `@PostConstruct` `println`
    - `NotificationService` — singleton; depends on `EmailSender`; constructor + `@PostConstruct` `println`

The `println`s are kept on purpose so every framework runs the same workload, not different IO patterns.

For the `plain` comparison the `init()` calls are made by hand. For Dagger and Guice — which don't honor
`@PostConstruct` — the `@Provides` method calls `init()` after `new`. Spring, Micronaut, and Tiko all honor Jakarta
`@PostConstruct` natively.

## How to run

```pwsh
# 1. Make sure tiko jars are installed locally (the tiko comparison depends on them).
mvn -q install -DskipTests

# 2. Build all comparisons that exist and run the bench.
pwsh comparisons/run-all.ps1

# 3. Aggregate results into a markdown table.
pwsh comparisons/analyze.ps1
```

`run-all.ps1` builds each subproject (skipping any that don't exist yet) with `mvn clean install`, runs `Bench`
twenty times in fresh JVMs with `iter=1`, captures wall time and per-phase nanoTime CSV, and writes everything under
`comparisons/results/` (gitignored). `comparisons/tiko` measures the Tiko release `README.md` installs;
`-TikoVersion <version>` measures another one, such as the local snapshot.

To compare Tiko's cold start at two versions, the release gate's check (ARCH-22 in
[`docs/architecture-invariants.md`](../docs/architecture-invariants.md)):

```pwsh
mvn -q install -DskipTests            # the local snapshot
pwsh comparisons/compare-tiko.ps1     # the release README.md installs vs the snapshot
pwsh comparisons/compare-tiko.ps1 -Baseline 0.2.0 -Candidate 0.7.0
```

It runs the two versions in alternating rounds (two by default), prints the medians of each run and a verdict
against the threshold: `total_ns` may grow by at most 5 ms or 10 %, whichever is larger. Run it on an idle machine;
it gives no verdict when `java -version` or the rounds of one version spread too far.

`analyze.ps1` reads `results/*.csv` and prints a markdown comparison table: min, median, max for each phase per
framework.

## Bench schema

Each `app/Bench.java` writes the same CSV format to **stderr** (stdout carries component `println`s):

```
iter,create_ns,first_get_a_ns,first_get_b_ns,close_ns,total_ns
```

- `create_ns` — container/injector construction
- `first_get_a_ns` — first `get(UserService)`, drives Module A singleton init
- `first_get_b_ns` — first `get(NotificationService)`, drives Module B singleton init
- `close_ns` — container shutdown (0 for `plain` and `dagger` which don't have one)

## Latest results

_Filled by hand after a fresh `analyze.ps1` run. Numbers are machine-specific — Java 21.0.9, Windows 11, default G1GC,
Tiko 0.8.1, 2026-12-06, an idle machine. Re-run locally; don't take these as gospel._

All eight frameworks wired up.

### Wall time (cold JVM, ms)

| framework                        |  n |   min | median |   max |
|----------------------------------|---:|------:|-------:|------:|
| _jvm baseline (`java -version`)_ | 20 |  62.3 |   64.1 |  79.5 |
| plain                            | 20 | 114.7 |  138.5 | 147.3 |
| dagger                           | 20 | 126.7 |  139.8 | 231.2 |
| tiko                             | 20 | 168.4 |  170.4 | 369.3 |
| avaje                            | 20 | 167.4 |  174.8 | 250.9 |
| hk2                              | 20 | 212.2 |  230.1 | 247.2 |
| guice                            | 20 | 283.8 |  298.5 | 312.1 |
| spring                           | 20 | 342.5 |  357.7 | 372.0 |
| micronaut                        | 20 | 370.9 |  374.6 | 500.6 |

### Internal phases — median ms (cold iter=0), ordered by ascending `total_ns`

| framework |  n | create | first_get_a | first_get_b | close | total |
|-----------|---:|-------:|------------:|------------:|------:|------:|
| plain     | 20 |    0.0 |        33.0 |         1.3 |   0.0 |  34.3 |
| dagger    | 20 |   12.0 |        28.5 |         0.8 |   0.0 |  41.7 |
| tiko      | 20 |   51.1 |        19.7 |         0.6 |   2.9 |  74.4 |
| avaje     | 20 |   96.3 |         0.0 |         0.0 |   0.0 |  96.3 |
| hk2       | 20 |  111.0 |        16.4 |         0.8 |   2.2 | 130.7 |
| guice     | 20 |  178.4 |        19.9 |         0.3 |   0.0 | 198.0 |
| spring    | 20 |  253.0 |         0.3 |         0.0 |   0.8 | 254.1 |
| micronaut | 20 |  251.1 |        16.2 |         1.8 |   7.2 | 276.1 |

> **Apples-to-apples is `total`, not `create`.** Tiko, Dagger, Guice, and HK2 defer `@PostConstruct` to first access — the cost splits between `create_ns` and `first_get_*_ns`. Avaje, Spring, and Micronaut eagerly run everything during context construction. Comparing only `create_ns` would unfairly flatter the lazy frameworks.

Reading:

- **Plain** is the floor — about 74 ms over `java -version` for class loading + the actual `new` calls.
- **Dagger** lands ~7 ms above plain on `total_ns` — the cheapest DI framework here, and ~1 ms above plain on wall
  time. `DaggerAppComponent.create()` is essentially a constructor call: no module discovery, no aggregator.
- **Tiko** adds ~40 ms over plain on `total_ns`, ~33 ms more than Dagger. Both are compile-time and lazy. The
  difference is `Tiko.create()` (51 ms) vs `DaggerAppComponent.create()` (12 ms): Tiko finds each module's container
  through `ServiceLoader`, and starts the runtime parts the next section lists. Dagger needs neither, because its
  `@Component` interface lists the modules at compile time. One slow sample (369 ms) sets Tiko's wall-time max; the
  median is unaffected.
- **Avaje** sits at ~96 ms `total_ns` — about 22 ms above Tiko, and within 5 ms of it on wall time. Compile-time like
  Tiko/Dagger, but **eager** by default: `BeanScope.builder().build()` constructs every singleton before returning, so
  all the `@PostConstruct` work lands in `create_ns` and `first_get_*` are essentially Map lookups (~10 µs each). The
  shape is identical to Spring's, just much cheaper because the wiring is generated, not reflective.
- **HK2** at ~131 ms `total_ns` is the cheapest runtime-reflection framework here, ~67 ms below Guice. Like Guice it's
  lazy (`bindAsContract().in(Singleton.class)` defers construction to first `getService(...)`), and like Guice it pulls
  in a bytecode-manipulation library (javassist instead of cglib), but the HK2 core is leaner. It does real work in
  `close()` too (~2 ms shutdown).
- **Guice** is ~67 ms above HK2 on `total_ns`. Most of the cost is `Guice.createInjector(...)` — runtime reflection
  plus cglib for proxy/AOP infrastructure, even though we don't use either. Lazy `@Provides @Singleton` means
  construction still splits across `create + first_get_a`, like HK2.
- **Spring** is at ~254 ms `total_ns`. Almost all of it lives in `create_ns` because
  `AnnotationConfigApplicationContext` does `@ComponentScan`, classpath reflection, and eager instantiation of every
  singleton (including `@PostConstruct`) before returning. After that, `getBean` is essentially free — but the bill is
  paid.
- **Micronaut** (using only `micronaut-inject` + `micronaut-context`, no full framework) tops the chart at ~276 ms
  `total_ns`, ~22 ms above Spring, despite being compile-time DI. The interesting finding: compile-time DI ≠ fast
  startup on its own. Micronaut generates `BeanDefinition` classes at compile time, but `BeanContext.run()` still
  service-loads them via `META-INF/micronaut/...`, instantiates them eagerly, and pulls in `micronaut-aop` even when no
  aspects are used. Also the framework with the largest `close()` cost here (~7 ms) — graceful shutdown is on by
  default.

Four clusters emerge:

- **Lean compile-time, lazy** (34–42 ms): plain, dagger
- **Compile-time with a container at run time** (74–96 ms): tiko (lazy; module discovery and runtime parts in
  `create()`), avaje (eager)
- **Runtime reflection, lazy** (131–198 ms): hk2, guice — same conceptual model, HK2 is meaningfully cheaper here
- **Eager-with-overhead** (254–276 ms): spring, micronaut

Two axes decide the order. **Compile-time vs runtime** sets the scale: every compile-time container but Micronaut
comes in below every runtime-reflection one. **Lazy vs eager** matters within each class: Avaje (eager) pays ~55 ms
over Dagger (lazy), Spring (eager) ~56 ms over Guice (lazy). Micronaut shows that generated wiring alone does not
predict cost: discovered and built eagerly at run time, it ends above Spring.

## What Tiko's `create()` pays for since 0.2.0

On 2026-11-28 Tiko `main` (`c15ec049`) and 0.2.0 ran back to back: 20 cold JVMs per round, two rounds, Java 21.0.9, an idle machine (#885).

| | `create` | `first_get_a` | `close` | `total_ns` |
|---|---:|---:|---:|---:|
| Tiko 0.2.0 | 40–44 | 19–20 | 0.7–0.8 | 60–65 |
| Tiko `main` | 53 | 19 | 3.0 | 74–75 |

A bench run loads 1252 classes on `main` and 1169 on 0.2.0, of them 69 and 44 Tiko classes. Where the
extra time goes, from class-load timestamps (median of 12 runs) and by taking each piece out:

| Cost | ms | What it buys |
|---|---:|---|
| Finding each module's container through `ServiceLoader` (`TikoModule`) | ~5 | Several Tiko modules boot from one shaded fat jar. A fat jar keeps one copy of a fixed-path resource, but merges `META-INF/services` (#537). |
| Runtime parts added since 0.2.0, about 1 ms each: the overflow policy, the bound `@Configuration` records, the unit-of-work carrier, the threads the container owns | ~4 | Backpressure for async handlers (#109), the framework's own `tiko.*` keys bound like any `@Configuration` (#114), a unit of work across coroutine suspension (#677), and a report of any thread that outlives `close()` (#634). |
| `close()` stopping the threads the container owns | ~2 | Async handlers in flight finish, with their transports still open, before the container closes (#721). |

Measured and left out, because they saved nothing outside the noise:

- A class instead of the `OverrideKey` record, and a loop instead of the stream in `ModuleDescriptors`.
  The first lambda and the first record `hashCode` cost the same wherever they come first, and an
  application pays them anyway.
- Reading `META-INF/services/io.tiko.TikoModule` without loading the module classes.

## Caveats

- Single machine, default JVM, default GC. Numbers will move on different hardware.
- Twenty samples per framework — enough for medians, not for tail behaviour.
- The `println` workload is part of the measurement. A framework whose factory eagerly initialises everything pays the
  IO cost during `create_ns`; one that lazy-inits pays it during `first_get_*`. Both are real costs the user sees.
- `plain` is unfair to itself: `create_ns ≈ 0` because there is no container, so all the construction cost falls into
  `first_get_a_ns`. That's not a bug; it's what no-DI looks like.
- The runner is PowerShell-only for now. A `.sh` equivalent for Linux/macOS contributors is welcome but not in scope of
  the initial setup.

## Design

See `docs/superpowers/specs/2026-05-06-startup-comparison-design.md` for the full design and the rationale behind every
choice.
