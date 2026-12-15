package org.libprunus.buildlogic.fixture;

import java.io.File;
import java.util.Arrays;
import org.gradle.testkit.runner.GradleRunner;

public final class LocaleTestBuild {

    private LocaleTestBuild() {}

    public static void main(String[] args) {
        try {
            var pluginClasspath = Arrays.stream(args).skip(2).map(File::new).toList();
            GradleRunner.create()
                    .withProjectDir(new File(args[0]))
                    .withTestKitDir(new File(args[1]))
                    .withPluginClasspath(pluginClasspath)
                    .withDebug(true)
                    .withArguments("--offline", "--console=plain", "test", "--rerun-tasks")
                    .forwardOutput()
                    .build();
        } catch (RuntimeException | Error failure) {
            failure.printStackTrace(System.err);
            System.exit(1);
        }
        System.exit(0);
    }
}
