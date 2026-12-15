package org.libprunus.spring.config.required

import java.nio.file.Files
import java.nio.file.Path
import org.libprunus.spring.config.required.fixture.AlphaContributor
import org.libprunus.spring.config.required.fixture.BetaContributor
import org.libprunus.spring.config.required.fixture.ChildLaunch
import org.libprunus.spring.config.required.fixture.FactoryJars
import org.libprunus.spring.config.required.fixture.FeatureContributor
import org.libprunus.spring.config.required.fixture.FixtureFeature
import org.libprunus.spring.config.required.fixture.SourceContributor
import org.libprunus.spring.config.required.fixture.StartupApplication
import spock.lang.Specification
import spock.lang.TempDir

class RequiredSettingsStartupIntegrationSpec extends Specification {

    private static final String REPORT_HEADER = "APPLICATION FAILED TO START"
    private static final String MISSING_REPORT_TITLE = "Missing required settings"
    private static final String RESTART_ACTION = "Supply the listed settings and restart the application."
    private static final String DEBUG_REPORTER_ARGUMENT =
            "--logging.level.org.springframework.boot.diagnostics.LoggingFailureAnalysisReporter=DEBUG"
    private static final String DEBUG_REPORTER_MESSAGE = "Application failed to start due to an exception"
    private static final String QUIET_BANNER_ARGUMENT = "--spring.main.banner-mode=off"

    @TempDir
    Path directory

    def "two independent jars with a profile file and the process variables start without security or validation on the class path"() {
        given:
        Files.writeString(directory.resolve("application-staging.properties"),
                "alpha.endpoint=https://alpha.example.invalid\nbeta.destination=https://beta.example.invalid\n")
        def jars = contributingJars([AlphaContributor, BetaContributor])

        when:
        def launch = startChild(jars, [ALPHA_SIGNING_KEY: "alpha-key", BETA_REGION: "beta-region"], [],
                ["--spring.profiles.active=staging", "--spring.config.additional-location=file:${directory}/".toString()])

        then:
        verifyAll {
            launch.exitCode == 0
            launch.output.contains("${StartupApplication.RUNNER_MARKER} security=false validation=false")
            !launch.output.contains(REPORT_HEADER)
            !launch.output.contains(MISSING_REPORT_TITLE)
        }
    }

    def "an application with no contributing jar starts"() {
        when:
        def launch = startChild([], [:], [], [])

        then:
        verifyAll {
            launch.exitCode == 0
            launch.output.contains(StartupApplication.RUNNER_MARKER)
            !launch.output.contains(REPORT_HEADER)
        }
    }

    def "an inactive feature with absent inputs starts and its consumer keeps the default"() {
        given:
        def jars = contributingJars([FeatureContributor])

        when:
        def launch = startChild(jars, [:], [], [])

        then:
        verifyAll {
            launch.exitCode == 0
            launch.output.contains("${StartupApplication.CONSUMER_MARKER} destination=${FixtureFeature.DEFAULT_DESTINATION}")
            launch.output.contains(StartupApplication.RUNNER_MARKER)
            !launch.output.contains(REPORT_HEADER)
        }
    }

    def "a selected feature with its input absent fails naming only that input before any consumer or runner"() {
        given:
        def jars = contributingJars([FeatureContributor])

        when:
        def launch = startChild(jars, [:], [], ["--${FixtureFeature.ENABLED_PROPERTY}=true".toString()])

        then:
        verifyAll {
            launch.exitCode != 0
            headings(launch.output) == ["fixture.feature.destination (configuration property)"]
            !launch.output.contains(StartupApplication.CONSUMER_MARKER)
            !launch.output.contains(StartupApplication.RUNNER_MARKER)
        }
    }

    def "an environment-only name given through a file, a JVM property or a command-line argument does not satisfy it"() {
        given:
        Files.writeString(directory.resolve("application.properties"), configurationLines.join("\n") + "\n")
        def jars = contributingJars([SourceContributor])

        when:
        def launch = startChild(jars, [:], jvmOptions,
                ["--relaxed.endpoint=https://endpoint.example.invalid",
                 "--spring.config.additional-location=file:${directory}/".toString()] + arguments)

        then:
        verifyAll {
            launch.exitCode != 0
            headings(launch.output) == ["SOURCE_ONLY_KEY (environment variable)"]
            !launch.output.contains(StartupApplication.RUNNER_MARKER)
        }

        where:
        configurationLines          | jvmOptions                   | arguments
        ["SOURCE_ONLY_KEY=value"]   | []                           | []
        []                          | ["-DSOURCE_ONLY_KEY=value"]  | []
        []                          | []                           | ["--SOURCE_ONLY_KEY=value"]
    }

