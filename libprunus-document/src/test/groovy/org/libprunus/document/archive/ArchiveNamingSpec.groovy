package org.libprunus.document.archive

import static org.libprunus.document.archive.fixture.NamingFixtures.*

import spock.lang.Specification

class ArchiveNamingSpec extends Specification {
    def "returns a complete ordered name batch independent of later input changes"() {
        given:
        List<String> inputs = ["b.txt", "a.txt"]

        when:
        def accepted = ArchiveNames.regular(inputs, EXACT, budget())
        inputs.reverse(true)

        then:
        texts(accepted) == ["b.txt", "a.txt"]
    }

    def "refuses the entire batch when a later name is invalid"() {
        when:
        def result = ArchiveNames.regular(["b.txt", ".."], EXACT, budget())

        then:
        result == new ArchiveNaming.Refused(ZipRefusal.INVALID_NAME)
    }

    def "cancels the entire batch even when the last name has been compared"() {
        given:
        List<String> compared = []
        ArchiveNameComparison comparison = { String name -> compared << name; Optional.of(name) }

        when:
        def result = ArchiveNames.regular(["a.txt", "b.txt"], comparison, budget(2, 2, { compared.size() == 2 }))

        then:
        verifyAll {
            result == new ArchiveNaming.Cancelled()
            compared == ["a.txt", "b.txt"]
        }
    }

    def "keeps the approved batch immutable when the caller attempts to clear it"() {
        given:
        def nameBatch = batch(["b.txt", "a.txt"])

        when:
        nameBatch.names().clear()

        then:
        thrown(UnsupportedOperationException)
        nameBatch.names()*.text() == ["b.txt", "a.txt"]
    }
}
