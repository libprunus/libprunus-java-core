package org.libprunus.core.plugin.aot.log.contract

import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner
import org.libprunus.core.plugin.aot.fixture.IntegrationTestRepo
import org.libprunus.core.plugin.fixture.SampleDependencyVersions

final class ContractProjectHarness {

    private static final String DEFAULT_LOG_REGISTRY_CLASS = 'contract.LogContextRegistry'
    private static final String DEFAULT_LOGBACK_XML = '''<?xml version="1.0" encoding="UTF-8"?>
<configuration>
    <appender name="STDOUT" class="ch.qos.logback.core.ConsoleAppender">
        <encoder>
            <pattern>%-5level %logger{0} - %msg%n</pattern>
        </encoder>
    </appender>
    <root level="INFO">
        <appender-ref ref="STDOUT" />
    </root>
</configuration>
'''
    private static final List<String> DEFAULT_FIXTURE_RESOURCE_DIRS = [
            '/contract/fixtures',
            '/contract/fixtures-three-level-inheritance',
    ]
    private static final List<String> DEFAULT_DATA_TRANSFER_CLASS_NAMES = [
            'contract.AccessAndAnnotationMatrixDto',
            'contract.AccessAndAnnotationMatrixRecordDto',
            'contract.ClassSensitiveAccessAndAnnotationMatrixDto',
            'contract.ClassDoNotLogAccessAndAnnotationMatrixDto',
            'contract.ClassDoLogAccessAndAnnotationMatrixDto',
            'contract.ClassSensitiveAccessAndAnnotationMatrixRecordDto',
            'contract.ClassDoNotLogAccessAndAnnotationMatrixRecordDto',
            'contract.ClassDoLogAccessAndAnnotationMatrixRecordDto',
            'contract.ExtendedAccessAndAnnotationMatrixDto',
            'contract.ExtendedClassSensitiveAccessAndAnnotationMatrixDto',
            'contract.ExtendedClassDoNotLogAccessAndAnnotationMatrixDto',
            'contract.ExtendedClassDoLogAccessAndAnnotationMatrixDto',
            'contract.ThreeLevelChildPlainFromParentPlainGrandparentPlainSubject',
            'contract.ThreeLevelChildPlainFromParentPlainGrandparentSensitiveSubject',
            'contract.ThreeLevelChildPlainFromParentPlainGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildPlainFromParentPlainGrandparentDoLogSubject',
            'contract.ThreeLevelChildPlainFromParentSensitiveGrandparentPlainSubject',
            'contract.ThreeLevelChildPlainFromParentSensitiveGrandparentSensitiveSubject',
            'contract.ThreeLevelChildPlainFromParentSensitiveGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildPlainFromParentSensitiveGrandparentDoLogSubject',
            'contract.ThreeLevelChildPlainFromParentDoNotLogGrandparentPlainSubject',
            'contract.ThreeLevelChildPlainFromParentDoNotLogGrandparentSensitiveSubject',
            'contract.ThreeLevelChildPlainFromParentDoNotLogGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildPlainFromParentDoNotLogGrandparentDoLogSubject',
            'contract.ThreeLevelChildPlainFromParentDoLogGrandparentPlainSubject',
            'contract.ThreeLevelChildPlainFromParentDoLogGrandparentSensitiveSubject',
            'contract.ThreeLevelChildPlainFromParentDoLogGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildPlainFromParentDoLogGrandparentDoLogSubject',
            'contract.ThreeLevelChildSensitiveFromParentPlainGrandparentPlainSubject',
            'contract.ThreeLevelChildSensitiveFromParentPlainGrandparentSensitiveSubject',
            'contract.ThreeLevelChildSensitiveFromParentPlainGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildSensitiveFromParentPlainGrandparentDoLogSubject',
            'contract.ThreeLevelChildSensitiveFromParentSensitiveGrandparentPlainSubject',
            'contract.ThreeLevelChildSensitiveFromParentSensitiveGrandparentSensitiveSubject',
            'contract.ThreeLevelChildSensitiveFromParentSensitiveGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildSensitiveFromParentSensitiveGrandparentDoLogSubject',
            'contract.ThreeLevelChildSensitiveFromParentDoNotLogGrandparentPlainSubject',
            'contract.ThreeLevelChildSensitiveFromParentDoNotLogGrandparentSensitiveSubject',
            'contract.ThreeLevelChildSensitiveFromParentDoNotLogGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildSensitiveFromParentDoNotLogGrandparentDoLogSubject',
            'contract.ThreeLevelChildSensitiveFromParentDoLogGrandparentPlainSubject',
            'contract.ThreeLevelChildSensitiveFromParentDoLogGrandparentSensitiveSubject',
            'contract.ThreeLevelChildSensitiveFromParentDoLogGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildSensitiveFromParentDoLogGrandparentDoLogSubject',
            'contract.ThreeLevelChildDoNotLogFromParentPlainGrandparentPlainSubject',
            'contract.ThreeLevelChildDoNotLogFromParentPlainGrandparentSensitiveSubject',
            'contract.ThreeLevelChildDoNotLogFromParentPlainGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildDoNotLogFromParentPlainGrandparentDoLogSubject',
            'contract.ThreeLevelChildDoNotLogFromParentSensitiveGrandparentPlainSubject',
            'contract.ThreeLevelChildDoNotLogFromParentSensitiveGrandparentSensitiveSubject',
            'contract.ThreeLevelChildDoNotLogFromParentSensitiveGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildDoNotLogFromParentSensitiveGrandparentDoLogSubject',
            'contract.ThreeLevelChildDoNotLogFromParentDoNotLogGrandparentPlainSubject',
            'contract.ThreeLevelChildDoNotLogFromParentDoNotLogGrandparentSensitiveSubject',
            'contract.ThreeLevelChildDoNotLogFromParentDoNotLogGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildDoNotLogFromParentDoNotLogGrandparentDoLogSubject',
            'contract.ThreeLevelChildDoNotLogFromParentDoLogGrandparentPlainSubject',
            'contract.ThreeLevelChildDoNotLogFromParentDoLogGrandparentSensitiveSubject',
            'contract.ThreeLevelChildDoNotLogFromParentDoLogGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildDoNotLogFromParentDoLogGrandparentDoLogSubject',
            'contract.ThreeLevelChildDoLogFromParentPlainGrandparentPlainSubject',
            'contract.ThreeLevelChildDoLogFromParentPlainGrandparentSensitiveSubject',
            'contract.ThreeLevelChildDoLogFromParentPlainGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildDoLogFromParentPlainGrandparentDoLogSubject',
            'contract.ThreeLevelChildDoLogFromParentSensitiveGrandparentPlainSubject',
            'contract.ThreeLevelChildDoLogFromParentSensitiveGrandparentSensitiveSubject',
            'contract.ThreeLevelChildDoLogFromParentSensitiveGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildDoLogFromParentSensitiveGrandparentDoLogSubject',
            'contract.ThreeLevelChildDoLogFromParentDoNotLogGrandparentPlainSubject',
            'contract.ThreeLevelChildDoLogFromParentDoNotLogGrandparentSensitiveSubject',
            'contract.ThreeLevelChildDoLogFromParentDoNotLogGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildDoLogFromParentDoNotLogGrandparentDoLogSubject',
            'contract.ThreeLevelChildDoLogFromParentDoLogGrandparentPlainSubject',
            'contract.ThreeLevelChildDoLogFromParentDoLogGrandparentSensitiveSubject',
            'contract.ThreeLevelChildDoLogFromParentDoLogGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildDoLogFromParentDoLogGrandparentDoLogSubject',
    ]
    private static final List<String> DEFAULT_SERVICE_CLASS_NAMES = [
            'contract.CallsiteAccessMatrixService',
            'contract.ClassSensitiveCallsiteAccessMatrixService',
            'contract.ClassDoNotLogCallsiteAccessMatrixService',
            'contract.ClassDoLogCallsiteAccessMatrixService',
            'contract.ExtendedCallsiteAccessMatrixService',
            'contract.ExtendedClassSensitiveCallsiteAccessMatrixService',
            'contract.ExtendedClassDoNotLogCallsiteAccessMatrixService',
            'contract.ExtendedClassDoLogCallsiteAccessMatrixService',
            'contract.ThreeLevelChildPlainFromParentPlainGrandparentPlainSubject',
            'contract.ThreeLevelChildPlainFromParentPlainGrandparentSensitiveSubject',
            'contract.ThreeLevelChildPlainFromParentPlainGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildPlainFromParentPlainGrandparentDoLogSubject',
            'contract.ThreeLevelChildPlainFromParentSensitiveGrandparentPlainSubject',
            'contract.ThreeLevelChildPlainFromParentSensitiveGrandparentSensitiveSubject',
            'contract.ThreeLevelChildPlainFromParentSensitiveGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildPlainFromParentSensitiveGrandparentDoLogSubject',
            'contract.ThreeLevelChildPlainFromParentDoNotLogGrandparentPlainSubject',
            'contract.ThreeLevelChildPlainFromParentDoNotLogGrandparentSensitiveSubject',
            'contract.ThreeLevelChildPlainFromParentDoNotLogGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildPlainFromParentDoNotLogGrandparentDoLogSubject',
            'contract.ThreeLevelChildPlainFromParentDoLogGrandparentPlainSubject',
            'contract.ThreeLevelChildPlainFromParentDoLogGrandparentSensitiveSubject',
            'contract.ThreeLevelChildPlainFromParentDoLogGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildPlainFromParentDoLogGrandparentDoLogSubject',
            'contract.ThreeLevelChildSensitiveFromParentPlainGrandparentPlainSubject',
            'contract.ThreeLevelChildSensitiveFromParentPlainGrandparentSensitiveSubject',
            'contract.ThreeLevelChildSensitiveFromParentPlainGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildSensitiveFromParentPlainGrandparentDoLogSubject',
            'contract.ThreeLevelChildSensitiveFromParentSensitiveGrandparentPlainSubject',
            'contract.ThreeLevelChildSensitiveFromParentSensitiveGrandparentSensitiveSubject',
            'contract.ThreeLevelChildSensitiveFromParentSensitiveGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildSensitiveFromParentSensitiveGrandparentDoLogSubject',
            'contract.ThreeLevelChildSensitiveFromParentDoNotLogGrandparentPlainSubject',
            'contract.ThreeLevelChildSensitiveFromParentDoNotLogGrandparentSensitiveSubject',
            'contract.ThreeLevelChildSensitiveFromParentDoNotLogGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildSensitiveFromParentDoNotLogGrandparentDoLogSubject',
            'contract.ThreeLevelChildSensitiveFromParentDoLogGrandparentPlainSubject',
            'contract.ThreeLevelChildSensitiveFromParentDoLogGrandparentSensitiveSubject',
            'contract.ThreeLevelChildSensitiveFromParentDoLogGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildSensitiveFromParentDoLogGrandparentDoLogSubject',
            'contract.ThreeLevelChildDoNotLogFromParentPlainGrandparentPlainSubject',
            'contract.ThreeLevelChildDoNotLogFromParentPlainGrandparentSensitiveSubject',
            'contract.ThreeLevelChildDoNotLogFromParentPlainGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildDoNotLogFromParentPlainGrandparentDoLogSubject',
            'contract.ThreeLevelChildDoNotLogFromParentSensitiveGrandparentPlainSubject',
            'contract.ThreeLevelChildDoNotLogFromParentSensitiveGrandparentSensitiveSubject',
            'contract.ThreeLevelChildDoNotLogFromParentSensitiveGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildDoNotLogFromParentSensitiveGrandparentDoLogSubject',
            'contract.ThreeLevelChildDoNotLogFromParentDoNotLogGrandparentPlainSubject',
            'contract.ThreeLevelChildDoNotLogFromParentDoNotLogGrandparentSensitiveSubject',
            'contract.ThreeLevelChildDoNotLogFromParentDoNotLogGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildDoNotLogFromParentDoNotLogGrandparentDoLogSubject',
            'contract.ThreeLevelChildDoNotLogFromParentDoLogGrandparentPlainSubject',
            'contract.ThreeLevelChildDoNotLogFromParentDoLogGrandparentSensitiveSubject',
            'contract.ThreeLevelChildDoNotLogFromParentDoLogGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildDoNotLogFromParentDoLogGrandparentDoLogSubject',
            'contract.ThreeLevelChildDoLogFromParentPlainGrandparentPlainSubject',
            'contract.ThreeLevelChildDoLogFromParentPlainGrandparentSensitiveSubject',
            'contract.ThreeLevelChildDoLogFromParentPlainGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildDoLogFromParentPlainGrandparentDoLogSubject',
            'contract.ThreeLevelChildDoLogFromParentSensitiveGrandparentPlainSubject',
            'contract.ThreeLevelChildDoLogFromParentSensitiveGrandparentSensitiveSubject',
            'contract.ThreeLevelChildDoLogFromParentSensitiveGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildDoLogFromParentSensitiveGrandparentDoLogSubject',
            'contract.ThreeLevelChildDoLogFromParentDoNotLogGrandparentPlainSubject',
            'contract.ThreeLevelChildDoLogFromParentDoNotLogGrandparentSensitiveSubject',
            'contract.ThreeLevelChildDoLogFromParentDoNotLogGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildDoLogFromParentDoNotLogGrandparentDoLogSubject',
            'contract.ThreeLevelChildDoLogFromParentDoLogGrandparentPlainSubject',
            'contract.ThreeLevelChildDoLogFromParentDoLogGrandparentSensitiveSubject',
            'contract.ThreeLevelChildDoLogFromParentDoLogGrandparentDoNotLogSubject',
            'contract.ThreeLevelChildDoLogFromParentDoLogGrandparentDoLogSubject',
    ]

