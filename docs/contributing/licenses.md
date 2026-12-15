# Third-party licenses

Two automated gates run as part of `check`. Both are wired in `build-logic`, so they apply to this
repository only: a downstream consumer of `libprunus-core-plugin` inherits neither:

- `checkLicense` (jk1 gradle-license-report) validates the `runtimeClasspath` closure against
  `config/allowed-licenses.json`.
- `cyclonedxDirectBom` writes an SBOM to `build/reports/sbom/bom.json`.

Those two are the authoritative inventory. This file only records the judgements a machine cannot
make.

## Why the two exceptions exist

`config/allowed-licenses.json` allows Apache-2.0, MIT, BSD-3-Clause and public domain, plus:

- `dev.equo.ide:solstice`: EPL-2.0, reaching us transitively through the Spotless Gradle plugin
  8.12.0 (`spotless/lib-extra/build.gradle.kts`). It is used only at build time.
- `info.solidsoft.gradle.pitest:gradle-pitest-plugin`: publishes no license metadata the report can
  read, so it is allowed by coordinate and version instead of by license.

## Weak-copyleft components the gate never sees

`licenseReport.configurations` is limited to `runtimeClasspath`, so `compileOnly` and test
dependencies fall outside the gate entirely. The following dependencies use weak-copyleft licenses.

- `org.junit.platform:junit-platform-launcher`: EPL-2.0; injected into every project as a test
  runtime dependency, never shipped.
- `ch.qos.logback:logback-classic`: EPL-2.0 or LGPL-2.1-only; test scope only.

Neither reaches a published artifact, so neither imposes obligations on consumers.
