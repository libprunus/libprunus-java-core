package org.libprunus.core.plugin.aot.fixture

import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.AOT_PROVIDER_BINDING_CLASS_PROPERTY
import static org.libprunus.core.plugin.aot.configuration.PrunusPluginConstants.SPRING_BOOT_PLUGIN_ID
import static org.libprunus.core.plugin.aot.fixture.OfflineFixtureRepo.PLUGIN_ID

import java.nio.file.Files
import org.gradle.testkit.runner.GradleRunner
import org.libprunus.core.plugin.aot.binding.BindingIdGenerator

final class ApplicationBindingFixture {

    static final String EXPLICIT_BINDING = 'sample.ExplicitBinding'
    private static final String PROJECT_NAME = 'application-binding'
    private static final String GROUP = 'sample'
    private static final String VERSION = '1.0'
    private static final String ARCHIVE_NAME = 'application.jar'

    private final File projectDir

    ApplicationBindingFixture(File projectDir) {
        this.projectDir = projectDir
        write('settings.gradle', "rootProject.name = '${PROJECT_NAME}'\n")
        write('build.gradle', """
plugins {
    id '${PLUGIN_ID}'
    id '${SPRING_BOOT_PLUGIN_ID}'
}

group = '${GROUP}'
version = '${VERSION}'

repositories {
${IntegrationTestRepo.repositoryBlock(4)}
${OfflineFixtureRepo.repositoryBlock(4)}
}

sourceSets { explicitBinding }
configurations.explicitBindingImplementation.extendsFrom(configurations.implementation)

dependencies {
    implementation 'org.libprunus:libprunus-core:${IntegrationTestRepo.CORE_VERSION}'
    runtimeOnly files(sourceSets.explicitBinding.output.classesDirs)
}

prunus.javaBuild.pitestCheckEnabled = false
prunus.aot {
    enabled = true
    mode = org.libprunus.core.plugin.aot.AotMode.APPLICATION
    logRegistryClass = 'sample.Registry'
}

configurations.errorprone.dependencies.clear()
tasks.withType(JavaCompile).configureEach { options.errorprone.enabled = false }
spotless.enforceCheck = false

tasks.named('bootJar', Jar) {
    archiveFileName.set('${ARCHIVE_NAME}')
    destinationDirectory.set(layout.buildDirectory.dir('libs'))
    into('BOOT-INF/classes') {
        from(sourceSets.main.output, sourceSets.explicitBinding.output.classesDirs)
    }
}
""")
        write('src/main/java/sample/Registry.java', '''package sample;

import org.libprunus.core.log.annotation.LogRegistry;

@LogRegistry
public final class Registry {}
''')
        write('src/explicitBinding/java/sample/ExplicitBinding.java', '''package sample;

import org.libprunus.core.log.annotation.MaxMessageLength;
import org.libprunus.core.log.runtime.AbstractLogConfig;

public final class ExplicitBinding extends AbstractLogConfig {
    @Override
    public int getMaxMessageLength() {
        return MaxMessageLength.DEFAULT_VALUE;
    }

    @Override
    public boolean isWhitelisted(Class<?> type) {
        return false;
    }
}
''')
    }

    File archive() {
        new File(projectDir, "build/libs/${ARCHIVE_NAME}")
    }

    String bindingId() {
        new BindingIdGenerator().generate(GROUP, PROJECT_NAME, VERSION, ':', 'main')
    }

    GradleRunner runner(String override) {
        List<String> arguments = ['check', '-x', 'test', '-x', 'jacocoTestCoverageVerification',
            '--offline', '--console=plain', '--no-configuration-cache', '--no-build-cache']
        if (override) {
            arguments.add("-P${AOT_PROVIDER_BINDING_CLASS_PROPERTY}=${override}".toString())
        }
        def build = GradleRunner.create()
                .withProjectDir(projectDir)
                .withPluginClasspath()
                .withDebug(true)
                .withArguments(arguments)
        OfflineFixtureRepo.writeJSpecify(projectDir, build.pluginClasspath)
        def bootPlugin = new File(projectDir, 'boot-plugin')
        [FakeSpringBootPlugin.name.replace('.', '/') + '.class', "META-INF/gradle-plugins/${SPRING_BOOT_PLUGIN_ID}.properties"].each { path ->
            def target = new File(bootPlugin, path)
            target.parentFile.mkdirs()
            FakeSpringBootPlugin.getResourceAsStream('/' + path).withCloseable { Files.copy(it, target.toPath()) }
        }
        build.withPluginClasspath(build.pluginClasspath + [bootPlugin])
    }

    private void write(String path, String contents) {
        def target = new File(projectDir, path)
        target.parentFile.mkdirs()
        target.setText(contents, 'UTF-8')
    }
}
