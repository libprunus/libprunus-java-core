package org.libprunus.core.plugin.buildlogic.fixture

import groovy.transform.CompileStatic
import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome

@CompileStatic
final class LocaleTestBuild {

    static void main(String[] args) {
        try {
            def task = args[3]
            def arguments = ['--offline', '--console=plain', '--configuration-cache']
            arguments.addAll(args.drop(3).toList())
            if (task == 'test') {
                // Configuration cache resolves the report's JaCoCo Ant dependency even without coverage data.
                arguments.addAll(['-x', 'jacocoTestReport'])
            }
            def result = GradleRunner.create()
                .withProjectDir(new File(args[0]))
                .withTestKitDir(new File(args[1]))
                .withPluginClasspath(args[2].split(File.pathSeparator).collect { String path -> new File(path) })
                .withDebug(true)
                .withArguments(arguments)
                .forwardOutput()
                .build()
            assert result.task(":${task}")?.outcome == TaskOutcome.SUCCESS
        } catch (RuntimeException | Error failure) {
            failure.printStackTrace(System.err)
            System.exit(1)
        }
        System.exit(0)
    }
}
