package org.libprunus.core.plugin.buildlogic

import java.util.regex.Pattern
import spock.lang.Specification

class JavaBuildLogicProfileParityIntegrationSpec extends Specification {

    private static final String BUILD_LOGIC_SOURCE = "build-logic/src/main/java/org/libprunus/buildlogic/JavaBuildLogic.java"
    private static final List<String> PLUGIN_SOURCES = [
            "libprunus-core-plugin/src/main/java/org/libprunus/core/plugin/buildlogic/JavaBuildLogic.java",
            "libprunus-core-plugin/src/main/java/org/libprunus/core/plugin/buildlogic/JavaBuildExtension.java"
    ]

    def "shared build profile fragment occurs equally often in the repository build logic and the published plugin"() {
        given:
        def buildLogicSource = normalized([BUILD_LOGIC_SOURCE])
        def pluginSource = normalized(PLUGIN_SOURCES)

        when:
        def buildLogicCount = occurrences(buildLogicSource, fragment)
        def pluginCount = occurrences(pluginSource, fragment)

        then:
        buildLogicCount > 0
        pluginCount == buildLogicCount

        where:
        fragment << [
                literal('List.of("-parameters", "-Xlint:all,-serial,-processing,-classfile,-this-escape", "-Werror");'),
                literal('options.addBooleanOption("Xdoclint:all,-missing", true);'),
                literal('List.of(TestLogEvent.PASSED, TestLogEvent.SKIPPED, TestLogEvent.FAILED);'),
                literal('testLogging.setExceptionFormat(TestExceptionFormat.FULL);'),
                literal('test.useJUnitPlatform();'),
                literal('MAX_PARALLEL_FORKS_PROPERTY = "prunus.test.maxParallelForks";'),
                literal('Math.max(1, Runtime.getRuntime().availableProcessors() / 2)'),
                literal('new CoverageRuleSpec("INSTRUCTION", '),
                literal('new CoverageRuleSpec("LINE", '),
                literal('new CoverageRuleSpec("BRANCH", '),
                literal('limit.setValue("COVEREDRATIO");'),
                literal('javaExtension.target("src/**/*.java"); javaExtension.targetExclude("**/build/generated/**/*.java");'
                        + ' javaExtension.palantirJavaFormat(); javaExtension.removeUnusedImports(); javaExtension.importOrder();'
                        + ' javaExtension.trimTrailingWhitespace(); javaExtension.endWithNewline();'),
                literal('groovyExtension.target("src/**/*.groovy"); groovyExtension.targetExclude("**/build/generated/**/*.groovy");'
                        + ' groovyExtension.importOrder(); groovyExtension.removeSemicolons(); groovyExtension.trimTrailingWhitespace();'
                        + ' groovyExtension.leadingTabsToSpaces(4); groovyExtension.endWithNewline();'),
                literal('kotlinGradleExtension.target("**/*.gradle.kts"); kotlinGradleExtension.targetExclude("**/build/**");'
                        + ' kotlinGradleExtension.trimTrailingWhitespace(); kotlinGradleExtension.endWithNewline();'),
                literal('errorProne.error("NullAway"); errorProne.option("NullAway:OnlyNullMarked", "true");'
                        + ' errorProne.option("NullAway:JSpecifyMode", "true");'),
                literal('errorProne.error("RequireExplicitNullMarking");'),
                literal('pitest.getOutputFormats().set(List.of("XML", "HTML")); pitest.getFailWhenNoMutations().set(false);'
                        + ' pitest.getJvmArgs().add("--add-opens=java.base/java.lang=ALL-UNNAMED");'),
                '\\b(?:DEFAULT_)?JAVA_VERSION = 25;',
                '\\b(?:DEFAULT_)?COVERAGE_THRESHOLD = 0\\.9;',
                '\\b(?:DEFAULT_)?MUTATION_THRESHOLD = 70;'
        ]
    }

    private static String literal(String fragment) {
        Pattern.quote(fragment)
    }

    private static int occurrences(String source, String fragment) {
        def matcher = Pattern.compile(fragment).matcher(source)
        int count = 0
        while (matcher.find()) {
            count++
        }
        count
    }

    private static String normalized(List<String> repositoryPaths) {
        def root = repositoryRoot()
        repositoryPaths.collect { new File(root, it).getText("UTF-8") }
                .join("\n")
                .replaceAll(/\s+/, " ")
    }

    private static File repositoryRoot() {
        File current = new File(System.getProperty("user.dir")).canonicalFile
        while (current != null && !new File(current, "settings.gradle.kts").exists()) {
            current = current.parentFile
        }
        assert current != null: "repo root (settings.gradle.kts) not found from user.dir"
        current
    }
}
