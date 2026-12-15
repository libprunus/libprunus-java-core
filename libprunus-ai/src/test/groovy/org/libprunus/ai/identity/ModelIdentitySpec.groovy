package org.libprunus.ai.identity

import org.libprunus.ai.identity.fixture.ModelIdentityBuilder
import spock.lang.Specification

class ModelIdentitySpec extends Specification {

    def "constructing a model identity retains the supplied key, revision, and descriptor"() {
        given:
        def key = new ModelKey('cedar-model')
        def revision = new ModelRevision('cedar-revision')
        def descriptor = new DescriptorId('cedar-descriptor')
        def builder = new ModelIdentityBuilder(key: key, revision: revision, descriptor: descriptor)

        when:
        def identity = builder.build()

        then:
        verifyAll {
            identity.key() == key
            identity.revision() == revision
            identity.descriptor() == descriptor
        }
    }

    def "constructing a model identity without #component identifies the missing field"() {
        given:
        def builder = new ModelIdentityBuilder()
        component.omit(builder)

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message

        where:
        component            || message
        Component.KEY        || 'Model key is required'
        Component.REVISION   || 'Model revision is required'
        Component.DESCRIPTOR || 'Model descriptor is required'
    }

    private enum Component {
        KEY, REVISION, DESCRIPTOR

        void omit(ModelIdentityBuilder builder) {
            switch (this) {
                case KEY:
                    builder.key = null
                    return
                case REVISION:
                    builder.revision = null
                    return
                case DESCRIPTOR:
                    builder.descriptor = null
                    return
            }
            throw new AssertionError(this)
        }
    }
}
