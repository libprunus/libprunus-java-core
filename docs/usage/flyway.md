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
    // flyway-core covers H2 and HSQLDB; PostgreSQL, MySQL, SQL Server and Oracle each need
    // their own flyway-database-* artifact, plus the JDBC driver.
    runtimeOnly(libs.flyway.database.postgresql)
    runtimeOnly(libs.postgresql)
}
```

## The one property

`prunus.flyway.command` (`PRUNUS_FLYWAY_COMMAND`), required, bound leniently — `migrate` and
`MIGRATE` name the same command.

| Command | Effect |
| --- | --- |
| `migrate` | Applies pending scripts. |
| `validate` | Compares applied scripts with the classpath; changes nothing. |
| `info` | Logs version, state and description per migration. |
| `repair` | Rewrites schema history after a failed migration or a corrected checksum. |
| `baseline` | Marks an existing schema as the starting point. |

`clean` is absent on purpose: it drops every object in the configured schemas.

## Failure behaviour

| Situation | Result |
| --- | --- |
| `prunus.flyway.command` unset, empty or unknown | Startup fails. |
| Nothing would run the migration — no datasource, no `spring-jdbc`, or an application `Flyway` bean that suppresses Boot's `FlywayMigrationInitializer` | Startup fails, instead of exiting 0 having done nothing. |
| The application defines its own `FlywayMigrationStrategy` | The command bean backs off and requires no property. The guard still applies. |
| `spring.flyway.enabled=false` | Nothing runs, nothing fails. |
| Migration error | Exception propagates; startup fails. |

Both the required property and the guard apply to every context this module starts in, a
consumer's `@SpringBootTest` included. Set `spring.flyway.enabled=false` where a context
deliberately has no database, or drop the guard alone with:

```properties
spring.autoconfigure.exclude=org.libprunus.flyway.FlywayMigrationGuardAutoConfiguration
```
