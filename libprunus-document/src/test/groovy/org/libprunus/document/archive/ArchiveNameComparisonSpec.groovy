package org.libprunus.document.archive

import static org.libprunus.document.archive.fixture.NamingFixtures.*

import spock.lang.Specification

class ArchiveNameComparisonSpec extends Specification {
    def "admits distinct names with distinct comparison keys in input order"() {
        given:
        List<String> compared = []
        ArchiveNameComparison comparison = { String name ->
            compared << name
            Optional.of(name == "first.txt" ? "shared" : "other")
        }

        when:
        def result = ArchiveNames.regular(["first.txt", "second.txt"], comparison, budget())

        then:
        verifyAll {
            texts(result) == ["first.txt", "second.txt"]
            result.batch().names()*.comparisonKey() == ["shared", "other"]
            compared == ["first.txt", "second.txt"]
        }
    }

    def "refuses the whole batch as #reason when the second name has a duplicate or missing key"() {
        given:
        List<String> compared = []
        ArchiveNameComparison comparison = { String name ->
            compared << name
            Optional.ofNullable(name == "first.txt" ? "shared" : secondKey)
        }

        when:
        def result = ArchiveNames.regular(["first.txt", "second.txt"], comparison, budget())

        then:
        verifyAll {
            result == new ArchiveNaming.Refused(reason)
            compared == ["first.txt", "second.txt"]
        }

        where:
        secondKey || reason
        "shared"  || ZipRefusal.DUPLICATE_NAME
        null      || ZipRefusal.NAME_COMPARISON_UNPROVABLE
    }
}
