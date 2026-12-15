package org.libprunus.spring.config.required.fixture

import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarEntry
import java.util.jar.JarOutputStream
import org.libprunus.spring.config.required.RequiredSettingsContributor

final class FactoryJars {
    private FactoryJars() {
    }

    static Path contributing(Path directory, String jarName, Class<?>... contributors) {
        def jar = directory.resolve(jarName)
        def factories = RequiredSettingsContributor.name + "=" + contributors*.name.join(",") + "\n"
        new JarOutputStream(Files.newOutputStream(jar)).withCloseable { stream ->
            stream.putNextEntry(new JarEntry("META-INF/spring.factories"))
            stream.write(factories.getBytes(StandardCharsets.UTF_8))
            stream.closeEntry()
        }
        jar
    }

    static ClassLoader loaderOver(List<Path> jars) {
        new URLClassLoader(jars*.toUri()*.toURL() as URL[], FactoryJars.classLoader)
    }
}
