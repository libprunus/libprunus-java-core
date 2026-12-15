package org.libprunus.core.plugin.aot.task

import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants
import spock.lang.Specification
import spock.lang.TempDir

class RuntimeClasspathInputSelectorSpec extends Specification {

    private static final String BINDING_CLASS = "org.example.Binding"
    private static final String BINDING_CLASS_PATH = BINDING_CLASS.replace('.', '/') + ".class"
    private static final String SPI_MARKER_PATH =
            PrunusPluginConstants.SPI_SERVICES_DIR + "/" + PrunusPluginConstants.ABSTRACT_LOG_CONFIG_FQCN

    @TempDir
    File tempDir

    def "selectWhitelistCacheInputs rejects null classpath set"() {
        when:
        RuntimeClasspathInputSelector.selectWhitelistCacheInputs(null)

        then:
        def ex = thrown(NullPointerException)
        ex.message == "runtimeClasspathEntries"
    }

    def "selectWhitelistCacheInputs skips non-existent entries while still selecting valid sibling entries"() {
        given:
        def missing = new File(tempDir, "ghost-dir")
        def baseline = new File(tempDir, "baseline-with-whitelist")
        def whitelistFile = new File(baseline, PrunusPluginConstants.WHITELIST_RESOURCE_PATH)
        whitelistFile.parentFile.mkdirs()
        whitelistFile.text = "sample.Type\n"

        when:
        def inputs = RuntimeClasspathInputSelector.selectWhitelistCacheInputs(
                [missing, baseline] as Set)

        then:
        inputs == [normalize(baseline)]
    }

    def "selectWhitelistCacheInputs keeps directories with whitelist and excludes directories without whitelist"() {
        given:
        def dirWithWhitelist = new File(tempDir, "dir-with-whitelist")
        def whitelistFile = new File(dirWithWhitelist, PrunusPluginConstants.WHITELIST_RESOURCE_PATH)
        whitelistFile.parentFile.mkdirs()
        whitelistFile.text = "sample.Type\n"

        def dirWithoutWhitelist = new File(tempDir, "dir-without-whitelist")
        dirWithoutWhitelist.mkdirs()

        when:
        def inputs = RuntimeClasspathInputSelector.selectWhitelistCacheInputs(
                [dirWithWhitelist, dirWithoutWhitelist] as Set)

        then:
        inputs == [normalize(dirWithWhitelist)]
    }

    def "selectWhitelistCacheInputs keeps every jar file regardless of contents"() {
        given:
        def jarWithWhitelist = createJar("a-with-whitelist.jar", [
                (PrunusPluginConstants.WHITELIST_RESOURCE_PATH): "sample.Type\n"
        ])
        def jarWithoutWhitelist = createJar("b-without-whitelist.jar", [
                "META-INF/services/example": "sample.Provider\n"
        ])

        when:
        def inputs = RuntimeClasspathInputSelector.selectWhitelistCacheInputs(
                [jarWithWhitelist, jarWithoutWhitelist] as Set)

        then:
        inputs == [normalize(jarWithWhitelist), normalize(jarWithoutWhitelist)]
    }

    def "selectWhitelistCacheInputs ignores plain regular files while still selecting valid sibling entries"() {
        given:
        def plainFile = new File(tempDir, "README.txt")
        plainFile.text = "not a jar"
        def baseline = new File(tempDir, "baseline-with-whitelist")
        def whitelistFile = new File(baseline, PrunusPluginConstants.WHITELIST_RESOURCE_PATH)
        whitelistFile.parentFile.mkdirs()
        whitelistFile.text = "sample.Type\n"

        when:
        def inputs = RuntimeClasspathInputSelector.selectWhitelistCacheInputs(
                [plainFile, baseline] as Set)

        then:
        inputs == [normalize(baseline)]
    }

    def "selectWhitelistCacheInputs ignores files with uppercase .JAR extension while still selecting lowercase .jar siblings"() {
        given:
        def uppercaseJar = new File(tempDir, "foo.JAR")
        uppercaseJar.bytes = new byte[0]
        def lowercaseJar = createJar("foo.jar", [:])

        when:
        def inputs = RuntimeClasspathInputSelector.selectWhitelistCacheInputs(
                [uppercaseJar, lowercaseJar] as Set)

        then:
        inputs == [normalize(lowercaseJar)]
    }