    static void writeBaseProject(File projectDir) {
        writeProject(projectDir, DEFAULT_DATA_TRANSFER_CLASS_NAMES, DEFAULT_SERVICE_CLASS_NAMES,
                DEFAULT_FIXTURE_RESOURCE_DIRS, DEFAULT_LOG_REGISTRY_CLASS,
                DEFAULT_LOGBACK_XML, false)
    }

    static void writeBaseProjectWithFixtures(File projectDir,
                                             List<String> dataTransferClassNames,
                                             List<String> serviceClassNames,
                                             List<String> fixtureResourceDirs) {
        writeProject(projectDir, dataTransferClassNames, serviceClassNames,
                fixtureResourceDirs, DEFAULT_LOG_REGISTRY_CLASS,
                DEFAULT_LOGBACK_XML, false)
    }

    static void writeBaseProjectWithMultiPackageFixtures(File projectDir,
                                                        List<String> dataTransferClassNames,
                                                        List<String> serviceClassNames,
                                                        List<String> fixtureResourceDirs,
                                                        String logRegistryClass) {
        writeProject(projectDir, dataTransferClassNames, serviceClassNames,
                fixtureResourceDirs, logRegistryClass,
                DEFAULT_LOGBACK_XML, true)
    }

    static void writeBaseProjectWithFixturesAndCustomLogback(File projectDir,
                                                            List<String> dataTransferClassNames,
                                                            List<String> serviceClassNames,
                                                            List<String> fixtureResourceDirs,
                                                            String logRegistryClass,
                                                            String logbackXml) {
        writeProject(projectDir, dataTransferClassNames, serviceClassNames,
                fixtureResourceDirs, logRegistryClass,
                logbackXml, false)
    }

