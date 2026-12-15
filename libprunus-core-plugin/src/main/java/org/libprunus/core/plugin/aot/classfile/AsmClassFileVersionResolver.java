package org.libprunus.core.plugin.aot.classfile;

import org.gradle.api.JavaVersion;

public final class AsmClassFileVersionResolver {

    // Class-file major version is 44 plus the Java major (JVMS §4.1).
    private static final int CLASS_FILE_VERSION_OFFSET_FROM_JAVA_MAJOR = 44;

    private AsmClassFileVersionResolver() {
        throw new UnsupportedOperationException();
    }

    public static int resolve(String targetCompatibility) {
        return CLASS_FILE_VERSION_OFFSET_FROM_JAVA_MAJOR + parseJavaMajor(targetCompatibility);
    }

    static int parseJavaMajor(String targetCompatibility) {
        return Integer.parseInt(JavaVersion.toVersion(targetCompatibility).getMajorVersion());
    }
}
