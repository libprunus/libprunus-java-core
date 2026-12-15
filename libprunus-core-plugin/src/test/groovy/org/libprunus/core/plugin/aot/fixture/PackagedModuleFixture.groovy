package org.libprunus.core.plugin.aot.fixture

import net.bytebuddy.jar.asm.ClassWriter
import net.bytebuddy.jar.asm.Opcodes

final class PackagedModuleFixture {

    static byte[] descriptor(String moduleName, Map<String, List<String>> providers, List<String> packages = [],
                             int moduleAccess = 0) {
        def writer = new ClassWriter(0)
        writer.visit(Opcodes.V21, Opcodes.ACC_MODULE, "module-info", null, null, null)
        def module = writer.visitModule(moduleName, moduleAccess, null)
        packages.each { packageName -> module.visitPackage(packageName.replace('.', '/')) }
        module.visitRequire("java.base", Opcodes.ACC_MANDATED, null)
        module.visitRequire("org.libprunus.core", 0, null)
        providers.each { service, implementations ->
            module.visitProvide(service.replace('.', '/'), implementations.collect { it.replace('.', '/') } as String[])
        }
        module.visitEnd()
        writer.visitEnd()
        writer.toByteArray()
    }
}
