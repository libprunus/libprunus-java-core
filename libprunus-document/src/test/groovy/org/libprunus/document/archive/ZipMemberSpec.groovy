package org.libprunus.document.archive

import static org.libprunus.document.archive.fixture.ArchiveFixtures.source
import static org.libprunus.document.archive.fixture.NamingFixtures.RUNNING

import java.nio.charset.StandardCharsets
import spock.lang.Specification

class ZipMemberSpec extends Specification {
    def "binds the exact registered size to the supplied member stream"() {
        given:
        def first = source("a")
        def second = source("abc")
        def firstMember = new ArchiveInput(new ZipMember(1, first), RUNNING)
        def secondMember = new ArchiveInput(new ZipMember(3, second), RUNNING)

        when:
        def contents = [firstMember, secondMember].collect { it.readAllBytes() }

        then:
        verifyAll {
            contents.collect { new String(it, StandardCharsets.UTF_8) } == ["a", "abc"]
            [first.consumed, second.consumed] == [1, 3]
            [first.closes, second.closes] == [0, 0]
        }
    }

    def "requires a content stream even for an empty ZIP member"() {
        when:
        new ZipMember(0L, null)

        then:
        def failure = thrown(NullPointerException)
        failure.message == "content"
    }
}
