package org.libprunus.core.plugin.aot.fixture

import groovy.json.JsonSlurper
import java.util.jar.JarFile
import org.gradle.testkit.runner.GradleRunner
import org.libprunus.core.plugin.buildlogic.JavaBuildLogic

final class SiblingClasspathProbe {

    static final String BUILD_SCRIPT = '''
import groovy.json.JsonOutput
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.artifacts.component.ProjectComponentIdentifier
import org.gradle.api.attributes.LibraryElements

project(':provider') {
    dependencies {
        runtimeOnly project(':consumer')
    }
}

project(':consumer') {
    def consumerPath = path
    def runtime = configurations.runtimeClasspath.incoming
    def siblingArtifacts = { String elements ->
        runtime.artifactView {
            componentFilter { it instanceof ProjectComponentIdentifier && it.projectPath != consumerPath }
            attributes.attribute(LibraryElements.LIBRARY_ELEMENTS_ATTRIBUTE, objects.named(LibraryElements, elements))
        }.files
    }
    def classes = siblingArtifacts(LibraryElements.CLASSES)
    def resources = siblingArtifacts(LibraryElements.RESOURCES)
    def modules = runtime.artifactView {
        componentFilter { it instanceof ModuleComponentIdentifier }
    }.files
    def inventoryFile = layout.buildDirectory.file('sibling-classpath.json')

    tasks.register('probeSiblingClasspath') {
        inputs.files(classes, resources, modules)
        outputs.file(inventoryFile)
        doLast {
            def inventory = [classes: classes.singleFile.path, resources: resources.files*.path, modules: modules.files*.path]
            inventoryFile.get().asFile.setText(JsonOutput.toJson(inventory), 'UTF-8')
        }
    }
}
'''

    static void writeRepository(File projectDir) {
        OfflineFixtureRepo.writeJSpecify(projectDir, GradleRunner.create().withPluginClasspath().pluginClasspath)
    }

    static GradleRunner runner(File projectDir, List<String> arguments) {
        GradleRunner.create()
                .withProjectDir(projectDir)
                .withTestKitDir(testKitDirectory(projectDir))
                .withPluginClasspath()
                .withArguments(['--offline'] + arguments)
    }

    static Map inventory(File projectDir) {
        new JsonSlurper().parse(new File(projectDir, 'consumer/build/sibling-classpath.json'))
    }

    static List<String> expectedModuleJars() {
        def versions = new Properties()
        JavaBuildLogic.getResourceAsStream('/libprunus-tool-versions.properties').withCloseable { versions.load(it) }
        ["jspecify-${versions.getProperty('jspecify')}.jar".toString(), "libprunus-core-${IntegrationTestRepo.CORE_VERSION}.jar".toString()].sort()
    }

    static byte[] readEntry(JarFile archive, String path) {
        def entry = archive.getJarEntry(path)
        assert entry != null
        archive.getInputStream(entry).withCloseable { it.bytes }
    }

    static File testKitDirectory(File projectDir) {
        new File(projectDir, 'test-kit')
    }
}