    static BuildResult runCapture(File projectDir) {
        GradleRunner.create()
                .withProjectDir(projectDir)
                .withPluginClasspath()
                .withArguments('captureContractResults')
                .build()
    }

    static BuildResult runBuildAndFail(File projectDir) {
        GradleRunner.create()
                .withProjectDir(projectDir)
                .withPluginClasspath()
                .withArguments('captureContractResults', '--stacktrace')
                .buildAndFail()
    }

    private static void writeProject(File projectDir,
                                     List<String> dataTransferClassNames,
                                     List<String> serviceClassNames,
                                     List<String> fixtureResourceDirs,
                                     String logRegistryClass,
                                     String logbackXml,
                                     boolean multiPackage) {
        def version = IntegrationTestRepo.CORE_VERSION

        new File(projectDir, 'settings.gradle').text = """
rootProject.name = 'sample-app'
""".stripIndent()

        new File(projectDir, 'build.gradle').text = renderBuildGradle(
                version, dataTransferClassNames, serviceClassNames, logRegistryClass)

        if (multiPackage) {
            writeMultiPackageFixtures(projectDir, fixtureResourceDirs)
        } else {
            writeSinglePackageFixtures(projectDir, fixtureResourceDirs)
        }

        def resourcesDir = new File(projectDir, 'src/main/resources')
        resourcesDir.mkdirs()
        new File(resourcesDir, 'logback.xml').text = logbackXml
    }

