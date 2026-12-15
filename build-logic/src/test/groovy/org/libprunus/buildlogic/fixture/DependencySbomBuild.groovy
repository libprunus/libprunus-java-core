package org.libprunus.buildlogic.fixture

import java.nio.file.Files
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.gradle.testkit.runner.GradleRunner

final class DependencySbomBuild {
    static final String SBOM_TASK = 'cyclonedxDirectBom'
    static final String RESOLVABLE_MODULE = 'resolvable-module'
    static final String MISSING_MODULE = 'missing-module'

    private static final String PROJECT = 'subject'
    private static final String REPOSITORY = 'local-repo'
    private static final String GROUP = 'fixture'
    private static final String VERSION = '1.0'

    private final Path directory
    private final Path testKitDirectory

    DependencySbomBuild(Path directory, Path testKitDirectory) {
        this.directory = directory
        this.testKitDirectory = testKitDirectory
        write('settings.gradle', """
            rootProject.name = 'sbom-fixture'
            dependencyResolutionManagement {
                repositories { maven { url = uri('$REPOSITORY') } }
            }
            include '$PROJECT', 'libprunus-bom'
        """)
        write('gradle/libs.versions.toml', TestKitBuild.versionCatalog())
        write('libprunus-bom/build.gradle', "plugins { id 'java-platform' }\n")
        write("$PROJECT/build.gradle", """
            plugins { id 'org.libprunus.build-logic' }
            ${TestKitBuild.BUILD_LOGIC_COMPILER_SETUP}
            dependencies { runtimeOnly '$GROUP:$RESOLVABLE_MODULE:$VERSION' }
        """)
        publish(RESOLVABLE_MODULE)
    }

    void requireMissingRuntimeComponent() {
        path("$PROJECT/build.gradle").toFile().append(
            "\ndependencies { runtimeOnly '$GROUP:$MISSING_MODULE:$VERSION' }\n", 'UTF-8')
    }

    GradleRunner runner() {
        TestKitBuild.runner(directory, testKitDirectory, ":$PROJECT:$SBOM_TASK")
    }

    static String taskPath() {
        ":$PROJECT:$SBOM_TASK"
    }

    Path sbom() {
        path("$PROJECT/build/reports/sbom/bom.json")
    }

    private Path path(String relative) {
        directory.resolve(relative)
    }

    private void publish(String module) {
        def versionDirectory = path("$REPOSITORY/$GROUP/$module/$VERSION")
        Files.createDirectories(versionDirectory)
        Files.writeString(versionDirectory.resolve("$module-${VERSION}.pom"), """
            <project xmlns="http://maven.apache.org/POM/4.0.0">
                <modelVersion>4.0.0</modelVersion>
                <groupId>$GROUP</groupId>
                <artifactId>$module</artifactId>
                <version>$VERSION</version>
            </project>
        """.stripIndent())
        new ZipOutputStream(Files.newOutputStream(versionDirectory.resolve("$module-${VERSION}.jar"))).withCloseable { jar ->
            jar.putNextEntry(new ZipEntry('fixture/marker.txt'))
            jar.write('marker'.bytes)
            jar.closeEntry()
        }
    }

    private void write(String relative, String content) {
        def file = path(relative)
        Files.createDirectories(file.parent)
        Files.writeString(file, content.stripIndent())
    }
}
