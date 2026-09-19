package org.libprunus.core.plugin.testutil

/**
 * The build-local Maven repository holding the fixed-version libprunus-core artifact the plugin's TestKit specs
 * resolve. The version comes from the generated test resource and the location from the repo layout, so no runner
 * (e.g. PIT's forked coverage minion) depends on an injected system property.
 */
final class IntegrationTestRepo {

    static final String CORE_VERSION = SampleDependencyVersions.LIBPRUNUS_CORE

    private static File dir() {
        File current = new File(System.getProperty('user.dir')).canonicalFile
        while (current != null && !new File(current, 'settings.gradle.kts').exists()) {
            current = current.parentFile
        }
        assert current != null : 'repo root (settings.gradle.kts) not found from user.dir'
        new File(current, 'libprunus-core-plugin/build/integration-test-repo')
    }

    static String escapedPath() {
        dir().absolutePath.replace('\\', '\\\\').replace("'", "\\'")
    }

    private IntegrationTestRepo() {
    }
}
