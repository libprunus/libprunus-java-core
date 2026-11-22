package org.libprunus.crypto.zip

import java.lang.reflect.Constructor
import java.lang.reflect.Field
import java.lang.reflect.Member
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import org.libprunus.crypto.SecretText
import org.libprunus.crypto.zip.fixture.ModuleClasses
import spock.lang.Shared
import spock.lang.Specification

class ModuleSurfaceIntegrationSpec extends Specification {

    private static final List<String> CHARACTER_ARRAY_MEMBERS =
        ["SecretText.adopt(char[]) -> SecretText", "SecretText\$Reveal.apply(char[]) -> Object"]

    @Shared
    ModuleClasses cryptoModule = ModuleClasses.of(SecretText)

    @Shared
    ModuleClasses zipModule = ModuleClasses.of(EncryptedZipWriter)

    private static boolean isExposed(Class type) {
        for (Class current = type; current != null; current = current.declaringClass) {
            if (!Modifier.isPublic(current.modifiers)) {
                return false
            }
        }
        true
    }

    private static boolean isExposed(Member member) {
        !member.synthetic && (Modifier.isPublic(member.modifiers) || Modifier.isProtected(member.modifiers))
    }

    private static String describe(Class[] types) {
        types.collect { it.simpleName }.join(", ")
    }

    private static List<String> surfaceOf(ModuleClasses module) {
        module.classes().findAll { isExposed(it) }.collectMany { type ->
            def name = module.simpleName(type)
            def fields = type.declaredFields.findAll { isExposed(it) }.collect { Field field -> "${name}.${field.name}".toString() }
            def constructors = type.declaredConstructors.findAll { isExposed(it) }.collect { Constructor constructor ->
                "${name}.<init>(${describe(constructor.parameterTypes)})".toString()
            }
            def methods = type.declaredMethods.findAll { isExposed(it) }.collect { Method method ->
                "${name}.${method.name}(${describe(method.parameterTypes)}) -> ${method.returnType.simpleName}".toString()
            }
            fields + constructors + methods
        }.sort()
    }

    def "only the secret carrier takes or returns a character array and no member takes or returns a byte array"() {
        when:
        def surface = surfaceOf(cryptoModule) + surfaceOf(zipModule)

        then:
        verifyAll {
            !surface.isEmpty()
            surface.findAll { it.contains("char[]") }.sort() == CHARACTER_ARRAY_MEMBERS.sort(false)
            surface.findAll { it.contains("byte[]") }.isEmpty()
        }
    }

    def "no class of the #module module declares a static field that can change after initialization"() {
        when:
        def declared = classes.classes().collectMany { it.declaredFields.findAll { !it.synthetic && Modifier.isStatic(it.modifiers) } }
        def mutable = declared.findAll { !Modifier.isFinal(it.modifiers) }

        then:
        verifyAll {
            !classes.classFiles.isEmpty()
            declared.any { Modifier.isFinal(it.modifiers) }
            mutable.isEmpty()
        }

        where:
        module   | classes
        "crypto" | cryptoModule
        "zip"    | zipModule
    }
}
