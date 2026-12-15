package org.libprunus.core.plugin.aot.task

import java.io.UncheckedIOException
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import org.gradle.testfixtures.ProjectBuilder
import spock.lang.Specification
import spock.lang.TempDir

class LogConfigProviderScannerSpec extends Specification {

    @TempDir
    File tempDir

    static final String SPI_NAME = "org.libprunus.core.log.runtime.AbstractLogConfig"
    static final String SPI_PATH = "META-INF/services/$SPI_NAME"
    static final String CLASS_NAME = "org.libprunus.aot.generated.abc.LogConfigBindingImpl"
    static final String CLASS_PATH = "org/libprunus/aot/generated/abc/LogConfigBindingImpl.class"

    ResolveLogConfigProviderConflictTask task

    def setup() {
        def project = ProjectBuilder.builder().withProjectDir(tempDir).build()
        task = project.tasks.register("resolve", ResolveLogConfigProviderConflictTask,
                project.providers.provider { CLASS_NAME }).get()
    }

    def cleanup() {
        task?.archiveOwner?.get()?.close()
    }

    def "scan throws NullPointerException identifying the classpathEntries parameter when classpathEntries is null"() {
        given:
        def request = new LogConfigProviderScanner.ScanRequest(SPI_NAME, CLASS_NAME)

        when:
        LogConfigProviderScanner.scan(task, null, request)

        then:
        def ex = thrown(NullPointerException)
        ex.message == "classpathEntries"
    }

    def "scan throws NullPointerException identifying the request parameter when request is null"() {
        given:
        def classpath = [tempDir] as Set

        when:
        LogConfigProviderScanner.scan(task, classpath, null)

        then:
        def ex = thrown(NullPointerException)
        ex.message == "request"
    }

    def "scan collects provider and class sources in one pass without cross-contamination between facets"() {
        given:
        def providerOnlyDir = new File(tempDir, "provider-only-dir")
        def spiFile = new File(new File(new File(providerOnlyDir, "META-INF"), "services"), SPI_NAME)
        spiFile.parentFile.mkdirs()
        spiFile.text = "com.example.DirProvider"

        def classOnlyJar = createJar("class-only.jar", [CLASS_PATH])
        def classpath = [providerOnlyDir, classOnlyJar] as LinkedHashSet

        when:
        def result = LogConfigProviderScanner.scan(
                task,
                classpath,
                new LogConfigProviderScanner.ScanRequest(SPI_NAME, CLASS_NAME))

        then:
        result.providerSources() == [providerOnlyDir.absolutePath]
        result.classSources() == [classOnlyJar.absolutePath]
        !result.providerSources().contains(classOnlyJar.absolutePath)
        !result.classSources().contains(providerOnlyDir.absolutePath)
    }

    def "scan returns provider source list in deterministic portable-path order regardless of insertion order"() {
        given:
        def dirB = new File(tempDir, "b-entry")
        def dirA = new File(tempDir, "a-entry")
        [dirB, dirA].each { dir ->
            def spiFile = new File(new File(new File(dir, "META-INF"), "services"), SPI_NAME)
            spiFile.parentFile.mkdirs()
            spiFile.text = "com.example.Provider"
        }
        def classpathEntries = [dirB, dirA] as LinkedHashSet

        when:
        def result = LogConfigProviderScanner.scan(
                task,
                classpathEntries,
                new LogConfigProviderScanner.ScanRequest(SPI_NAME, null))

        then:
        result.providerSources() == [dirA.absolutePath, dirB.absolutePath]
    }

    def "scan handles equivalent jar path aliases in one pass"() {
        given:
        def jar = createJar("aliased-entry.jar", [SPI_PATH])
        def alias = new File(tempDir, "./aliased-entry.jar")
        def classpathEntries = [jar, alias] as LinkedHashSet

        when:
        def result = LogConfigProviderScanner.scan(
                task,
                classpathEntries,
                new LogConfigProviderScanner.ScanRequest(SPI_NAME, null)).providerSources()

        then:
        result.size() == 2
        result.contains(jar.absolutePath)
        result.contains(alias.absolutePath)
    }

    def "scan skips non-existent entries across both provider and class facets"() {
        given:
        def missing = new File(tempDir, "missing.jar")

        when:
        def result = LogConfigProviderScanner.scan(
                task,
                [missing] as Set,
                new LogConfigProviderScanner.ScanRequest(SPI_NAME, CLASS_NAME))

        then:
        result.providerSources().isEmpty()
        result.classSources().isEmpty()
    }

    def "scan ignores classpath entries that are neither directories nor jar files"() {
        given:
        def stray = new File(tempDir, "stray.txt")
        stray.text = "noise"
        def validDir = new File(tempDir, "valid-dir")
        def spiFile = new File(new File(new File(validDir, "META-INF"), "services"), SPI_NAME)
        spiFile.parentFile.mkdirs()
        spiFile.text = "com.example.Provider"

        when:
        def strayOnly = LogConfigProviderScanner.scan(
                task,
                [stray] as Set,
                new LogConfigProviderScanner.ScanRequest(SPI_NAME, CLASS_NAME))
        def mixed = LogConfigProviderScanner.scan(
                task,
                [stray, validDir] as LinkedHashSet,
                new LogConfigProviderScanner.ScanRequest(SPI_NAME, null))

        then:
        strayOnly.providerSources().isEmpty()
        strayOnly.classSources().isEmpty()
        mixed.providerSources() == [validDir.absolutePath]
        mixed.classSources().isEmpty()
    }

