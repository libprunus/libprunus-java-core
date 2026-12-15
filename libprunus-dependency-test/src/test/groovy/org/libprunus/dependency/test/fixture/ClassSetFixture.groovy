package org.libprunus.dependency.test.fixture

import com.tngtech.archunit.core.domain.JavaClasses
import com.tngtech.archunit.core.importer.ClassFileImporter
import java.lang.classfile.ClassBuilder
import java.lang.classfile.ClassFile
import java.lang.constant.ClassDesc
import java.nio.file.Files
import java.nio.file.Path
import java.util.function.Consumer

final class ClassSetFixture {

    private ClassSetFixture() {}

    static JavaClasses importClasses(Path directory, Map<String, List<String>> referencesByClass) {
        referencesByClass.each { String className, List<String> referencedTypes ->
            byte[] bytes = ClassFile.of().build(ClassDesc.of(className), { ClassBuilder builder ->
                builder.withFlags(ClassFile.ACC_PUBLIC)
                referencedTypes.eachWithIndex { String referencedType, int index ->
                    builder.withField("reference" + index, descriptorOf(referencedType), ClassFile.ACC_PUBLIC)
                }
            } as Consumer<ClassBuilder>)
            Path file = directory.resolve(className.replace('.', '/') + '.class')
            Files.createDirectories(file.parent)
            Files.write(file, bytes)
        }
        new ClassFileImporter().importPath(directory)
    }

    private static ClassDesc descriptorOf(String typeName) {
        typeName.endsWith('[]')
                ? ClassDesc.of(typeName.substring(0, typeName.length() - 2)).arrayType()
                : ClassDesc.of(typeName)
    }
}
