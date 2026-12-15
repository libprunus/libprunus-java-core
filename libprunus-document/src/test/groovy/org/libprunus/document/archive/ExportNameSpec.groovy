package org.libprunus.document.archive

import static org.libprunus.document.archive.fixture.NamingFixtures.*

import spock.lang.Specification

class ExportNameSpec extends Specification {
    def "inserts collision numbers between the dotted export stem and its unchanged suffix"() {
        given:
        def name = exportName("report.v2", ".TXT")

        when:
        def result = ArchiveNames.export([name, name], EXACT, budget())

        then:
        name.stem() == "report.v2"
        name.suffix() == ".TXT"
        texts(result) == ["report.v2.TXT", "report.v2 (2).TXT"]
    }

    def "retains each supplied component when the builder is reused"() {
        given:
        def builder = ExportName.builder().stem("case.one").suffix(".txt")
        def original = builder.build()

        when:
        def updated = builder.stem("case.two").suffix(".zip").build()

        then:
        original.stem() == "case.one"
        original.suffix() == ".txt"
        updated.stem() == "case.two"
        updated.suffix() == ".zip"
    }
}
