package org.libprunus.core.plugin.aot

import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.libprunus.core.plugin.testutil.IntegrationTestRepo
import spock.lang.Specification
import spock.lang.TempDir

class RegistryAwareIncrementalResolverIntegrationSpec extends Specification {

    @TempDir
    File testProjectDir

    def "editing the registry reweaves every routed class, not only the registry itself"() {
        given:
        writeProject()
        writeRegistry('Service')
        build('classes')
        int wovenBefore = weavingMarkers('sample/SampleService.class')
        assert wovenBefore > 0

        when: "only the registry changes, narrowing the route so SampleService no longer matches"
        writeRegistry('NoSuchSuffixHere')
        def result = build('classes')

        then:
        result.task(':byteBuddy').outcome == TaskOutcome.SUCCESS
        weavingMarkers('sample/SampleService.class') == 0
    }

    def "editing an unrelated class leaves the routed classes untouched"() {
        given:
        writeProject()
        writeRegistry('Service')
        build('classes')
        def routed = classFile('sample/SampleService.class')
        long stampBefore = routed.lastModified()

        when: "a class the registry does not route to changes, and the registry itself does not"
        new File(testProjectDir, 'src/main/java/sample/Bystander.java').text = '''
package sample;

public class Bystander {
    public String value() {
        return "edited";
    }
}
'''
        def result = build('classes')

        then:
        result.task(':byteBuddy').outcome == TaskOutcome.SUCCESS
        new String(classFile('sample/Bystander.class').bytes, 'ISO-8859-1').contains('edited')
        weavingMarkers('sample/SampleService.class') > 0
        routed.lastModified() == stampBefore
    }

    def "the replaced resolver survives the configuration cache"() {
        given:
        writeProject()
        writeRegistry('Service')
        build('classes', '--configuration-cache')

        when:
        writeRegistry('NoSuchSuffixHere')
        def result = build('classes', '--configuration-cache')

        then:
        result.output.contains('Reusing configuration cache')
        result.task(':byteBuddy').outcome == TaskOutcome.SUCCESS
        weavingMarkers('sample/SampleService.class') == 0
    }

    private BuildResult build(String... arguments) {
        GradleRunner.create()
                .withProjectDir(testProjectDir)
                .withPluginClasspath()
                .withArguments(arguments)
                .build()
    }

    private File classFile(String relativePath) {
        new File(testProjectDir, "build/classes/java/main/${relativePath}")
    }

    private int weavingMarkers(String relativePath) {
        new String(classFile(relativePath).bytes, 'ISO-8859-1').count('libprunus')
    }

    private void writeRegistry(String routedSuffix) {
        new File(testProjectDir, 'src/main/java/sample/AppRegistry.java').text = """
package sample;

import org.libprunus.core.log.annotation.LogRegistry;
import org.libprunus.core.log.annotation.MethodLoggingProfile;

@LogRegistry
@MethodLoggingProfile(includePackages = {"sample"}, includeClassSuffixes = {"${routedSuffix}"})
public final class AppRegistry {

    private AppRegistry() {}
}
"""
    }

    private void writeProject() {
        def escapedRepo = IntegrationTestRepo.escapedPath()
        def coreVersion = IntegrationTestRepo.CORE_VERSION
        new File(testProjectDir, 'settings.gradle').text = "rootProject.name = 'incremental-weaving'\n"
        new File(testProjectDir, 'build.gradle').text = """
plugins {
    id 'org.libprunus.libprunus-core-plugin'
}

prunus {
    aot {
        enabled = true
        logRegistryClass = 'sample.AppRegistry'
    }
}

repositories {
    maven { url '${escapedRepo}'; metadataSources { artifact() } }
    mavenCentral()
}

tasks.withType(JavaCompile).configureEach {
    options.errorprone.disable('RequireExplicitNullMarking')
}

dependencies {
    implementation 'org.libprunus:libprunus-core:${coreVersion}'
}
"""
        def sourceDir = new File(testProjectDir, 'src/main/java/sample')
        sourceDir.mkdirs()
        new File(sourceDir, 'SampleService.java').text = '''
package sample;

public class SampleService {
    public String work(String input) {
        return input.trim();
    }
}
'''
        new File(sourceDir, 'Bystander.java').text = '''
package sample;

public class Bystander {
    public String value() {
        return "initial";
    }
}
'''
    }
}