    private static String renderBuildGradle(String version,
                                            List<String> dataTransferClassNames,
                                            List<String> serviceClassNames,
                                            String logRegistryClass) {
        def dataTransferClassNamesLiteral = dataTransferClassNames.collect { "'${it}'" }.join(', ')
        def serviceClassNamesLiteral = serviceClassNames.collect { "'${it}'" }.join(', ')
        """
plugins {
    id 'org.libprunus.libprunus-core-plugin'
}

prunus {
    aot {
        enabled = true
        logRegistryClass = '${logRegistryClass}'
    }
}

repositories {
${IntegrationTestRepo.repositoryBlock(4)}
    mavenCentral()
}

dependencies {
    implementation "org.libprunus:libprunus-core:${version}"
    implementation 'org.slf4j:slf4j-api:${SampleDependencyVersions.SLF4J}'
    runtimeOnly 'ch.qos.logback:logback-classic:${SampleDependencyVersions.LOGBACK}'
}

tasks.withType(JavaCompile).configureEach {
    options.errorprone.disable('RequireExplicitNullMarking')
}

def mainClassesDir = layout.buildDirectory.dir('classes/java/main')
def mainRuntimeClasspath = sourceSets.main.runtimeClasspath
def dataTransferClassNames = [${dataTransferClassNamesLiteral}]
def serviceClassNames = [${serviceClassNamesLiteral}]

tasks.register('captureContractResults') {
    dependsOn tasks.named('classes')
    outputs.dir(layout.buildDirectory.dir('contract-results'))
    doLast {
        def runtimeUrls = mainRuntimeClasspath.files.collect { it.toURI().toURL() } as URL[]
        def loader = new URLClassLoader(runtimeUrls, ClassLoader.systemClassLoader)
        def resultsDir = layout.buildDirectory.dir('contract-results').get().asFile
        resultsDir.mkdirs()
        def loggableType = loader.loadClass('org.libprunus.core.log.runtime.Loggable')
        def logRuntime = loader.loadClass('org.libprunus.core.log.runtime.LogRuntime')
        logRuntime.@boundMaxMessageLength = 4096

        dataTransferClassNames.each { String fullyQualifiedClassName ->
            def simpleName = fullyQualifiedClassName.substring(fullyQualifiedClassName.lastIndexOf('.') + 1)
            try {
                def cls = loader.loadClass(fullyQualifiedClassName)
                def instance = cls.getDeclaredConstructor().newInstance()
                new File(resultsDir, "\${simpleName}.tostring.txt").write(instance.toString(), 'UTF-8')
                new File(resultsDir, "\${simpleName}.loggable.txt").write(String.valueOf(loggableType.isAssignableFrom(cls)), 'UTF-8')
            } catch (Throwable t) {
                new File(resultsDir, "\${simpleName}.error.txt").write(t.getClass().getName() + ': ' + (t.message ?: '<no message>'), 'UTF-8')
            }
        }

        serviceClassNames.each { String fullyQualifiedClassName ->
            def simpleName = fullyQualifiedClassName.substring(fullyQualifiedClassName.lastIndexOf('.') + 1)
            try {
                def cls = loader.loadClass(fullyQualifiedClassName)
                def callsite = cls.getMethod('invokeAll')
                String captured = (String) callsite.invoke(null)
                new File(resultsDir, "\${simpleName}.callsite.txt").write(captured, 'UTF-8')
                new File(resultsDir, "\${simpleName}.loggable.txt").write(String.valueOf(loggableType.isAssignableFrom(cls)), 'UTF-8')
            } catch (Throwable t) {
                new File(resultsDir, "\${simpleName}.error.txt").write(t.getClass().getName() + ': ' + (t.message ?: '<no message>'), 'UTF-8')
            }
        }
    }
}
"""
    }

