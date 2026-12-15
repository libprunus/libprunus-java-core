package org.libprunus.spring.config.required

import java.nio.file.Path
import org.libprunus.spring.config.required.fixture.AlphaContributor
import org.libprunus.spring.config.required.fixture.BetaContributor
import org.libprunus.spring.config.required.fixture.FactoryJars
import org.libprunus.spring.config.required.fixture.FeatureContributor
import org.libprunus.spring.config.required.fixture.FixtureEnvironment
import org.libprunus.spring.config.required.fixture.FixtureFeature
import org.libprunus.spring.config.required.fixture.PresenceContributor
import org.libprunus.spring.config.required.fixture.SharedFirstContributor
import org.libprunus.spring.config.required.fixture.SharedSecondContributor
import org.libprunus.spring.config.required.fixture.SourceContributor
import org.springframework.boot.SpringApplication
import org.springframework.boot.context.event.ApplicationContextInitializedEvent
import org.springframework.boot.diagnostics.FailureAnalyzedException
import org.springframework.context.support.GenericApplicationContext
import spock.lang.Specification
import spock.lang.TempDir

class RequiredSettingsReaderSpec extends Specification {

    private static final String RESTART_ACTION = "Supply the listed settings and restart the application."
    private static final String ALPHA_BETA_REPORT = """\
Missing required settings

ALPHA_SIGNING_KEY (environment variable)
  Purpose: Signs alpha deliveries.
  How to fill: Inject ALPHA_SIGNING_KEY into the application process.

BETA_REGION (environment variable)
  Purpose: Authorizes beta deliveries.
  How to fill: Inject BETA_REGION into the application process.

alpha.endpoint (configuration property)
  Purpose: Endpoint for alpha deliveries.
  How to fill: Set alpha.endpoint to the alpha endpoint.

beta.destination (configuration property)
  Purpose: Destination for beta deliveries.
  How to fill: Set beta.destination to the beta destination."""

    @TempDir
    Path directory

    private final List<GenericApplicationContext> contexts = []
    private final RequiredSettingsReader reader = new RequiredSettingsReader()

    def cleanup() {
        contexts*.close()
    }

    def "a property is missing only when its source lacks the name, whatever a supplied value holds"() {
        given:
        def properties = supplied ? ["presence.value": value] : [:]
        def event = eventFor(properties, [:], [PresenceContributor])

        when:
        def failure = failureOf(event)

        then:
        (failure != null) == missing
        headings(failure) == (missing ? ["presence.value (configuration property)"] : [])

        where:
        supplied | value                || missing
        false    | null                 || true
        true     | ""                   || false
        true     | " \t "               || false
        true     | "opaque-value-0f3a"  || false
    }

    def "a supplied placeholder that resolves to nothing still counts as supplied"() {
        given:
        def event = eventFor(["presence.value": '${no.such.reference}'], [:], [PresenceContributor])

        when:
        def failure = failureOf(event)

        then:
        failure == null
    }

    def "no contributor on the class path is a successful empty result"() {
        given:
        def event = eventFor([:], [:], [])

        when:
        def failure = failureOf(event)

        then:
        failure == null
    }

    def "a relaxed process-variable spelling satisfies a property and the declared variable satisfies its own"() {
        given:
        def event = eventFor([:], [RELAXED_ENDPOINT: "https://endpoint.example.invalid", SOURCE_ONLY_KEY: "key-value"],
                [SourceContributor])

        when:
        def failure = failureOf(event)

        then:
        failure == null
    }

    def "a variable name supplied only as a property is still missing while the property declaration is satisfied"() {
        given:
        def event = eventFor(["relaxed.endpoint": "https://endpoint.example.invalid", SOURCE_ONLY_KEY: "key-value"],
                [:], [SourceContributor])

        when:
        def failure = failureOf(event)

        then:
        headings(failure) == ["SOURCE_ONLY_KEY (environment variable)"]
    }

    def "a property supplied only through the process variable named for it is not reported while the variable is"() {
        given:
        def event = eventFor([:], [RELAXED_ENDPOINT: "https://endpoint.example.invalid"], [SourceContributor])

        when:
        def failure = failureOf(event)

        then:
        headings(failure) == ["SOURCE_ONLY_KEY (environment variable)"]
    }

    def "every omission across two contributors reaches one failure in a fixed order, whatever the jar order"() {
        given:
        def event = eventFor([:], [:], order)

        when:
        def failure = failureOf(event)

        then:
        verifyAll {
            failure.class == FailureAnalyzedException
            failure.message.replace("\r\n", "\n").stripTrailing() == ALPHA_BETA_REPORT
            failure.analysis().action == RESTART_ACTION
            failure.cause == null
        }

        where:
        order                              | _
        [AlphaContributor, BetaContributor] | _
        [BetaContributor, AlphaContributor] | _
    }

