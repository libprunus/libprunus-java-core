package org.libprunus.document.archive

import static org.libprunus.document.archive.fixture.ArchiveFixtures.source

import spock.lang.Specification

class ArchiveInputSpec extends Specification {
    def "returns zero for a zero-length read without touching the member or checking cancellation"() {
        given:
        def source = source("x")
        def cancellationChecks = 0
        def input = new ArchiveInput(new ZipMember(1, source), { cancellationChecks++; true })
        byte[] buffer = [1, 2, 3]

        when:
        def count = input.read(buffer, 1, 0)

        then:
        verifyAll {
            count == 0
            source.attempts == 0
            cancellationChecks == 0
            buffer == ([1, 2, 3] as byte[])
        }
    }
}