    private static void writeSinglePackageFixtures(File projectDir, List<String> fixtureResourceDirs) {
        def sourceDir = new File(projectDir, 'src/main/java/contract')
        sourceDir.mkdirs()
        fixtureResourceDirs.each { String resourcePath ->
            def fixtureUrl = ContractProjectHarness.getResource(resourcePath)
            assert fixtureUrl, "fixture resource root not found: ${resourcePath}"
            def fixtureRoot = new File(fixtureUrl.toURI())
            fixtureRoot.listFiles({ File f -> f.name.endsWith('.java') } as FileFilter).each { javaFile ->
                new File(sourceDir, javaFile.name).text = javaFile.text
            }
        }
    }

    private static void writeMultiPackageFixtures(File projectDir, List<String> fixtureResourceDirs) {
        def javaRoot = new File(projectDir, 'src/main/java')
        javaRoot.mkdirs()
        def packageDeclaration = ~/(?m)^\s*package\s+([\w.]+)\s*;/
        fixtureResourceDirs.each { String resourcePath ->
            def fixtureUrl = ContractProjectHarness.getResource(resourcePath)
            assert fixtureUrl, "fixture resource root not found: ${resourcePath}"
            def fixtureRoot = new File(fixtureUrl.toURI())
            fixtureRoot.listFiles({ File file -> file.name.endsWith('.java') } as FileFilter).each { javaFile ->
                def text = javaFile.text
                def matcher = packageDeclaration.matcher(text)
                assert matcher.find(), "fixture ${javaFile.name} is missing a package declaration"
                def packageName = matcher.group(1)
                def targetDir = new File(javaRoot, packageName.replace('.', '/'))
                targetDir.mkdirs()
                new File(targetDir, javaFile.name).text = text
            }
        }
    }
}