    def "supplied and unrelated settings stay out of the report of the remaining omissions"() {
        given:
        def event = eventFor(["alpha.endpoint": "https://alpha.example.invalid", "unrelated.setting": "unrelated-value"],
                [BETA_REGION: "beta-region-value"], [AlphaContributor, BetaContributor])

        when:
        def failure = failureOf(event)

        then:
        verifyAll {
            headings(failure) == ["ALPHA_SIGNING_KEY (environment variable)", "beta.destination (configuration property)"]
            !failure.message.contains("alpha.endpoint")
            !failure.message.contains("BETA_REGION")
            !failure.message.contains("unrelated")
        }
    }

    def "an input declared twice with identical guidance is reported once and differing guidance shares one heading"() {
        given:
        def event = eventFor([:], [:], [SharedFirstContributor, SharedSecondContributor])

        when:
        def failure = failureOf(event)
        def report = failure.message
        def regionStart = report.indexOf("shared.region (configuration property)")
        def zoneStart = report.indexOf("shared.zone (configuration property)")
        def regionSection = report.substring(regionStart, zoneStart)

        then:
        verifyAll {
            headings(failure) == ["shared.region (configuration property)", "shared.zone (configuration property)"]
            report.count("Purpose: Zone shared by two modules.") == 1
            regionSection.contains("Purpose: Region used by the first module.")
            regionSection.contains("How to fill: Set shared.region for the first module.")
            regionSection.contains("Purpose: Region used by the second module.")
            regionSection.contains("How to fill: Set shared.region for the second module.")
        }
    }

    def "a supplied secret never reaches the failure's text, action, rendering or stack trace"() {
        given:
        def sentinel = "sentinel-9c41d7e2"
        def event = eventFor(["alpha.endpoint": sentinel], [ALPHA_SIGNING_KEY: sentinel], [AlphaContributor, BetaContributor])

        when:
        def failure = failureOf(event)
        def stackTrace = new StringWriter()
        failure.printStackTrace(new PrintWriter(stackTrace))

        then:
        verifyAll {
            failure.message.contains("BETA_REGION (environment variable)")
            failure.message.contains("Purpose: Authorizes beta deliveries.")
            failure.message.contains("How to fill: Inject BETA_REGION into the application process.")
            !failure.message.contains(sentinel)
            !failure.analysis().action.contains(sentinel)
            !failure.toString().contains(sentinel)
            !stackTrace.toString().contains(sentinel)
            failure.cause == null
            failure.suppressed.length == 0
        }
    }

    def "a feature contributor declares its input only while the feature is active"() {
        given:
        def properties = [:]
        if (enabled != null) {
            properties[FixtureFeature.ENABLED_PROPERTY] = enabled
        }
        if (destination != null) {
            properties[FixtureFeature.DESTINATION_PROPERTY] = destination
        }
        def event = eventFor(properties, [:], [FeatureContributor])

        when:
        def failure = failureOf(event)

        then:
        headings(failure) == expectedHeadings

        where:
        enabled | destination                       || expectedHeadings
        null    | null                              || []
        "false" | null                              || []
        "true"  | null                              || ["fixture.feature.destination (configuration property)"]
        "true"  | "https://feature.example.invalid" || []
    }

    def "a reader instance applies to a later launch the environment of that launch after a refusal"() {
        given:
        def refusedEvent = eventFor([:], [:], [PresenceContributor])
        def acceptedEvent = eventFor(["presence.value": "supplied"], [:], [PresenceContributor])

        when:
        def refused = failureOf(refusedEvent)
        def accepted = failureOf(acceptedEvent)

        then:
        verifyAll {
            headings(refused) == ["presence.value (configuration property)"]
            accepted == null
        }
    }

    def "a reader instance refuses a later launch that lacks what an earlier accepted launch supplied"() {
        given:
        def acceptedEvent = eventFor(["presence.value": "supplied"], [:], [PresenceContributor])
        def refusedEvent = eventFor([:], [:], [PresenceContributor])

        when:
        def accepted = failureOf(acceptedEvent)
        def refused = failureOf(refusedEvent)

        then:
        verifyAll {
            accepted == null
            headings(refused) == ["presence.value (configuration property)"]
        }
    }

    private ApplicationContextInitializedEvent eventFor(Map<String, Object> properties, Map<String, String> variables,
            List<Class<?>> contributors) {
        def jars = contributors.withIndex().collect { type, index ->
            FactoryJars.contributing(directory, contexts.size() + "-" + index + "-" + type.simpleName + ".jar", type)
        }
        def context = new GenericApplicationContext()
        context.environment = new FixtureEnvironment(properties, variables)
        context.classLoader = FactoryJars.loaderOver(jars)
        contexts << context
        new ApplicationContextInitializedEvent(new SpringApplication(), [] as String[], context)
    }

    private FailureAnalyzedException failureOf(ApplicationContextInitializedEvent event) {
        try {
            reader.onApplicationEvent(event)
            null
        } catch (FailureAnalyzedException failure) {
            failure
        }
    }

    private static List<String> headings(Throwable failure) {
        failure == null ? [] : failure.message.readLines().findAll { line ->
            line ==~ /\S.* \((configuration property|environment variable)\)/
        }
    }
}
