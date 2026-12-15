package org.libprunus.document.archive

import static org.libprunus.document.archive.fixture.NamingFixtures.budget

import spock.lang.Specification

class ArchiveNameSpec extends Specification {
    def "exposes only the validated display segment while retaining its comparison identity"() {
        given:
        ArchiveNameComparison comparison = { String name -> Optional.of(name.toLowerCase(Locale.ROOT)) }

        when:
        def accepted = ArchiveNames.regular(["dir/FiLe.TXT"], comparison, budget())
        def rejected = ArchiveNames.regular(["dir/FiLe.TXT", "other/file.txt"], comparison, budget())

        then:
        accepted instanceof ArchiveNaming.Named
        accepted.batch().names().first().text() == "FiLe.TXT"
        accepted.batch().names().first().comparisonKey() == "file.txt"
        rejected == new ArchiveNaming.Refused(ZipRefusal.DUPLICATE_NAME)
    }
}
