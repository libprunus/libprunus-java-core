package org.libprunus.ai.search

import spock.lang.Specification

class SearchModeSpec extends Specification {

    def "search mode values contain exactly OFF, OFFLINE, and NETWORK in declaration order"() {
        given:
        def expected = [SearchMode.OFF, SearchMode.OFFLINE, SearchMode.NETWORK]

        when:
        def modes = SearchMode.values().toList()

        then:
        !modes.isEmpty()
        modes.size() == expected.size()
        modes == expected
    }
    def "#mode exposes whether it authorizes search"() {
        when:
        def active = mode.isActive()

        then:
        active == expected

        where:
        mode               || expected
        SearchMode.OFF     || false
        SearchMode.OFFLINE || true
        SearchMode.NETWORK || true
    }
}
