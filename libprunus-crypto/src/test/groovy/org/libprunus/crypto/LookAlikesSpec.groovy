package org.libprunus.crypto

import static org.libprunus.crypto.LookAlikes.EXCLUDE
import static org.libprunus.crypto.LookAlikes.KEEP

import spock.lang.Specification

class LookAlikesSpec extends Specification {

    def "declares exactly KEEP and EXCLUDE in that order"() {
        expect:
        LookAlikes.values().toList() == [KEEP, EXCLUDE]
    }

    def "#lookAlikes removes exactly the characters '#expected'"() {
        expect:
        lookAlikes.excluded() == expected

        where:
        lookAlikes || expected
        KEEP       || ""
        EXCLUDE    || "lBGIO0168"
    }

    def "every character EXCLUDE removes is offered by some character class"() {
        given:
        def offered = CharacterClass.values().collect { it.characters() }.join()

        when:
        def removable = EXCLUDE.excluded().toList().findAll { offered.contains(it) }

        then:
        !EXCLUDE.excluded().isEmpty()
        removable.size() == EXCLUDE.excluded().length()
    }
}
