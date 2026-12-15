package org.libprunus.document.archive.fixture

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit

final class ArchiveJvm {
    static int run(Path directory, List<String> options, Class<?> entry, List<String> arguments) {
        def java = Path.of(System.getProperty("java.home"), "bin", "java").toString()
        def output = directory.resolve("output.txt")
        def process = new ProcessBuilder([java] + options + ["-cp", System.getProperty("java.class.path"), entry.name] + arguments)
                .redirectErrorStream(true)
                .redirectOutput(output.toFile())
                .start()
        try {
            assert process.waitFor(60, TimeUnit.SECONDS): Files.readString(output)
            process.exitValue()
        } finally {
            if (process.alive) {
                process.destroyForcibly().waitFor(5, TimeUnit.SECONDS)
            }
        }
    }
}