    def "scan throws SecurityException when directory entry SPI service name contains directory traversal sequences"() {
        given:
        def entryRoot = new File(tempDir, "scan-traversal")
        entryRoot.mkdirs()
        def maliciousSpiName = "../../../etc/passwd"

        when:
        LogConfigProviderScanner.scan(
                task,
                [entryRoot] as Set,
                new LogConfigProviderScanner.ScanRequest(maliciousSpiName, null))

        then:
        def ex = thrown(SecurityException)
        ex.message.contains("Directory traversal detected in path:")
        ex.message.contains("META-INF/services/" + maliciousSpiName)
    }

    def "scan reports no provider source when directory entry resource path resolves to a directory rather than a regular file"() {
        given:
        def entryRoot = new File(tempDir, "resource-as-dir")
        def resourceAsDir = new File(new File(new File(entryRoot, "META-INF"), "services"), SPI_NAME)
        resourceAsDir.mkdirs()

        when:
        def result = LogConfigProviderScanner.scan(
                task,
                [entryRoot] as Set,
                new LogConfigProviderScanner.ScanRequest(SPI_NAME, null))

        then:
        result.providerSources().isEmpty()
    }

    def "scan aborts and produces no partial results when any jar in classpath fails to open"() {
        given:
        def validDir = new File(tempDir, "valid-entry-before-broken")
        def spiFile = new File(new File(new File(validDir, "META-INF"), "services"), SPI_NAME)
        spiFile.parentFile.mkdirs()
        spiFile.text = "com.example.Provider"
        def brokenJar = new File(tempDir, "broken-mixed.jar")
        brokenJar.bytes = [] as byte[]

        when:
        LogConfigProviderScanner.scan(
                task,
                [validDir, brokenJar] as LinkedHashSet,
                new LogConfigProviderScanner.ScanRequest(SPI_NAME, null))

        then:
        thrown(UncheckedIOException)

        and:
        def baseline = LogConfigProviderScanner.scan(
                task,
                [validDir] as Set,
                new LogConfigProviderScanner.ScanRequest(SPI_NAME, null))
        baseline.providerSources() == [validDir.absolutePath]
    }

    def "scan includes jar path in IOException context when jar content is invalid"() {
        given:
        def jar = new File(tempDir, "broken.jar")
        jar.bytes = [] as byte[]

        when:
        LogConfigProviderScanner.scan(
                task,
                [jar] as Set,
                new LogConfigProviderScanner.ScanRequest(SPI_NAME, null))

        then:
        def ex = thrown(UncheckedIOException)
        ex.message.contains("Failed to scan JAR file for SPI/metadata")
        ex.message.contains(jar.absolutePath)
    }

    def "scan refuses the whole dependency when an entry name is ambiguous or unconfined"() {
        given:
        def jar = createJar("dependency.jar", [SPI_PATH, entry])

        when:
        LogConfigProviderScanner.scan(task, [jar] as Set, new LogConfigProviderScanner.ScanRequest(SPI_NAME, null))

        then:
        thrown(UncheckedIOException)

        where:
        entry << ["/" + SPI_PATH, "\\" + SPI_PATH, "META-INF/services/../services/" + SPI_NAME]
    }

    def "replacing a dependency at the same path with unchanged size and modification time changes its matches"() {
        given:
        def jar = createJar("dependency.jar", [SPI_PATH])
        def request = new LogConfigProviderScanner.ScanRequest(SPI_NAME, CLASS_NAME)
        assert LogConfigProviderScanner.scan(task, [jar] as Set, request).providerSources() == [jar.absolutePath]
        def modified = jar.lastModified()
        def length = jar.length()
        rewriteJar(jar, [SPI_PATH.replace('services', 'excluded')])
        assert jar.setLastModified(modified)
        assert jar.length() == length

        when:
        def result = LogConfigProviderScanner.scan(task, [jar] as Set, request)

        then:
        result.matchingEntries() == 0
        result.providerSources().empty
        result.classSources().empty
    }

    def "scanning the original dependency again after a failed registration accepts its repaired contents"() {
        given:
        def jar = new File(tempDir, "dependency.jar")
        jar.bytes = [] as byte[]
        def request = new LogConfigProviderScanner.ScanRequest(SPI_NAME, CLASS_NAME)
        try {
            LogConfigProviderScanner.scan(task, [jar] as Set, request)
            throw new AssertionError("Invalid archive was accepted")
        } catch (UncheckedIOException expected) {
            assert expected.cause instanceof IOException
        }
        rewriteJar(jar, [SPI_PATH, CLASS_PATH])

        when:
        def result = LogConfigProviderScanner.scan(task, [jar] as Set, request)

        then:
        result.matchingEntries() == 1
        result.providerSources() == [jar.absolutePath]
        result.classSources() == [jar.absolutePath]
    }

    private File createJar(String name, List<String> entries) {
        def jar = new File(tempDir, name)
        new JarOutputStream(new FileOutputStream(jar)).withCloseable { jarOutputStream ->
            entries.each { entry ->
                jarOutputStream.putNextEntry(new JarEntry(entry))
                jarOutputStream.closeEntry()
            }
        }
        jar
    }

    private void rewriteJar(File jar, List<String> entries) {
        new JarOutputStream(new FileOutputStream(jar)).withCloseable { jarOutputStream ->
            entries.each { entry ->
                jarOutputStream.putNextEntry(new JarEntry(entry))
                jarOutputStream.closeEntry()
            }
        }
    }
}