    def "selectWhitelistCacheInputs includes unreadable jar without opening it"() {
        given:
        def unreadableJar = new File(tempDir, "broken-generate.jar")
        unreadableJar.bytes = [] as byte[]

        when:
        def inputs = RuntimeClasspathInputSelector.selectWhitelistCacheInputs([unreadableJar] as Set)

        then:
        inputs == [normalize(unreadableJar)]
    }

    def "selectWhitelistCacheInputs returns inputs as normalized absolute File objects sorted by absolute path ascending"() {
        given:
        def dirZ = new File(tempDir, "z-dir")
        def whitelistZ = new File(dirZ, PrunusPluginConstants.WHITELIST_RESOURCE_PATH)
        whitelistZ.parentFile.mkdirs()
        whitelistZ.text = "sample.Type\n"

        def dirA = new File(tempDir, "a-dir")
        def whitelistA = new File(dirA, PrunusPluginConstants.WHITELIST_RESOURCE_PATH)
        whitelistA.parentFile.mkdirs()
        whitelistA.text = "sample.Type\n"

        def jarM = createJar("m.jar", [:])

        when:
        def inputs = RuntimeClasspathInputSelector.selectWhitelistCacheInputs(
                [dirZ, jarM, dirA] as Set)

        then:
        inputs == [normalize(dirA), normalize(jarM), normalize(dirZ)]
    }

    def "selectWhitelistCacheInputs normalizes input File path lexically removing dot-segments"() {
        given:
        def dirWithWhitelist = new File(tempDir, "dir-with-whitelist")
        def whitelistFile = new File(dirWithWhitelist, PrunusPluginConstants.WHITELIST_RESOURCE_PATH)
        whitelistFile.parentFile.mkdirs()
        whitelistFile.text = "sample.Type\n"
        def sibling = new File(tempDir, "sibling")
        sibling.mkdirs()

        def messyInput = new File(tempDir, "./sibling/../dir-with-whitelist")

        when:
        def inputs = RuntimeClasspathInputSelector.selectWhitelistCacheInputs([messyInput] as Set)

        then:
        inputs == [normalize(dirWithWhitelist)]
        !inputs[0].absolutePath.contains("/./")
        !inputs[0].absolutePath.contains("/../")
    }

    def "selectResolveCacheInputs rejects null arguments"() {
        when:
        RuntimeClasspathInputSelector.selectResolveCacheInputs(classpathEntries, selectedBindingClass)

        then:
        def ex = thrown(NullPointerException)
        ex.message == expectedMessage

        where:
        classpathEntries       | selectedBindingClass | expectedMessage
        null                   | BINDING_CLASS        | "runtimeClasspathEntries"
        Collections.emptySet() | null                 | "selectedBindingClass"
    }

    def "selectResolveCacheInputs skips non-existent entries while still selecting valid sibling entries"() {
        given:
        def missing = new File(tempDir, "ghost-resolve-dir")
        def baseline = new File(tempDir, "baseline-with-binding")
        def bindingFile = new File(baseline, BINDING_CLASS_PATH)
        bindingFile.parentFile.mkdirs()
        bindingFile.bytes = new byte[0]

        when:
        def inputs = RuntimeClasspathInputSelector.selectResolveCacheInputs(
                [missing, baseline] as Set,
                BINDING_CLASS)

        then:
        inputs == [normalize(baseline)]
    }

    def "selectResolveCacheInputs keeps directory when at least one of binding class file or SPI marker exists"() {
        given:
        def dir = new File(tempDir, dirName)
        dir.mkdirs()
        def marker = new File(dir, markerPath)
        marker.parentFile.mkdirs()
        marker.text = "present"

        when:
        def inputs = RuntimeClasspathInputSelector.selectResolveCacheInputs([dir] as Set, BINDING_CLASS)

        then:
        inputs == [normalize(dir)]

        where:
        dirName                 | markerPath
        "dir-with-binding-only" | BINDING_CLASS_PATH
        "dir-with-spi-only"     | SPI_MARKER_PATH
    }

