package org.libprunus.core.bytes

import java.lang.reflect.Field
import java.lang.reflect.Modifier
import java.nio.ByteBuffer
import spock.lang.Specification

class BytesStructureSpec extends Specification {

    private static List<Field> instanceFields() {
        Bytes.class.declaredFields.findAll { Field field ->
            !field.name.contains('$') && !Modifier.isStatic(field.modifiers)
        }
    }

    def "Bytes declares exactly one instance field, its private final content, and no cached hash"() {
        when:
        def fields = instanceFields()

        then:
        verifyAll {
            fields.size() == 1
            fields*.name == ['content']
            fields[0].type == ByteBuffer
            Modifier.isPrivate(fields[0].modifiers)
            Modifier.isFinal(fields[0].modifiers)
            !Modifier.isTransient(fields[0].modifiers)
            !Modifier.isVolatile(fields[0].modifiers)
        }
    }

    def "the field scan sees the content field among all declared fields and skips the static bound"() {
        when:
        def declared = Bytes.class.declaredFields.findAll { Field field -> !field.name.contains('$') }

        then:
        verifyAll {
            declared*.name.toSet() == ['content', 'MAXIMUM_SIZE'].toSet()
            declared.findAll { Modifier.isStatic(it.modifiers) }*.name == ['MAXIMUM_SIZE']
        }
    }
}
