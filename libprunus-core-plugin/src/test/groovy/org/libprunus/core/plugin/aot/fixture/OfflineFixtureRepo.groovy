package org.libprunus.core.plugin.aot.fixture

import groovy.io.FileType
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream

final class OfflineFixtureRepo {

    static final String PLUGIN_ID = 'org.libprunus.libprunus-core-plugin'
    static final String PUBLICATION_VERSION = '0.5.0-fixture'
    private static final String REPOSITORY_NAME = 'plugin-repo'

    static String repositoryBlock(int indentation) {
        """\
maven {
    url = rootProject.layout.projectDirectory.dir('${REPOSITORY_NAME}').asFile
    metadataSources { artifact() }
}
""".indent(indentation).stripTrailing()
    }

    static File writeJSpecify(File projectDir, List<File> pluginClasspath) {
        File repository = new File(projectDir, REPOSITORY_NAME)
        File jspecify = pluginClasspath.find { it.name.startsWith('jspecify-') && it.name.endsWith('.jar') }
        String version = jspecify.name - 'jspecify-' - '.jar'
        File directory = new File(repository, "org/jspecify/jspecify/${version}")
        Files.createDirectories(directory.toPath())
        Files.copy(jspecify.toPath(), new File(directory, jspecify.name).toPath(), StandardCopyOption.REPLACE_EXISTING)
        repository
    }

    static void publishPlugin(File projectDir, List<File> pluginClasspath) {
        File repository = writeJSpecify(projectDir, pluginClasspath)
        String group = 'org.libprunus'
        String artifact = 'libprunus-core-plugin'
        def runtimeArtifacts = pluginClasspath.findAll { it.isFile() }.withIndex().collect { file, index ->
            String name = "fixture-runtime-${index}"
            File versionDir = moduleDirectory(repository, group, name)
            Files.copy(file.toPath(), new File(versionDir, "${name}-${PUBLICATION_VERSION}.jar").toPath())
            "<dependency><groupId>${group}</groupId><artifactId>${name}</artifactId><version>${PUBLICATION_VERSION}</version></dependency>"
        }
        File pluginPom = writePom(repository, [group: group, artifact: artifact, dependencies: runtimeArtifacts.join('\n')])
        def pluginJar = new File(pluginPom.parentFile, "${artifact}-${PUBLICATION_VERSION}.jar")
        new JarOutputStream(pluginJar.newOutputStream()).withCloseable { jar ->
            pluginClasspath.findAll { it.isDirectory() }.each { directory ->
                directory.eachFileRecurse(FileType.FILES) { file ->
                    jar.putNextEntry(new JarEntry(directory.toPath().relativize(file.toPath()).toString().replace(File.separatorChar, '/' as char)))
                    Files.copy(file.toPath(), jar)
                    jar.closeEntry()
                }
            }
        }
        writePom(repository, [
            group: PLUGIN_ID,
            artifact: "${PLUGIN_ID}.gradle.plugin",
            packaging: 'pom',
            dependencies: "<dependency><groupId>${group}</groupId><artifactId>${artifact}</artifactId><version>${PUBLICATION_VERSION}</version></dependency>"
        ])
        File settings = new File(projectDir, 'settings.gradle')
        settings.text = """
pluginManagement {
    repositories {
        maven {
            url = uri('${REPOSITORY_NAME}')
            metadataSources {
                mavenPom()
                artifact()
            }
        }
    }
}
""" + settings.text
    }

    private static File writePom(File repository, Map publication) {
        File directory = moduleDirectory(repository, publication.group, publication.artifact)
        File pom = new File(directory, "${publication.artifact}-${PUBLICATION_VERSION}.pom")
        pom.text = """
<project>
    <modelVersion>4.0.0</modelVersion>
    <groupId>${publication.group}</groupId>
    <artifactId>${publication.artifact}</artifactId>
    <version>${PUBLICATION_VERSION}</version>
    <packaging>${publication.packaging ?: 'jar'}</packaging>
    <dependencies>${publication.dependencies}</dependencies>
</project>
"""
        pom
    }

    private static File moduleDirectory(File repository, String group, String artifact) {
        def directory = new File(repository, "${group.replace('.', '/')}/${artifact}/${PUBLICATION_VERSION}")
        Files.createDirectories(directory.toPath())
        directory
    }

    private OfflineFixtureRepo() {
    }
}
