package org.libprunus.core.plugin.aot.fixture

import org.libprunus.core.plugin.fixture.SampleDependencyVersions

/** Build-local Maven repository with the fixed-version libprunus-core artifact the TestKit specs resolve. */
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

    static String repositoryBlock(int indentation) {
        """\
exclusiveContent {
    forRepository {
        maven {
            url '${escapedPath()}'
            metadataSources { artifact() }
        }
    }
    filter { includeGroup('org.libprunus') }
}
""".indent(indentation).stripTrailing()
    }

    private static String escapedPath() {
        dir().absolutePath.replace('\\', '\\\\').replace("'", "\\'")
    }

    private IntegrationTestRepo() {
    }
}
