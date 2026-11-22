package org.libprunus.crypto.zip.fixture

import java.nio.file.Files
import java.nio.file.Paths
import java.util.jar.JarFile

final class ModuleClasses {

    private static final String CLASS_SUFFIX = ".class"
    private static final String PACKAGE_INFO = "package-info"

    final Class marker
    final Map<String, byte[]> classFiles

    private ModuleClasses(Class marker, Map<String, byte[]> classFiles) {
        this.marker = marker
        this.classFiles = classFiles
    }

    static ModuleClasses of(Class marker) {
        new ModuleClasses(marker, readClassFiles(marker))
    }

    List<Class> classes() {
        classFiles.keySet().collect { Class.forName(it, false, marker.classLoader) }
    }

    String simpleName(Class type) {
        type.name.substring(marker.package.name.length() + 1)
    }

    private static Map<String, byte[]> readClassFiles(Class marker) {
        def packageName = marker.package.name
        def packagePath = packageName.replace('.', '/')
        def location = Paths.get(marker.protectionDomain.codeSource.location.toURI())
        def found = new TreeMap<String, byte[]>()
        if (Files.isDirectory(location)) {
            Files.list(location.resolve(packagePath)).withCloseable { paths ->
                paths.filter { it.fileName.toString().endsWith(CLASS_SUFFIX) }.forEach {
                    addClass(found, packageName, it.fileName.toString(), Files.readAllBytes(it))
                }
            }
        } else {
            new JarFile(location.toFile()).withCloseable { jar ->
                jar.entries().each { entry ->
                    def name = entry.name
                    def inPackage = name.startsWith(packagePath + "/") && name.indexOf('/', packagePath.length() + 1) < 0
                    if (inPackage && name.endsWith(CLASS_SUFFIX)) {
                        addClass(found, packageName, name.substring(packagePath.length() + 1), jar.getInputStream(entry).readAllBytes())
                    }
                }
            }
        }
        found
    }

    private static void addClass(Map<String, byte[]> found, String packageName, String fileName, byte[] bytes) {
        def simpleName = fileName.substring(0, fileName.length() - CLASS_SUFFIX.length())
        if (simpleName != PACKAGE_INFO) {
            found[packageName + "." + simpleName] = bytes
        }
    }
}
