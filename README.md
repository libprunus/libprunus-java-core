# libprunus

An opinionated convention framework for Java modules. Current conventions:

- A coherent Java build profile (toolchain + JaCoCo coverage gates).
- Annotation-driven, build-time bytecode generation for structured method-entry/exit logging and safe-by-default `toString()` rendering.

## Modules

| Module                  | Role                                                            |
| ----------------------- | --------------------------------------------------------------- |
| `libprunus-core`        | The core Java library, annotations and runtime support.        |
| `libprunus-core-plugin` | Gradle build-time plugin serving `libprunus-core`.              |
| `libprunus-crypto`      | Zeroable secrets and generated passwords ([docs](docs/usage/crypto.md)). |
| `libprunus-crypto-zip`  | Streams password-protected zip archives (AES-256 or ZipCrypto) ([docs](docs/usage/crypto.md#encryptedzipwriter)). |
| `libprunus-ai`          | Provider-neutral model client: requests, routing, caching, cost and usage accounting ([docs](docs/usage/ai.md)). |
| `libprunus-ai-http`     | HTTP transport for `libprunus-ai`, built on Apache HttpClient 5 ([docs](docs/usage/ai-http.md)). |
| `libprunus-ai-openai`   | OpenAI provider for `libprunus-ai`: responses, batches and reranking ([docs](docs/usage/ai-openai.md)). |
| `libprunus-document`    | Text and Word templates, and Markdown to Word ([docs](docs/usage/document.md)). |
| `libprunus-document-rendering` | Chooses plain text or Markdown rendering for scalar values, with Markdown limits and refusals. |
| `libprunus-file`        | Checks that a file's content matches its declared type, under a budget ([docs](docs/usage/file.md)). |
| `libprunus-flyway`      | One-shot Flyway migration runner ([docs](docs/usage/flyway.md)). |
| `libprunus-json`        | Strict JSON reading, checking and canonical writing under explicit limits ([docs](docs/usage/json.md)). |
| `libprunus-spring`      | Spring Boot integration for `libprunus-core`.                   |
| `libprunus-bom`         | Maven BOM aligning module versions.                             |

The `python-test-environment` project provisions the Python environment that tests use; it is not published. Build logic lives in the included builds `build-logic` and `build-foundation`, and `tools/` holds developer scripts; none of these is a library.

## Getting started

Apply the plugin and pull in the core library through the BOM:

```kotlin
plugins {
    id("org.libprunus.libprunus-core-plugin")
}

dependencies {
    implementation(platform("org.libprunus:libprunus-bom:<version>"))
    implementation("org.libprunus:libprunus-core")
}
```

That alone gives the module the Java build conventions described in [Java toolchain & coverage](#java-toolchain--coverage). One thing it does not supply: the plugin adds `junit-platform-launcher` to `testRuntimeOnly` without a version, so the module must also import a platform that manages it (the Spring Boot BOM, or `org.junit:junit-bom`).

### Enable AOT (optional)

AOT bytecode rewriting is off by default. Turn it on only when you want method logging or `toString` rewriting:

```kotlin
prunus {
    aot {
        enabled = true
        logRegistryClass = "com.example.AppLoggingConvention"
    }
}
```

`logRegistryClass` must point to a `@LogRegistry`-annotated class. The class itself is just a declaration site; annotations placed on it drive method logging and `toString` rewriting for the whole module:

```java
package com.example;

import org.libprunus.core.log.annotation.LogRegistry;

@LogRegistry
public final class AppLoggingConvention {
    private AppLoggingConvention() {}
}
```

See [docs/usage/logging.md](docs/usage/logging.md) for the full set of registry annotations (`@MethodLoggingProfile`, `@ToStringProfile`, `@MethodLoggingField`, `@DirectToStringWhitelist`, `@MaxMessageLength`, `@Sensitive`, `@DoNotLog`, `@DoLog`).

Contextual fields declared with `@MethodLoggingField` are emitted as SLF4J key-value pairs; with Spring Boot, `libprunus-spring` ships opt-in logback fragments to surface them in text logs (or use structured JSON); see [Making contextual fields visible](docs/usage/logging.md#making-contextual-fields-visible).

## Java toolchain & coverage

The optional `javaBuild { ... }` block configures the Java toolchain and verification. This example enables Spock and the license gate and raises the line coverage threshold. The published plugin defines the conventions in [JavaBuildExtension](libprunus-core-plugin/src/main/java/org/libprunus/core/plugin/buildlogic/JavaBuildExtension.java).

```kotlin
prunus {
    javaBuild {
        spockEnabled = true
        lineCoverageThreshold = 0.95
        licenseGateEnabled = true
    }
}
```

`targetJavaVersion` selects the toolchain Gradle will provision (auto-download per your Gradle settings) and also sets the `--release` flag on every `JavaCompile` task. The three coverage thresholds wire into `JacocoCoverageVerification` and run as part of `check`. `spockEnabled` (default `false`) applies the Groovy plugin, adds Spock to `testImplementation` with Groovy pinned strictly to the version Spock supports, and formats `src/**/*.groovy` with Spotless; tests stay JUnit-only otherwise.

The strict Groovy pin lives on the plugin's own test dependency, not in `libprunus-bom`: the Spring Boot BOM manages Groovy 5, which the Groovy 4 build of Spock rejects, and only a strict version on a declared dependency can downgrade it. A module that imports the BOM and uses Spock without this plugin must declare that pin itself, e.g. `testImplementation("org.apache.groovy:groovy:<version>!!")`.

`pitestEnabled` (default `true`) wires PIT mutation testing into `check`, running after `test`; the build fails below `mutationThreshold` (default `70`% kill rate). PIT targets `${project.group}.*`, so the consuming module must set a `group`; modules with no mutable production code pass (no-mutations is lenient, not a failure). Opt out with `pitestEnabled = false`, which only removes PIT from `check`; `./gradlew pitest` still runs on demand. PIT defaults to the same worker count as `Test.maxParallelForks` (half the available processors, at least one); `-Pprunus.test.maxParallelForks=<n>` controls both. The `pitest { }` extension is always available for independent tuning (`threads`, `excludedClasses`, ...); values set there take precedence over the convention.

`licenseGateEnabled` (default `false`) is off because it needs something the plugin cannot supply: turning it on applies the jk1 license-report plugin, scans the `runtimeClasspath` and binds `checkLicense` to `check`, reading the allow-list from `config/allowed-licenses.json` **relative to the settings directory**; the build fails if that file is absent. While the flag is `false` the plugin is never applied, so it costs nothing at configuration time.

See [docs/usage/](docs/usage/) for AOT method logging, POJO rendering, Spring Boot autoconfiguration, and [database migrations](docs/usage/flyway.md).

## Build conventions

Applying `org.libprunus.libprunus-core-plugin` is the single entry point. Downstream modules inherit the following conventions without any further wiring.

### Gradle plugins applied on the consumer's behalf

| Plugin | Role |
| --- | --- |
| `java` | Java layout, plus a sources jar and a javadoc jar. Apply `java-library` yourself if the module needs an `api` configuration. |
| `jacoco` | Coverage instrumentation and verification (see [Java toolchain & coverage](#java-toolchain--coverage)). |
| `com.diffplug.spotless` | Format gate. |
| `net.bytebuddy.byte-buddy-gradle-plugin` | Applied **only** when AOT is enabled; drives the bytecode rewriting. |
| `net.ltgt.errorprone` | Hosts the NullAway null-safety gate. |
| `info.solidsoft.pitest` | PIT mutation-testing gate, bound to `check` (after `test`). |
| `com.github.jk1.dependency-license-report` | Applied **only** when `licenseGateEnabled = true`. |

### Conventions set on every module

- **Java compile**: UTF-8, `-parameters`, `-Werror`, `--release <targetJavaVersion>`, plus `-Xlint:all,-serial,-processing,-classfile,-this-escape`. With `-Werror`, any of those lint categories fails the consumer's build.
- **Test**: JUnit Platform, finalized by the JaCoCo report. `maxParallelForks` defaults to half the machine's core count; override with `-Pprunus.test.maxParallelForks=<n>`. Adds `org.junit.platform:junit-platform-launcher` without a version, so the module must import a platform that manages it (e.g. the Spring Boot BOM).
  When the Gradle JVM uses a filename encoding other than UTF-8, test tasks skip HTML reports and still write JUnit XML. With UTF-8, Gradle uses the downstream build's report settings as usual.
- **Coverage gates**: `JacocoCoverageVerification` runs as part of `check`.
- **Format**: Palantir Java format on `src/**/*.java` and Kotlin-DSL formatting on `**/*.gradle.kts`, both enforced by Spotless; with `spockEnabled`, `src/**/*.groovy` is formatted too.
- **Null-safety**: NullAway (Error Prone, JSpecify mode): every production package must be `@NullMarked` (else the build fails), and `@NullMarked` code is null-checked at `error` severity.
- **Mutation testing**: PIT runs as part of `check` (after `test`); the build fails below `mutationThreshold` (default 70%). Requires the module's `group`. Opt out with `pitestEnabled = false`.
- **License gate**: off by default. `licenseGateEnabled = true` binds `checkLicense` to `check`, with the allow-list at `config/allowed-licenses.json`.

### Tool versions passed downstream

These versions are pinned in `build-logic/gradle/libs.versions.toml` (single source), bundled into the plugin, and injected into the consumer build, so consumers need no version management for them:

| Tool | Role |
| --- | --- |
| `com.google.errorprone:error_prone_core` | Error Prone compiler hosting NullAway |
| `com.uber.nullaway:nullaway` | Null-safety checks + `RequireExplicitNullMarking` enforcement |
| `org.jspecify:jspecify` | `@NullMarked` / `@Nullable` annotations (`implementation`; also `api` when `java-library` is applied) |
| `org.spockframework:spock-core` | Spock tests (opt-in via `spockEnabled`) |
| `org.apache.groovy:groovy` | Groovy for Spock (opt-in) |
| `info.solidsoft.gradle.pitest:gradle-pitest-plugin` | Gradle plugin driving PIT |
| `org.pitest:pitest` | PIT mutation engine |
| `org.pitest:pitest-junit5-plugin` | JUnit Platform / Spock support for PIT |

## Documentation

- [docs/usage/](docs/usage/): user-facing references (AOT logging, runtime contracts, wiring).
- [docs/contributing/](docs/contributing/): contributor rules.
