# Architecture Invariants Registry

This registry is the reference truth that `tiko-architect` checks every release delta against.
Each invariant is a load-bearing rule for tiko-di's architecture — a constraint that, if
violated, erodes the compile-time-safety pitch, breaks the public contract, or introduces a
class of runtime surprise the framework exists to prevent. The registry is independently
citable: contributors, CLAUDE.md, and agent skills reference invariants by ID (ARCH-1 …
ARCH-22). It is a living document — `tiko-architect` proposes additions in its step-5
self-audit whenever a release introduces a new rule that should be codified.

---

### ARCH-1 — tiko-api stays zero-dependency

**Statement.** Nothing in `tiko-api` may add a third-party (or cross-module) runtime
dependency.

**Rationale.** `tiko-api` is the zero-dep core every other module and consumer depends on; a
dep here propagates to everyone and breaks the cold-start / compile-time-safety pitch.

**Anchor.** CLAUDE.md "Module Dependencies (core chain)"; `tiko-api/pom.xml`.

**Violation looks like.** A `<dependency>` added to `tiko-api/pom.xml`, or an `import` of a
non-JDK / non-`io.tiko` type in `tiko-api/src/main`.

---

### ARCH-2 — annotations are SOURCE retention by default

**Statement.** Annotations the processor reads are `RetentionPolicy.SOURCE`. The only
documented RUNTIME exceptions are `@PostConstruct` and `@PreDestroy`, because the container
invokes them via generated code at runtime, and `@Named`, because `@TikoTest` reads it on
test-method parameters to look the named component up (#715). The container never reads
`@Named`: wiring by name is still generated at compile time. `tiko-test`'s `@TikoTest`,
`@TikoTestOptions` and `@EventScopeTest` are RUNTIME too: JUnit and the extension read them
from the test class. `@GeneratedComponent`
(`tiko-runtime`) is `CLASS`: the processor writes it on generated factories so that a later
compile, which sees only class files, can read what the SOURCE-retained `@Component` said
(#707). It is absent from reflection and never read at run time.

**Rationale.** Compile-time concerns must not leak into runtime bytecode; SOURCE retention is
a code-level invariant, not a version-pinning bet.

**Anchor.** `.claude/rules/api-surface.md` "Annotation Retention".

**Violation looks like.** A new framework annotation with `@Retention(RUNTIME)` whose
bytecode is never read at runtime by the container, generated code or the test extension;
or the container starting to read `@Named` (or any annotation) reflectively.

---

### ARCH-3 — event dispatch is type-keyed, never name-keyed

**Statement.** Event routing is keyed by the Java payload type; `@EventTrigger.eventName` is
an optional trace label for topology views, never a routing key. The key is the exact class: a
handler receives the events of the one class it subscribes to, and dispatch never walks an
event's supertypes (#729).

**Rationale.** Name-keyed dispatch is un-checkable at compile time — a typo or rename can
silently misroute an event. Type-keyed dispatch keeps wiring compile-time-checked, consistent
with tiko's no-runtime-surprises contract.

**Anchor.** `docs/events.md` "Trade-off positions" (the "Routing is by event type, not by name" bullet).

**Violation looks like.** A code path that dispatches or filters handlers by `eventName`
string comparison at runtime; framework docs / examples implying `eventName` affects which
handlers run; or dispatch that also delivers an event to the handlers of its supertypes.

---

### ARCH-4 — ErrorContext is sealed; new permits are intentionally compile-loud

**Statement.** `ErrorContext` is a sealed interface; adding a top-level permit is a
compile-time-loud breaking change for users with exhaustive `switch` expressions.

**Rationale.** The sealed hierarchy is the contract: users match on it exhaustively. Adding a
permit forces them to handle the new category — which is the point. Circumventing the seal
(e.g. adding a non-sealed escape hatch at the wrong level) silently breaks exhaustive
consumers.

**Anchor.** `tiko-api/src/main/java/io/tiko/ErrorContext.java` Javadoc.

**Violation looks like.** A new top-level error category added as a `non-sealed` class outside
the `permits` list; or a non-framework type implementing `ErrorContext` directly without being
a `TransportError` subtype.

---

### ARCH-5 — the three-scope model (SINGLETON / EVENT / PROTOTYPE); EVENT is single-frame in 0.x

**Statement.** The scope model has exactly three tiers — SINGLETON (application lifetime),
EVENT (one unit of work), and PROTOTYPE (per injection). EVENT is single-frame in `0.x`:
`runInEventScope`, `supplyInEventScope` and Kotlin's `inEventScope` throw `IllegalStateException`
where a unit is already open, an ordinary one or an installed carried one (ARCH-15).
Nestability is explicitly deferred.

**Rationale.** A stable, minimal scope model makes the cross-scope injection rules and proxy
generation decidable at compile time. Changing the count or semantics of scopes is a
framework-wide breaking change.

**Anchor.** CLAUDE.md "Scope Management"; `UnitOfWork` javadoc (`tiko-api`);
`ContainerGenerator.createRunInEventScopeCoreMethod` (`tiko-processor`); `UnitOfWorkElement` and
`inEventScope` (`tiko-coroutines`).

**Violation looks like.** A fourth scope introduced without a spec update; EVENT scope silently
re-entered (no `IllegalStateException`) before nestability is officially supported; or
`runInEventScope` blocking instead of throwing on re-entry.

---

### ARCH-6 — transports are entry points; distributed orchestration across processes is out of scope

**Statement.** Transports (Kafka, future RabbitMQ/JMS) are entry points that deliver events
into the in-process mesh. Distributed orchestration across multiple processes — sagas,
choreography engines, cross-process event chains — is explicitly out of scope; use a service
mesh.

**Rationale.** Keeping tiko single-process preserves its compile-time-safety guarantee:
cross-process coordination requires runtime contracts the framework cannot verify.

**Anchor.** `docs/VISION.md`, the bold bullet "Explicitly out of scope: distributed
orchestration across processes — use a service mesh" (in the Plug-in / out-of-scope list).

**Violation looks like.** A new module or API that routes events between two running JVM
processes through tiko itself; or a design doc treating tiko as a process-level orchestrator.

---

### ARCH-7 — compile-time safety / no runtime reflection in framework internals

**Statement.** Framework internals use typed dispatch and generated code; `Class.forName`,
`getMethod().invoke()`, and classpath scanning are forbidden in the framework's own hot paths.
All wiring is resolved at compile time via generated code.

**Rationale.** Runtime reflection contradicts tiko's compile-time-safety positioning and makes
errors undetectable until runtime. Typed dispatch is also debuggable and produces readable
generated code.

**Anchor.** CLAUDE.md "Design Philosophy"; memory `feedback_typed_dispatch`.

**Exceptions.** The boot finds what a module generated by name, once: `Tiko` and
`AggregatingContainer` load the generated container and `EventRegistry_<hash>` named by the
module's descriptor, and call `registerHandlers` / `injectConfigs` through `getMethod` with a
constant name (`Tiko#registerEventHandlers`, `AggregatingContainer#injectConfig`). Nothing on a
dispatch or lookup path reflects. Generated code may call an optional runtime module
(`tiko-coroutines`) only where the source needs it, a `suspend` handler or bridge, and the
processor first checks through the model that the module resolves, else it reports a compile
error that names the dependency (`KotlinConstructRules.suspendHandler` / `suspendSource`).
Recorded at the 0.8.0 gate.

**Violation looks like.** A new `Class.forName(...)` or `method.invoke(...)` call in
`tiko-runtime` or `tiko-processor` for hot-path dependency resolution; or runtime classpath
scanning added to the container bootstrap.

---

### ARCH-8 — interfaces and composition over impls and inheritance

**Statement.** Framework APIs take and return interfaces; new features compose existing
primitives. Inheritance is a fallback, not a default.

**Rationale.** Interface-first design keeps the framework extensible without breaking changes
and makes components independently testable against the interface contract rather than an
implementation detail.

**Anchor.** House rule set by the owner (2026-05-22). It has no anchor in code; this entry is
its record.

**Framework-internal public types.** `io.tiko.runtime` has public types that only Tiko's own
modules and generated code use: `UnitCarrier`, `CarriedUnit`, `ContainerWork`,
`DetachedUnitFrame`, `ContainerUnitOfWork`, and the `TikoOptions` members `openCarriedUnit`,
`runInDetachedUnit` and `closeTransports`. Their Javadoc says "For Tiko's own modules"; they are
not application API, and the rule above is about the API applications use. Kotlin's
`inEventScope` needs a `UnitOfWork` a container hands out (`UnitOfWork` javadoc). Recorded at the
0.8.0 gate.

**Violation looks like.** A new framework feature that requires consumers to extend a concrete
class; or a public API method whose return type is a concrete implementation rather than an
interface.

---

### ARCH-9 — framework output goes only through System.Logger

**Statement.** All framework logging uses `System.Logger` (JDK platform logging facade) with
the lazy-holder pattern. No logging-framework dependency, no `System.err.println`, no
`e.printStackTrace()` in framework or generated code.

**Rationale.** `System.Logger` works with zero logging-binding dependencies — users bridge to
slf4j/log4j2 via a `LoggerFinder`. A direct logging-framework dep in `tiko-runtime` or
`tiko-api` would force it on all consumers.

**Anchor.** `.claude/rules/framework-code.md` "Logging in Framework Code".

**Exception.** `tiko-mcp` writes MCP JSON-RPC messages to `System.out` (`McpStdioBridge`): stdout
is the MCP stdio protocol channel, not log output. Its logging still goes through
`System.Logger`. Recorded at the 0.6.0 gate.

**Violation looks like.** An `import org.slf4j.*` or `import org.apache.logging.*` in any
`tiko-api`, `tiko-runtime` or `tiko-coroutines` source file; a Kotlin logging library
(`kotlin-logging`, `mu.KotlinLogging`) or a `println(` in `tiko-coroutines`; or a
`System.err.println` / `printStackTrace` in framework or generated code; or `System.out` used for
anything other than a protocol channel.

---

### ARCH-10 — cross-scope injection (SINGLETON ← EVENT) requires the shorter-scoped bean to implement an interface

**Statement.** When an EVENT-scoped bean is injected into a SINGLETON, the processor generates
a proxy. The proxied bean must implement an interface; direct-class proxying is not supported.

**Rationale.** Proxy generation is the mechanism that makes cross-scope injection safe without
runtime reflection. Interface-backed proxies are compile-checkable and produce readable
generated code. Without an interface the processor must reject the injection with a clear
error.

**Anchor.** CLAUDE.md "Cross-scope injection rules (3×3)".

**Violation looks like.** The processor silently allowing a SINGLETON to inject an EVENT-scoped
concrete class (no interface) without generating a proxy or emitting a compile error; or a
generated proxy that bypasses the interface contract.

---

### ARCH-11 — every generated top-level type carries @Generated via the shared helper

**Statement.** Every top-level type emitted by an annotation processor is marked with
`@javax.annotation.processing.Generated(...)` using the shared helper
`io.tiko.processor.core.GeneratorAnnotations.generatedBy(GeneratorClass.class)`
(`tiko-processor-core`, which every processor module depends on).

**Rationale.** The `@Generated` marker lets IDEs grey out generated sources and coverage tools
exclude them. Consistency via the shared helper prevents per-generator drift.

**Anchor.** `.claude/rules/annotation-processors.md` "Generated Code Markings".

**History.** Until 0.7.0 the helper lived in `tiko-processor`, and `tiko-kafka-processor` built
the annotation inline (an exception recorded at the 0.6.0 gate). The helper moved to
`tiko-processor-core` and the Kafka generator uses it; there is no exception left.

**Violation looks like.** A new processor-emitted top-level class that lacks the `@Generated`
annotation; or a generator in any processor module that writes its own ad-hoc `@Generated`
instead of delegating to `GeneratorAnnotations.generatedBy(...)`.

---

### ARCH-12 — restriction-style features default permissive; tightening is opt-in

**Statement.** Features that restrict or guard what components can do (e.g. `expose = {...}` on
`@Component`, profile isolation) default to permissive behaviour.
Tightening is an explicit opt-in by the user.

**Rationale.** Benevolent defaults lower the adoption barrier: a user who does not configure a
restriction feature gets no surprises. Opt-in tightening is the stated design posture for any
new "guard" feature.

**Anchor.** House rule set by the owner (2026-05-13). It has no anchor in code; this entry is
its record.

**Not in scope.** Security fixes recorded as SEC-* entries in
[`security-model.md`](./security-model.md), validation of the user's own input (a malformed
value, a misspelled key, a repeated YAML key) and correctness diagnostics (a missing dependency,
a non-public hook) may fail by default — they are not restriction features. Their behaviour
changes belong in the release notes with a migration line. Clarified at the 0.6.0 gate, where
#497, #464, #495, #498 and #114 tightened defaults under this reading.

At the 0.7.0 gate four checks that fail by default, with no switch, were accepted under the same
reading or by the owner's decision: an injection point without `@Named` whose type has several
named providers and no unnamed one (#724; a single named provider still answers it), a
`@TestComponent` whose scope differs from the main component it shadows (#707), a thread that
outlives a `@TikoTest` test (#637), and two `@KafkaSource` methods on one topic and consumer
group (#750). Each is in the 0.7.0 release notes with a migration line.

**Violation looks like.** A new restriction feature that is on-by-default and breaks existing
tiko users who have not opted in; or a compile error from a restriction feature that fires
without any user-visible configuration to disable it.

---

### ARCH-13 — docs describe shipped reality

**Statement.** Agent-facing and user docs — CLAUDE.md, the bundled skills, cookbooks, README,
VISION — match the actual `0.x` API: no documenting non-existent features, all code examples
must be valid, and contracts are described as they actually behave.

**Rationale.** Docs that drift from reality mislead both human contributors and AI agents
working on the codebase. The drift postmortem (#401–#406) showed that stale docs cause
systematic misreads of the architecture.

**Severity (calibration).** Cap a doc-coherence violation at **concern** (→ CONDITIONAL: ship,
file the fixes) unless the drift breaks a *published artifact* (a wrong coordinate in the
install snippet, a broken jar) — then it is a **blocker** (→ NO-GO). A code-sound release must
not be NO-GO'd by stale prose alone; the fixes are filed and shipped next. (Calibrated by the
0.3.0 retrospective dry-run, which would otherwise have NO-GO'd a released, working build.)

**Anchor.** The #401–#406 drift postmortem and the #408 archetype-doc-sync gate (issues on the
GitHub tracker). #408 covers the bundled-docs subset mechanically; ARCH-13 covers the broader
doc surface #408 does not reach automatically. The #408 gate is
`ArchetypeBundledSkillsInSyncTest` (with `ArchetypeDocSync`) under `tiko-archetype/src/test/`:
the in-repo foothold for the mechanical half. It covers two bundled copies, the archetype's and
the Kotlin starter's (`tiko-examples-gradle/kotlin-starter`, `ArchetypeDocSync.bundledDirs`).
Whatever the severity cap above, a red `ArchetypeBundledSkillsInSyncTest` on `main` fails the
release workflow: regenerate the copies before dispatch (#868).

**Violation looks like.** CLAUDE.md describing an annotation, scope, or API that was removed
or renamed without updating the doc; a cookbook showing an import path that no longer exists;
README install snippets pinning a version that is no longer the current release.

---

### ARCH-14 — runtime test seams live in the `TikoOptions` override family

**Statement.** Test affordances that need a runtime hand-off (holding a fake to assert on it)
are class-keyed, opt-in, container-owned-lifecycle builder methods on `TikoOptions` — the
`override(Class, ...)` / `replaceTransport(Class, Function)` shape. No global test flags, no
system properties, no ambient test mode.

**Rationale.** Codifies the tension resolved in #414: a transport's identity is fixed at
compile time by the generated bootstrap, but a test needs to hold the fake it asserts on. A
class-keyed builder method is the only shape that satisfies both — substitution stays explicit
and typed at the call site, the container keeps owning the lifecycle, and nothing about the
production path changes when no override is registered. Ambient switches (system properties,
static flags, an env-driven "test mode") would move the decision off the call site, leak
across tests through global state, and put a test-only branch in production wiring — the
class of runtime surprise the framework exists to prevent.

**Anchor.** `TikoOptions.Builder#replaceTransport` javadoc (`tiko-runtime`, applied by
`Tiko`); `docs/superpowers/specs/2026-07-04-issue-414-transport-substitution-design.md`.

**Violation looks like.** A new test knob added as a system property (`-Dtiko.test.*`), a
static mutable flag, or an environment variable instead of a `TikoOptions` builder method; a
production code path branching on whether tests are running.

---

### ARCH-15 — async dispatch detaches, never nests

**Statement.** An async `@EventHandler` runs in its own fresh EVENT unit, created by saving,
clearing, and restoring the publisher's frame around the dispatch — detachment, not nesting.
The public scope API (`runInEventScope` / `supplyInEventScope`) keeps throwing on re-entry, so
the single-frame rule of ARCH-5 is unaffected. An async handler of a framework lifecycle event
(`io.tiko.events.*`) gets no unit: it runs on the executor without one, because it observes
units, and a unit opened for it would publish the event it handles.

**Rationale.** Codifies the model shipped by #220. An async handler must not observe or mutate
the publisher's EVENT-scoped beans: the detached unit publishes its own lifecycle events and
runs its own teardown, which is the same contract a distributed consumer gets. This has to hold
even when the `CALLER_RUNS` overflow policy inlines the task on a borrowed publisher thread —
that case is what forces save/restore of the caller's frame rather than a plain new frame.
ARCH-5 owns the scope count and the single-frame rule; ARCH-15 owns how async dispatch obtains
its unit without violating either.

**Across modules (#811).** In a multi-module application the detached unit is opened in every
module, whichever one declares the handler. The handler's container hands the unit to
`TikoOptions.runInDetachedUnit`; the `AggregatingContainer` nests a detached frame of each
module's container (`DetachedUnitFrame`) around the handler and publishes the one lifecycle
pair. A container generated before 0.8.0 has no detached frame to offer and stays out of the
unit.

**Carried between threads (#677).** Work that leaves its thread and resumes on another one keeps
its unit through a `CarriedUnit`: a unit that is not bound to one `Runnable`. It holds a frame of
every module, is installed on the thread its work runs on and taken off when the work leaves, and
is closed once. It goes the way a detached unit goes: the container hands the request to
`TikoOptions.openCarriedUnit`, the `AggregatingContainer` spans every module and publishes the
one lifecycle pair, and each generated container swaps the frame through the same `swapFrame`
that sets the caller's frame aside for a detached unit. The unit's work runs on one thread at a
time. The unit itself can be on two threads for a moment: work that moves to another thread is
resumed there before the thread it left has taken the unit off. While it is installed,
`runInEventScope` on that thread throws, as inside any open unit (ARCH-5). `CarriedUnit.install()`
does not check for an open unit: whoever opens a carried unit for a caller asks
`UnitCarrier.hasUnitOpen()` first, as `inEventScope` does. Only a detached start installs one over
an open frame, a `suspend` handler that the publisher's thread starts under `CALLER_RUNS`, and it
sets that frame aside through `swapFrame` and puts it back (#871).

**In a coroutine (#677).** `tiko-coroutines` keeps one carried unit with one coroutine through a
context element (`UnitOfWorkElement`). The element opens the unit the first time its coroutine
runs and closes it when the coroutine's `Job` completes; kotlinx installs it on every resume and
takes it off on every suspension. `withContext` and the other scoping functions keep the element,
so they keep the unit. `launch` and `async` get a copy, so each runs in a unit of its own: a
concurrent child is an asynchronous hop, and ARCH-15's rule for one applies to it. `inEventScope`
where a unit is open throws (ARCH-5).

**The container's own coroutines (#678).** A coroutine the container launches, a `suspend`
`@EventHandler` (#677, through `SuspendHandlers`, which generated registry code calls),
runs in the container's scope (`ContainerCoroutines`) in a unit of its own, and
is a pending delivery until it has completed and that unit has closed. `close()` waits for it as
for any delivery. What still runs after the wait is cancelled before the container stops
delivering events, so a cancelled coroutine closes its unit while its singletons are alive.
A `suspend` handler holds one of `queueCapacity` places until its coroutine has completed, and a
publish that finds none free gets the `OverflowPolicy` (#679, `ContainerCoroutines.admit`). Under
`CALLER_RUNS` the handler starts on the publisher's thread, in its own unit, and that thread's
unit is put back when the handler suspends. With a timeout or retries (#680) the delivery is
still one coroutine: it runs its attempts one after another, each in a unit of its own, and
suspends for the backoff in between. A `suspend` `@KafkaSource` bridge (#681) is no coroutine of
the container: the consumer thread runs it (`SuspendBridges.run`), in a unit that travels with
the coroutine, and the runner, told by `GeneratedSourceDescriptor.opensItsUnit`, opens none of its
own. The record is committed after the unit has closed.

**Anchor.** `ContainerGenerator.createRunInDetachedFrameMethod` and `createSwapFrameMethod`
javadoc (`tiko-processor`); `AggregatingContainer.runInDetachedFrames`, `CarriedUnit`
(`tiko-runtime`); `UnitOfWorkElement` and `CoroutineContextElementContractTest`
(`tiko-coroutines`); `docs/superpowers/specs/2026-07-10-issue-220-async-event-scope-design.md`.

**Violation looks like.** Async dispatch reusing the publisher's open frame, in the handler's
module or in another one; a detached path that fails to restore the caller's frame in a
`finally`; `runInEventScope` made re-entrant or silently nesting; a second place that saves and
sets a container's frame; a `launch` or `async` child running in its parent's unit; or a context
element that carries a unit opened before its coroutine existed.

---

### ARCH-16 — cross-module discovery goes through `META-INF/services`, not single-copy resources

**Statement.** When the runtime must find something every module contributes (`@Configuration`
binders, transports), each module lists it in a `META-INF/services/<interface>` file and the
runtime discovers it with `ServiceLoader`. A fixed-name `META-INF/tiko/` resource that several
jars ship is not a discovery mechanism the runtime relies on to find every module.

**Rationale.** A shaded fat jar keeps one copy of each same-named resource, while the standard
`ServicesResourceTransformer` merges `META-INF/services` files — and a Kafka service already
needs it for `TransportBootstrap`. #531: an app's own `configs.txt` replaced `tiko-kafka`'s in a
fat jar and startup failed on "unknown key 'tiko.kafka'"; binders moved to
`META-INF/services/io.tiko.config.ConfigBinder`. `ServiceLoader` also replaces a reflective
registry lookup (ARCH-7). A binder found this way need not belong to a module: `tiko-kafka` binds
`KafkaConfig`, which no module lists in its `configs.txt`, and an aggregate container hands such a
record to every module, as a single-module container takes every bound record (#848).

**Anchor.** `ConfigBinding#bind` javadoc (`tiko-runtime`); `ConfigBinderServicesWriter`
(`tiko-processor`); the `TransportBootstrap` and `TikoModule` SPIs (`tiko-api`);
`ModuleDescriptors` (`tiko-runtime`).

Module containers follow it too (#537): each module's `container.properties`,
`components.txt` and `configs.txt` also live under `META-INF/tiko/modules/<container>/`, and a
generated `io.tiko.TikoModule` listed in `META-INF/services` points at them. The fixed-name
copies remain only so modules built by an older processor keep booting.

`META-INF/tiko/defaults.yaml` is a fixed-name resource that several jars may ship; `tiko-kafka`
ships one. It is within the rule because nothing relies on finding every copy: the runtime
layers the copies the classpath holds under the user's configuration, and a module's binder
binds without its own copy: every `KafkaConfig` field carries its default itself for that
reason (#531).

`META-INF/tiko/test-container.properties` (`Tiko`) and `META-INF/tiko/test-shadows.properties`
(`AggregatingContainer`) are fixed-name resources of a test compile. They are read in test mode
only (SEC-12), from the test output of the module under test, and never ship in a jar an
application runs (#871).

**Violation looks like.** A new module-shipped `META-INF/tiko/` resource that the runtime reads
from every jar to find each module's contribution; or a library module shipping a
`META-INF/tiko/` file that collides with the application's own in a fat jar.

---

### ARCH-17 — processor logic runs on the frontend-neutral model

**Statement.** Collecting, validating and generating run on `tiko-processor-core`'s model
(`ProcessingEnv`, `ClassDecl`, `TypeRef`, …) in `TikoPipeline` and `KafkaPipeline`. The javac
processing API (`javax.lang.model`, `javax.annotation.processing`) is imported only in
`io.tiko.processor.core.javac` and the javac entry classes, and the KSP API only in
`io.tiko.processor.core.ksp` and the KSP entry classes. JavaPoet's `Modifier` in generators is
the one exception. For the same wiring the two frontends give the same checks and the same
generated code; a construct one of them cannot express is a located compile error there, never a
different result.

**Rationale.** One pipeline serves Java (javac) and Kotlin (KSP). A rule written against one
frontend's API holds for that frontend only, so Java and Kotlin users would get different
checks and different generated code for the same wiring.

**Anchor.** `FrontendBoundaryTest` in `tiko-processor`, `tiko-kafka-processor` and
`tiko-processor-core`; CLAUDE.md "Annotation Processing". Recorded at the 0.7.0 gate.

**Violation looks like.** A validator, collector or generator that imports a frontend's API; a
check implemented in a frontend entry class instead of the pipeline; or a new check or generated
output tested on one frontend only (the paired tests are `*Test` / `Ksp*Test`, for example
`EventDestroyOrderTest` / `KspEventDestroyOrderTest`).

---

### ARCH-18 — generated class names carry the module's suffix

**Statement.** Every class a processor generates into `io.tiko.generated` for a module ends in
that module's `_<hash>` suffix: `TikoContainerImpl_<hash>`, `EventRegistry_<hash>`,
`TikoModule_<hash>`, and the factories and proxies named through `GeneratedNames`. The Kafka
processor, which does not see the DI container's name, names its bootstrap
`KafkaTransportBootstrap_<hash>` after the module's bridge classes. A `@Configuration` binder in
`io.tiko.generated.config` is `<Record>Binder_<hash>`, the hash of the record's qualified name.

**Rationale.** Every module generates into the same package. Without the suffix, two modules of
one application that each have a component `Health` both generate `HealthFactory`, and the
classpath keeps one of them (#726). Two modules with Kafka bridges, or two records named
`Settings`, lost the second one the same way (#869).

**Anchor.** `GeneratedNames` (`tiko-processor`), `KafkaTransportBootstrapGenerator.className`
(`tiko-kafka-processor`); `TwoModulesWithKafkaBridgesTest`, `SameNamedConfigInTwoModulesTest`;
`.claude/rules/annotation-processors.md` "Code Generation Strategy". Recorded at the 0.7.0 gate.

**Violation looks like.** A generator that composes a class name in `io.tiko.generated` by hand,
without the module's suffix.

---

### ARCH-19 — threads started for a container are owned by it

**Statement.** A thread that the runtime or a transport starts for a container comes from
`Container.threadFactory()`, or is one of the container's own dispatch and teardown threads.
The container's coroutines run on virtual threads it creates itself (`tiko-coroutine-N`, through
`ContainerWork.virtualThreads`), one per dispatch, and those are owned the same way.
The container reports the threads still running once `close()` has finished its bounded waits
(`TikoOptions.Builder#onThreadsOutlivingClose`), and `@TikoTest` fails the test that leaked one.
The JVM shutdown hook of `TikoDaemon` is not such a thread.

**Rationale.** A thread that survives its container cannot be attributed later: in a test suite
it shows up tests afterwards, as a flaky failure of something unrelated (#637).

**Exception: library timer threads.** Two JVM-wide timer threads that a library owns time the
container's delays: the JDK's `CompletableFuture` delay scheduler (an async handler's retry
backoff, `EventChainContext`) and kotlinx-coroutines' `DefaultExecutor` (a `suspend` handler's
timeout and backoff, `ContainerCoroutines.backoff`, `SuspendHandlers`). They only keep time: the
work resumes on the container's threads, and nothing of the container runs on them. Recorded at
the 0.8.0 gate (#871).

**Anchor.** `Container#threadFactory` javadoc (`tiko-api`); `OwnedThreads`, `ContainerWork`
(`tiko-runtime`); `ContainerCoroutines` (`tiko-coroutines`). Recorded at the 0.7.0 gate.

**Violation looks like.** Runtime or transport code that calls `new Thread(...)` or builds its
own executor for work tied to a container, so the thread is invisible to `close()`; a coroutine
of the container dispatched to `Dispatchers.Default`, `Dispatchers.IO` or the async event
executor, where a resume can be refused or run on a thread the container does not know.

---

### ARCH-20 — Kotlin stays in `tiko-coroutines`

**Statement.** `kotlin-stdlib` and `kotlinx-coroutines` are runtime dependencies of
`tiko-coroutines` only. `tiko-api`, `tiko-runtime`, `tiko-config`, `tiko-kafka` and `tiko-test`
pull in no Kotlin, so a Java application gets none. The processors take `kotlin-stdlib` and the
KSP API as `provided`: KSP supplies them, and javac users never see them.

**Rationale.** Java users are first-class: Kotlin support must not cost a Java application a
dependency or a class on its classpath. Code a Kotlin application needs at run time lives in the
one opt-in module.

**Anchor.** `tiko-coroutines/pom.xml`; the `<scope>provided</scope>` Kotlin and KSP dependencies
of `tiko-processor`, `tiko-processor-core` and `tiko-kafka-processor`; CLAUDE.md "Multi-Module
Structure" (`tiko-coroutines`, the one module written in Kotlin). Recorded at the 0.8.0 gate.

**Violation looks like.** A Kotlin or kotlinx dependency of compile or runtime scope in any
module but `tiko-coroutines`; a Kotlin source in another runtime module; or generated code a
Java application compiles referring to a Kotlin type.

---

### ARCH-21 — generated code is Java, and what it cannot call is a compile error

**Statement.** Both processors generate Java on both frontends. A declaration that generated
Java cannot name or call is a located compile error on KSP: a class hidden inside an enclosing
class Java cannot reach, a name that is not a Java identifier, a member that is neither public
nor Kotlin `internal`, a value class, a `suspend` function outside the places `tiko-coroutines`
runs one. Every rejected construct says what to do instead.

**Rationale.** One generator serves Java and Kotlin (ARCH-17). A Kotlin construct that
compiles to something Java cannot call would otherwise fail in the generated source, with a
javac error about a file the user never wrote, or at run time.

**Anchor.** `GeneratedCodeAccess` and `KotlinConstructRules` (`tiko-processor-core`);
`KotlinConstructRulesTest` (`tiko-processor`), which also checks that no rejection says to wait
for a milestone (#870); `.ai-skills/tiko-build/reference/kotlin.md` "Construct rules". Recorded
at the 0.8.0 gate.

**Violation looks like.** A generator emitting Kotlin; a KSP compile that fails in generated
Java (`*.java` in the error location) for a declaration the user wrote; or a rejection with no
suggested fix.

---

### ARCH-22 — cold start grows only by what it buys

**Statement.** On the cold-start bench in `comparisons/`, the median `total_ns` of a release
candidate (`create + first_get_a + first_get_b + close`) is at most 5 ms or 10 % above the
previous release's, whichever is larger. Growth above that is accounted for:
`comparisons/README.md` "What Tiko's `create()` pays for" names each cost, how many ms it takes and
what it buys.

**Rationale.** Start-up cost is part of what the README measures and publishes, and it grows a
millisecond at a time: from 0.2.0 to 0.7.0 `total_ns` went from 60–65 to 74–75 ms over seven
releases, and no one decided it (#885). Tiko does not have to be the fastest. What it costs is
chosen, and written down.

**Anchor.** `comparisons/compare-tiko.ps1`, which measures both versions back to back and prints
the verdict; `comparisons/README.md` "What Tiko's `create()` pays for";
`ExampleVersionsInSyncTest.coldStartBenchMeasuresTheReleaseTheReadmeInstalls`, which keeps the
bench on the release `README.md` installs. Recorded at the 0.8.0 gate (#887).

**Measuring.** By hand, on an idle machine (IDEs and builds closed), not in CI: on a shared
runner the timing measures the runner. The script gives no verdict when `java -version` spreads
by more than 5 ms across its runs, or when one version's rounds disagree by more than 3 ms or
10 %.

**Violation looks like.** Growth over the threshold that `comparisons/README.md` does not account
for (violated, NO-GO). Growth over it with each cost named is eroded (CONDITIONAL).
