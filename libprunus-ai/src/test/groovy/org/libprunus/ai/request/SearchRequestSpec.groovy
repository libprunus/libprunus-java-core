package org.libprunus.ai.request

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.ai.search.DomainName
import org.libprunus.ai.search.SearchDomains
import org.libprunus.ai.search.SearchMode
import spock.lang.Specification

class SearchRequestSpec extends Specification {
    def "preserves the eligible mode and domains for #variant search with #mode"() {
        given:
        def domains = new SearchDomains.Named([new DomainName('kites.example.org')])

        when:
        def request = variant.create(mode, domains)

        then:
        verifyAll {
            request.class == type
            request.mode() == mode
            request.domains() == domains
        }

        where:
        variant           | mode               || type
        Variant.ON_DEMAND | SearchMode.OFFLINE || SearchRequest.OnDemand
        Variant.ON_DEMAND | SearchMode.NETWORK || SearchRequest.OnDemand
        Variant.FORCED    | SearchMode.OFFLINE || SearchRequest.Forced
        Variant.FORCED    | SearchMode.NETWORK || SearchRequest.Forced
    }

    def "rejects #mode for #variant with the corresponding search mode message"() {
        given:
        def domains = new SearchDomains.Named([new DomainName('kites.example.org')])

        def log = new RefusalLogCapture(RuleRefusal)

        when:
        variant.create(mode, domains)

        then:
        def error = thrown(IllegalArgumentException)
        error.message == message
        log.assertRefusal(rule.label(), 'search mode')

        cleanup:
        log?.close()

        where:
        variant           | mode           || rule                  | message
        Variant.ON_DEMAND | SearchMode.OFF || RefusalRule.ACTIVE_MODE | 'On-demand search requires an active mode'
        Variant.ON_DEMAND | null           || RefusalRule.REQUIRED    | 'Search mode is required'
        Variant.FORCED    | SearchMode.OFF || RefusalRule.ACTIVE_MODE | 'Forced search requires an active mode'
        Variant.FORCED    | null           || RefusalRule.REQUIRED    | 'Search mode is required'
    }

    def "#variant refuses a missing domain selection with the shared required-field rule"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        variant.create(SearchMode.NETWORK, null)

        then:
        def error = thrown(IllegalArgumentException)
        error.message == 'Search domains are required'
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'search domains')

        cleanup:
        log?.close()

        where:
        variant << Variant.values()
    }

    private enum Variant {
        ON_DEMAND,
        FORCED

        SearchRequest create(SearchMode mode, SearchDomains domains) {
            switch (this) {
                case ON_DEMAND: return new SearchRequest.OnDemand(mode, domains)
                case FORCED: return new SearchRequest.Forced(mode, domains)
            }
            throw new AssertionError(this)
        }
    }
}