    def "selectResolveCacheInputs keeps directory carrying both binding class file and SPI marker as a single entry"() {
        given:
        def dir = new File(tempDir, "dir-with-all-markers")
        def bindingFile = new File(dir, BINDING_CLASS_PATH)
        bindingFile.parentFile.mkdirs()
        bindingFile.bytes = new byte[0]
        def spiFile = new File(dir, SPI_MARKER_PATH)
        spiFile.parentFile.mkdirs()
        spiFile.text = "sample.Provider\n"

        when:
        def inputs = RuntimeClasspathInputSelector.selectResolveCacheInputs([dir] as Set, BINDING_CLASS)

        then:
        inputs == [normalize(dir)]
    }

    def "selectResolveCacheInputs excludes directory that has none of the resolve markers while still selecting valid sibling entries"() {
        given:
        def emptyDir = new File(tempDir, "no-markers")
        emptyDir.mkdirs()
        def baseline = new File(tempDir, "baseline-with-binding")
        def bindingFile = new File(baseline, BINDING_CLASS_PATH)
        bindingFile.parentFile.mkdirs()
        bindingFile.bytes = new byte[0]

        when:
        def inputs = RuntimeClasspathInputSelector.selectResolveCacheInputs(
                [emptyDir, baseline] as Set,
                BINDING_CLASS)

        then:
        inputs == [normalize(baseline)]
    }

    def "selectResolveCacheInputs keeps every jar regardless of contents (cache-input fingerprint does not open jars)"() {
        given:
        def jarWithBinding = createJar("a-with-binding.jar", [(BINDING_CLASS_PATH): ""])
        def jarUnrelated = createJar("b-unrelated.jar", ["sample/Other.class": ""])

        when:
        def inputs = RuntimeClasspathInputSelector.selectResolveCacheInputs(
                [jarWithBinding, jarUnrelated] as Set,
                BINDING_CLASS)

        then:
        inputs == [normalize(jarWithBinding), normalize(jarUnrelated)]
    }

    def "selectResolveCacheInputs includes unreadable jar without opening it"() {
        given:
        def unreadableJar = new File(tempDir, "broken-resolve.jar")
        unreadableJar.bytes = [] as byte[]

        when:
        def inputs = RuntimeClasspathInputSelector.selectResolveCacheInputs(
                [unreadableJar] as Set,
                BINDING_CLASS)

        then:
        inputs == [normalize(unreadableJar)]
    }

    def "selectResolveCacheInputs ignores plain regular files while still selecting valid sibling entries"() {
        given:
        def plainFile = new File(tempDir, "README-resolve.txt")
        plainFile.text = "not a jar"
        def baseline = new File(tempDir, "baseline-with-binding")
        def bindingFile = new File(baseline, BINDING_CLASS_PATH)
        bindingFile.parentFile.mkdirs()
        bindingFile.bytes = new byte[0]

        when:
        def inputs = RuntimeClasspathInputSelector.selectResolveCacheInputs(
                [plainFile, baseline] as Set,
                BINDING_CLASS)

        then:
        inputs == [normalize(baseline)]
    }

    def "selectResolveCacheInputs returns inputs as normalized absolute File objects sorted by absolute path ascending"() {
        given:
        def dirZ = new File(tempDir, "z-resolve-dir")
        def bindingZ = new File(dirZ, BINDING_CLASS_PATH)
        bindingZ.parentFile.mkdirs()
        bindingZ.bytes = new byte[0]

        def dirA = new File(tempDir, "a-resolve-dir")
        def spiA = new File(dirA, SPI_MARKER_PATH)
        spiA.parentFile.mkdirs()
        spiA.text = "sample.Provider\n"

        def jarM = createJar("m-resolve.jar", [(BINDING_CLASS_PATH): ""])

        when:
        def inputs = RuntimeClasspathInputSelector.selectResolveCacheInputs(
                [dirZ, jarM, dirA] as Set,
                BINDING_CLASS)

        then:
        inputs == [normalize(dirA), normalize(jarM), normalize(dirZ)]
    }

    private static File normalize(File file) {
        file.toPath().normalize().toAbsolutePath().toFile()
    }

    private File createJar(String name, Map<String, String> entries) {
        def jar = new File(tempDir, name)
        new JarOutputStream(new FileOutputStream(jar)).withCloseable { jarOutputStream ->
            entries.each { path, content ->
                jarOutputStream.putNextEntry(new JarEntry(path))
                if (content != null && !content.isEmpty()) {
                    jarOutputStream.write(content.getBytes("UTF-8"))
                }
                jarOutputStream.closeEntry()
            }
        }
        jar
    }
}
