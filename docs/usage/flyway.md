# Database migrations

`libprunus-flyway` runs exactly one Flyway command while the application context starts. Connection,
locations and tuning stay on Spring's own `spring.datasource.*` and `spring.flyway.*` keys.

## Wiring

```kotlin
dependencies {
    implementation(platform(libs.spring.boot.dependencies))
    implementation(platform(libs.libprunus.bom))
    implementation(libs.spring.boot.starter.flyway)
    runtimeOnly(libs.libprunus.flyway)
    // flyway-core covers H2 and SQLite. Every other vendor needs its own artifact plus the JDBC
    // driver, and the coordinates are not uniform: flyway-database-postgresql,
    // flyway-database-oracle, flyway-database-hsqldb, but flyway-mysql and flyway-sqlserver.
    runtimeOnly(libs.flyway.database.postgresql)
    runtimeOnly(libs.postgresql)
}
```

## The one property

The standalone migration application and the Flyway module share the `prunus.flyway` prefix.

`prunus.flyway.command` (`PRUNUS_FLYWAY_COMMAND`), required, bound leniently: `migrate` and
`MIGRATE` name the same command.

| Command | Effect |
| --- | --- |
| `migrate` | Applies pending scripts. |
| `validate` | Compares applied scripts with the classpath; changes nothing. |
| `info` | Logs version, state and description per migration; changes nothing, and in particular applies nothing; the application then serves an unmigrated schema. |
| `repair` | Rewrites schema history: drops failed entries, realigns the checksums of applied scripts, and **marks every applied migration absent from the current `locations` as deleted**. Give it the same `locations` as `migrate`, or it erases history for the scripts it cannot see. |
| `baseline` | Marks an existing schema as the starting point, at `spring.flyway.baseline-version`; Boot defaults it to `1`, which excludes `V1` from ever running. Set it deliberately. |

`clean` is absent on purpose: it drops every object in the configured schemas.

## Failure behaviour

| Situation | Result |
| --- | --- |
| `prunus.flyway.command` unset, empty or unknown | Startup fails. |
| Nothing would run the migration: no datasource, no `spring-jdbc`, or an application `Flyway` bean that suppresses Boot's `FlywayMigrationInitializer` | Startup fails, instead of exiting 0 having done nothing. |
| The application defines its own `FlywayMigrationStrategy` | The command bean backs off and requires no property. The guard still applies. |
| `spring.flyway.enabled=false` | Nothing runs, nothing fails. |
| Migration error | Exception propagates; startup fails. |

Both the required property and the guard apply to every context this module starts in, a
consumer's `@SpringBootTest` included. In a test context that needs no database, set
`spring.flyway.enabled=false`, which switches both off. Where a context has a database but runs
migrations through an application-defined `Flyway` bean, drop the guard alone; the required property
still applies:

```properties
spring.autoconfigure.exclude=org.libprunus.flyway.FlywayMigrationGuardAutoConfiguration
```

## Environment-scoped migrations

Scripts only some environments run are a `locations` matter, not a `prunus.flyway.*` one. Add the
extra directory in that environment's own configuration (a profile-scoped file or
`SPRING_FLYWAY_LOCATIONS`), restating the whole list, since a list is replaced, never merged:

```yaml
spring:
  flyway:
    locations:
      - classpath:db/migration/common
      # - classpath:db/migration/dev
```

The shared directory is the environment's sibling, not its parent: locations are scanned recursively,
so a parent would hand every environment's scripts to all of them.

Do not build the directory name from a variable: an unset or misspelled one names a directory that does
not exist, and Flyway skips it without a word.

Make the environment's scripts repeatable and prefix them, e.g. `R__dev_seed.sql`: repeatables run after
every versioned migration, so they can rely on the shared schema, but they are keyed by description, so
a name another location also uses aborts the run. They re-run whenever their checksum changes, so they
must be idempotent (`CREATE TABLE IF NOT EXISTS`, `INSERT … ON CONFLICT DO UPDATE`).

A database must always be given the same locations. Drop a directory whose scripts it already applied and
`validate` fails; `repair` would delete their history rows instead.
