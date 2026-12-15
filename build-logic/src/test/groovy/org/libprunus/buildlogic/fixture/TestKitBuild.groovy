package org.libprunus.buildlogic.fixture

import groovy.transform.PackageScope
import java.nio.file.Files
import java.nio.file.Path
import org.gradle.testkit.runner.GradleRunner

@PackageScope
final class TestKitBuild {
    static final String BUILD_LOGIC_COMPILER_SETUP = '''
        configurations.api.exclude(group: 'org.jspecify', module: 'jspecify')
        tasks.withType(GroovyCompile).configureEach { options.annotationProcessorPath = files() }
    '''.stripIndent()

    static GradleRunner runner(Path directory, Path testKitDirectory, String... arguments) {
        GradleRunner.create()
            .withProjectDir(directory.toFile())
            .withTestKitDir(testKitDirectory.toFile())
            .withPluginClasspath()
            .withArguments(['--console=plain', '--max-workers=4'] + arguments.toList())
    }

    static String settings(String name) {
        """
            rootProject.name = '$name'
            dependencyResolutionManagement {
                repositories { mavenCentral() }
            }
        """.stripIndent()
    }

    static void recordTaskEvents(Path directory) {
        def script = 'observe-tasks.gradle'
        TestKitBuild.getResourceAsStream(script).withCloseable {
            Files.copy(it, directory.resolve(script))
        }
        directory.resolve('build.gradle').toFile().append("\napply from: '${script}'\n", 'UTF-8')
    }

    static Map<String, List<Long>> taskTimes(Path directory) {
        Files.readAllLines(directory.resolve('task-events.txt')).collectEntries { line ->
            def (task, started, finished) = line.split(' ')
            [(task): [started.toLong(), finished.toLong()]]
        }
    }

    static String versionCatalog() {
        TestKitBuild.getResource('/libs.versions.toml').getText('UTF-8')
    }
}
