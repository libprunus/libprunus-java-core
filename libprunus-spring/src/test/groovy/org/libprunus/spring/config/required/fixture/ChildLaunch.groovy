package org.libprunus.spring.config.required.fixture

import jakarta.validation.Validation
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import org.gradle.api.Project
import org.gradle.testkit.runner.GradleRunner
import org.hibernate.validator.HibernateValidator
import org.springframework.security.core.Authentication

final class ChildLaunch {
    private static final List<Class<?>> EXCLUDED_CLASSES = [
            GradleRunner, Project, Authentication, Validation, HibernateValidator
    ]

    final int exitCode
    final String output

    private ChildLaunch(int exitCode, String output) {
        this.exitCode = exitCode
        this.output = output
    }

    static ChildLaunch run(Path directory, List<Path> contributingJars, Map<String, String> processVariables,
            List<String> jvmOptions, List<String> arguments) {
        def java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        def classpath = (contributingJars*.toString() + filteredClasspath()).join(File.pathSeparator)
        def output = Files.createTempFile(directory, "launch-", ".txt")
        def builder = new ProcessBuilder([java] + jvmOptions + ["-cp", classpath, StartupApplication.name] + arguments)
                .redirectErrorStream(true)
                .redirectOutput(output.toFile())
        builder.environment().clear()
        builder.environment().putAll(processVariables)
        def process = builder.start()
        try {
            assert process.waitFor(RequiredSettingsWait.BUDGET.toMillis(), TimeUnit.MILLISECONDS):
                    "child application did not finish within the wait budget: " + Files.readString(output)
            new ChildLaunch(process.exitValue(), Files.readString(output))
        } finally {
            if (process.alive) {
                process.destroyForcibly().waitFor(RequiredSettingsWait.BUDGET.toMillis(), TimeUnit.MILLISECONDS)
            }
        }
    }

    private static List<String> filteredClasspath() {
        def excluded = EXCLUDED_CLASSES.collect { type -> codeSource(type) } as Set<Path>
        System.getProperty("java.class.path").split(File.pathSeparator).findAll { entry ->
            !excluded.contains(Path.of(entry).toAbsolutePath().normalize())
        }
    }

    private static Path codeSource(Class<?> type) {
        Path.of(type.protectionDomain.codeSource.location.toURI()).toAbsolutePath().normalize()
    }
}
