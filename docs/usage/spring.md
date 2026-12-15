# Spring Boot

## Declaring required settings

Implement `org.libprunus.spring.config.required.RequiredSettingsContributor` once per contributing
module. Register its no-argument implementation in the module's `META-INF/spring.factories` under
the key `org.libprunus.spring.config.required.RequiredSettingsContributor`. In
`requiredSettings(Environment)`, use the module's startup activation rule and return the active
`RequiredSetting` definitions. Return an empty list for an inactive feature. Declare only inputs
the deployer must supply, and keep each shared input's declaration in its owning module. Contributors
run before bean creation. Keep client construction and credential retrieval in the consuming code.

Each definition supplies its `source()`, `settingName()`, `purpose()`, and `howToFill()`. Keep the
purpose and fill instructions safe to print. For `CONFIGURATION_PROPERTY`, use the canonical name of
a scalar property. For `ENVIRONMENT_VARIABLE`, use the exact operating-system variable name. Every
consumer of an `ENVIRONMENT_VARIABLE` setting must read the process environment through
`ConfigurableEnvironment.getSystemEnvironment()` or `System.getenv()`, using the name from that same
definition and bypassing Spring property lookup. If a configured reference points to a required
process variable, declare the variable itself.

For a `SpringApplication` launch, the check uses the environment after config data and context
initializers have run. Supply required inputs by that point. Blank values and unresolved placeholders
count as present. The consuming code still binds and validates its values. If any inputs are missing,
Spring Boot reports all of them together before context refresh, with their purposes and fill
instructions.

See Spring Boot 4.1.2, `reference/pages/features/spring-application.adoc`, under “Application Events
and Listeners” and “Startup Failure”.
