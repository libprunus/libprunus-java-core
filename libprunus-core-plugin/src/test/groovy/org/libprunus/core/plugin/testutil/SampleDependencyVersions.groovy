package org.libprunus.core.plugin.testutil

// Mirrors what downstream builds resolve: versions come from the root version catalog via a generated
// test resource, not a system property, because PIT's forked coverage minion does not inherit it.
final class SampleDependencyVersions {

    private static final Properties VERSIONS = load()

    static final String SLF4J = required('slf4j')
    static final String LOGBACK = required('logback')
    static final String LIBPRUNUS_CORE = required('libprunus-core')

    private static Properties load() {
        def stream = SampleDependencyVersions.getResourceAsStream('/libprunus-sample-dependency-versions.properties')
        assert stream != null : 'libprunus-sample-dependency-versions.properties is missing from the test classpath'
        def versions = new Properties()
        stream.withCloseable { versions.load(it) }
        versions
    }

    private static String required(String key) {
        def version = VERSIONS.getProperty(key)
        assert version != null : "libprunus-sample-dependency-versions.properties has no version '${key}'"
        version
    }

    private SampleDependencyVersions() {
    }
}