    def "the declared process variable and the relaxed spelling of a property satisfy their declarations"() {
        given:
        def jars = contributingJars([SourceContributor])

        when:
        def launch = startChild(jars, [(SourceContributor.VARIABLE_NAME): "key-value",
                                   (SourceContributor.RELAXED_VARIABLE_NAME): "https://endpoint.example.invalid"], [], [])

        then:
        verifyAll {
            launch.exitCode == 0
            launch.output.contains(StartupApplication.RUNNER_MARKER)
            !launch.output.contains(MISSING_REPORT_TITLE)
        }
    }

    def "every omission across two jars and an inactive feature reaches one report whatever the jar order"() {
        given:
        def jars = contributingJars(order + [FeatureContributor])

        when:
        def launch = startChild(jars, [:], [], ["--alpha.endpoint=https://alpha.example.invalid"])

        then:
        verifyAll {
            launch.exitCode != 0
            report(launch.output) == """\
Missing required settings

ALPHA_SIGNING_KEY (environment variable)
  Purpose: Signs alpha deliveries.
  How to fill: Inject ALPHA_SIGNING_KEY into the application process.

BETA_REGION (environment variable)
  Purpose: Authorizes beta deliveries.
  How to fill: Inject BETA_REGION into the application process.

beta.destination (configuration property)
  Purpose: Destination for beta deliveries.
  How to fill: Set beta.destination to the beta destination."""
            action(launch.output) == RESTART_ACTION
            launch.output.count(REPORT_HEADER) == 1
            !launch.output.contains(StartupApplication.CONSUMER_MARKER)
            !launch.output.contains(StartupApplication.RUNNER_MARKER)
        }

        where:
        order                               | _
        [AlphaContributor, BetaContributor] | _
        [BetaContributor, AlphaContributor] | _
    }

    def "a supplied secret is absent from the output of a failed start even with the reporter's debug rendering"() {
        given:
        def sentinel = "sentinel-5b83a0f1"
        def jars = contributingJars([AlphaContributor, BetaContributor])

        when:
        def launch = startChild(jars, [ALPHA_SIGNING_KEY: sentinel], [],
                ["--alpha.endpoint=${sentinel}".toString(), DEBUG_REPORTER_ARGUMENT])

        then:
        verifyAll {
            launch.exitCode != 0
            launch.output.contains(DEBUG_REPORTER_MESSAGE)
            launch.output.contains("BETA_REGION (environment variable)")
            launch.output.contains("Purpose: Authorizes beta deliveries.")
            launch.output.contains("How to fill: Inject BETA_REGION into the application process.")
            !launch.output.contains(sentinel)
        }
    }

    def "two launches over the same contributor jars each read their own environment"() {
        given:
        def jars = contributingJars([AlphaContributor])

        when:
        def accepted = startChild(jars, [ALPHA_SIGNING_KEY: "alpha-key"], [], ["--alpha.endpoint=https://alpha.example.invalid"])
        def refused = startChild(jars, [:], [], ["--alpha.endpoint=https://alpha.example.invalid"])

        then:
        verifyAll {
            accepted.exitCode == 0
            accepted.output.contains(StartupApplication.RUNNER_MARKER)
            !accepted.output.contains(MISSING_REPORT_TITLE)
            refused.exitCode != 0
            headings(refused.output) == ["ALPHA_SIGNING_KEY (environment variable)"]
            !refused.output.contains(StartupApplication.RUNNER_MARKER)
        }
    }

    private List<Path> contributingJars(List<Class<?>> contributors) {
        contributors.collect { type -> FactoryJars.contributing(directory, type.simpleName + ".jar", type) }
    }

    private ChildLaunch startChild(List<Path> jars, Map<String, String> variables, List<String> jvmOptions, List<String> arguments) {
        ChildLaunch.run(directory, jars, variables, jvmOptions, arguments + [QUIET_BANNER_ARGUMENT])
    }

    private static String report(String output) {
        def start = output.indexOf("Description:") + "Description:".length()
        def end = output.indexOf("Action:")
        output.substring(start, end).replace("\r\n", "\n").strip()
    }

    private static String action(String output) {
        def start = output.indexOf("Action:") + "Action:".length()
        output.substring(start).readLines().find { line -> !line.isBlank() }.strip()
    }

    private static List<String> headings(String output) {
        report(output).readLines().findAll { line ->
            line ==~ /\S.* \((configuration property|environment variable)\)/
        }
    }
}
