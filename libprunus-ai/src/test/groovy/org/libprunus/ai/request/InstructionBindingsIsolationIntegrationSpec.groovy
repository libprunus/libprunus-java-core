package org.libprunus.ai.request

import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import spock.lang.Specification

class InstructionBindingsIsolationIntegrationSpec extends Specification {
    def "keeps independently assembled manifests isolated"() {
        given:
        def common = new InstructionVersion('kites/system/1')
        def firstOnly = new InstructionVersion('kites/footer/1')
        def secondOnly = new InstructionVersion('sails/footer/1')
        def original = [new VersionedText(common, 'List kites.'), new VersionedText(firstOnly, 'Sort by color.')]
        def different = [new VersionedText(common, 'List sails.'), new VersionedText(secondOnly, 'Sort by size.')]
        def first = InstructionBindings.of(original)
        def second = InstructionBindings.of(different)

        when:
        def reloaded = InstructionBindings.of(new ArrayList<>(original))

        then:
        verifyAll {
            first.utf8(common) == Optional.of(utf8('List kites.'))
            second.utf8(common) == Optional.of(utf8('List sails.'))
            reloaded.utf8(common) == Optional.of(utf8('List kites.'))
            first.utf8(firstOnly) == Optional.of(utf8('Sort by color.'))
            reloaded.utf8(firstOnly) == Optional.of(utf8('Sort by color.'))
            second.utf8(firstOnly).isEmpty()
            second.utf8(secondOnly) == Optional.of(utf8('Sort by size.'))
            first.utf8(secondOnly).isEmpty()
            reloaded.utf8(secondOnly).isEmpty()
        }
    }
}
