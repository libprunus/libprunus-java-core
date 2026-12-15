package org.libprunus.core.log.runtime

import org.libprunus.core.log.runtime.fixture.RecoverToStringFallbackInnerFailureProbe
import org.libprunus.core.log.runtime.fixture.StringBuilderWithContextFallbackThrowableSelectionProbe
import org.libprunus.core.log.runtime.fixture.StringBuilderWithContextToStringOutOfMemorySelectionProbe
import spock.lang.IgnoreIf
import spock.lang.Specification

class StringBuilderWithContextFallbackThrowableSelectionIntegrationSpec extends Specification {

    private static final int MAX_VERIFIED_JAVA_MAJOR = 25

    def "separate JVM verifies toString fallback throwable selection semantics"() {
        given:
        def javaBin = new File(System.getProperty("java.home"), "bin/java").absolutePath
        def classpath = System.getProperty("java.class.path")
        def process = new ProcessBuilder(
                        javaBin, "-cp", classpath, StringBuilderWithContextFallbackThrowableSelectionProbe.name)
                .redirectErrorStream(true)
                .start()

        when:
        def stdout = process.inputStream.getText("UTF-8")
        def exitCode = process.waitFor()

        then:
        exitCode == 0
        stdout.contains("FALLBACK_THROWABLE_SELECTION_OK")
        !stdout.contains("FALLBACK_THROWABLE_SELECTION_FAILED")
    }

    def "separate JVM under real heap exhaustion verifies toString-failure OOM is selected as primary over the original non-Error throwable"() {
        given:
        def javaBin = new File(System.getProperty("java.home"), "bin/java").absolutePath
        def classpath = System.getProperty("java.class.path")
        def process = new ProcessBuilder(
                        javaBin,
                        "-Xmx32m",
                        "-cp",
                        classpath,
                        StringBuilderWithContextToStringOutOfMemorySelectionProbe.name)
                .redirectErrorStream(true)
                .start()

        when:
        def stdout = process.inputStream.getText("UTF-8")
        def exitCode = process.waitFor()

        then:
        exitCode == 0
        stdout.contains("TO_STRING_OUT_OF_MEMORY_SELECTION_OK")
        !stdout.contains("TO_STRING_OUT_OF_MEMORY_SELECTION_FAILED")
    }

    @IgnoreIf({ runtimeJavaMajor() > MAX_VERIFIED_JAVA_MAJOR })
    def "recoverToStringFallback propagates OutOfMemoryError when the builder count is oversized"() {
        when:
        def (exitCode, stdout) = runProbe(
                RecoverToStringFallbackInnerFailureProbe,
                ["--add-opens", "java.base/java.lang=ALL-UNNAMED"],
                "inner-non-stack-overflow-error")

        then: "the corrupted toString raises OOM and that exact Error type propagates back out of recoverToStringFallback"
        exitCode == 0
        stdout.contains("INNER_NON_STACK_OVERFLOW_ERROR_OK")
        stdout.contains("ERROR_TYPE=java.lang.OutOfMemoryError")
        !stdout.contains("INNER_NON_STACK_OVERFLOW_ERROR_FAILED")
    }

    @IgnoreIf({ runtimeJavaMajor() > MAX_VERIFIED_JAVA_MAJOR })
    def "a negative builder count logs IllegalArgumentException and raises ArrayIndexOutOfBoundsException during recovery"() {
        when:
        def (exitCode, stdout) = runProbe(
                RecoverToStringFallbackInnerFailureProbe,
                ["--add-opens", "java.base/java.lang=ALL-UNNAMED"],
                "inner-non-error-throwable")

        then: "the probe observes both the logged failure and the index exception"
        exitCode == 0
        stdout.contains("INNER_NON_ERROR_THROWABLE_OK")
        stdout.contains("INNER_CATCH_BRANCH_RAN=true")
        stdout.contains("RELEASE_INDEX_FAILURE_OBSERVED=true")
        stdout.contains("libprunus logging failure at probe")
        stdout.contains("java.lang.IllegalArgumentException")
        !stdout.contains("INNER_NON_ERROR_THROWABLE_FAILED")
    }

    private static int runtimeJavaMajor() {
        String spec = System.getProperty("java.specification.version")
        return spec.startsWith("1.") ? Integer.parseInt(spec.substring(2)) : Integer.parseInt(spec)
    }

    private static List runProbe(Class<?> probeClass, List<String> jvmArgs, String... probeArgs) {
        def javaBin = new File(System.getProperty("java.home"), "bin/java").absolutePath
        def classpath = System.getProperty("java.class.path")
        def command = [javaBin] + jvmArgs + ["-cp", classpath, probeClass.name] + (probeArgs as List)
        def process = new ProcessBuilder(command)
                .redirectErrorStream(true)
                .start()
        def stdout = process.inputStream.getText("UTF-8")
        int exitCode = process.waitFor()
        return [exitCode, stdout]
    }
}
