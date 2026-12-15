package org.libprunus.ai.routing

import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withProxyHostLength
import static org.libprunus.ai.request.fixture.RequestTestData.UNPAIRED_HIGH_SURROGATE
import static org.libprunus.ai.routing.fixture.RoutingTestData.DEFAULT_PROXY_HOST
import static org.libprunus.ai.routing.fixture.RoutingTestData.proxyAddress
import static org.libprunus.ai.routing.fixture.RoutingTestData.proxyTarget

import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class ProxyTargetSpec extends Specification {
    private static final int DEFAULT_HOST_LENGTH = 255
    private static final int LOWER_HOST_LENGTH = 4
    private static final int RAISED_HOST_LENGTH = 256

    def "a proxy target retains the unresolved address at the #profile UTF-16 bound"() {
        given:
        def bounds = withProxyHostLength(limit)
        def address = proxyAddress(host)
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        def target = entry.invoke({ proxyTarget(address) }, { new ProxyTarget(address, bounds) })

        then:
        verifyAll {
            target.address() == address
            target.address().isUnresolved()
            log.events.isEmpty()
        }

        cleanup:
        log?.close()

        where:
        profile   | entry                             | limit              | host
        'default' | ConstructionEntryPoint.DEFAULT    | DEFAULT_HOST_LENGTH | 'x' * DEFAULT_HOST_LENGTH
        'lowered' | ConstructionEntryPoint.CONFIGURED | LOWER_HOST_LENGTH   | 'x😀y'
        'raised'  | ConstructionEntryPoint.CONFIGURED | RAISED_HOST_LENGTH  | 'x' * RAISED_HOST_LENGTH
    }

    def "a proxy target refuses the first code unit above the #profile UTF-16 bound"() {
        given:
        def bounds = withProxyHostLength(limit)
        def address = proxyAddress(host)
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        entry.invoke({ proxyTarget(address) }, { new ProxyTarget(address, bounds) })

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Invalid proxy target'
            log.assertRefusal(RefusalRule.UTF16_LENGTH_LIMIT.label(), 'proxy target', host)
        }

        cleanup:
        log?.close()

        where:
        profile   | entry                             | limit               | host
        'default' | ConstructionEntryPoint.DEFAULT    | DEFAULT_HOST_LENGTH | 'x' * (DEFAULT_HOST_LENGTH + 1)
        'lowered' | ConstructionEntryPoint.CONFIGURED | LOWER_HOST_LENGTH   | 'x😀yz'
        'raised'  | ConstructionEntryPoint.CONFIGURED | RAISED_HOST_LENGTH  | 'x' * (RAISED_HOST_LENGTH + 1)
    }

    def "the #entry proxy target refuses #scenario with #rule"() {
        given:
        def bounds = withProxyHostLength(limit)
        def address = proxyAddress('x'.repeat(prefixLength) + UNPAIRED_HIGH_SURROGATE)
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        entry.invoke({ proxyTarget(address) }, { new ProxyTarget(address, bounds) })

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Invalid proxy target'
            log.assertRefusal(rule.label(), 'proxy target', UNPAIRED_HIGH_SURROGATE)
        }

        cleanup:
        log?.close()

        where:
        entry                             | limit               | scenario               | prefixLength        || rule
        ConstructionEntryPoint.DEFAULT    | DEFAULT_HOST_LENGTH | 'a lone surrogate'      | 0                   || RefusalRule.UNPAIRED_SURROGATE
        ConstructionEntryPoint.CONFIGURED | LOWER_HOST_LENGTH   | 'a lone surrogate'      | 0                   || RefusalRule.UNPAIRED_SURROGATE
        ConstructionEntryPoint.DEFAULT    | DEFAULT_HOST_LENGTH | 'oversized malformed text' | DEFAULT_HOST_LENGTH || RefusalRule.UTF16_LENGTH_LIMIT
        ConstructionEntryPoint.CONFIGURED | LOWER_HOST_LENGTH   | 'oversized malformed text' | LOWER_HOST_LENGTH   || RefusalRule.UTF16_LENGTH_LIMIT
    }

    def "a proxy target refuses #invalid with its validation diagnostic"() {
        given:
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        proxyTarget(address)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Invalid proxy target'
            log.assertRefusal(rule.label(), 'proxy target')
        }

        cleanup:
        log?.close()

        where:
        invalid                 | address                             || rule
        'a missing address'     | null                                || RefusalRule.REQUIRED
        'port zero'             | proxyAddress(DEFAULT_PROXY_HOST, 0) || RefusalRule.INVALID_INPUT
        'a blank host'          | proxyAddress(' ')                   || RefusalRule.INVALID_INPUT
        'a control in the host' | proxyAddress('ex\nample.org')      || RefusalRule.INVALID_INPUT
    }

    def "a configured proxy target requires construction bounds"() {
        given:
        def address = proxyAddress()
        ConstructionBounds missingBounds = null
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        new ProxyTarget(address, missingBounds)

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Construction bounds are required'
            log.assertRefusal(RefusalRule.REQUIRED.label(), 'construction bounds')
        }

        cleanup:
        log?.close()
    }

    def "a proxy target with the same address compares equal across construction entry points"() {
        given:
        def target = proxyTarget(proxyAddress())
        def peer = new ProxyTarget(proxyAddress(), withProxyHostLength(32))

        when:
        def equal = target.equals(peer)

        then:
        verifyAll {
            equal
            peer.equals(target)
            target.hashCode() == peer.hashCode()
        }
    }

    def "a proxy target compares unequal to #scenario"() {
        given:
        def target = proxyTarget()

        when:
        def equal = target.equals(other)

        then:
        !equal

        where:
        scenario                       | other
        'a different port'             | proxyTarget(proxyAddress(DEFAULT_PROXY_HOST, 8444))
        'a different host'             | proxyTarget(proxyAddress('example.com'))
        'the address without a target' | proxyAddress()
        'null'                         | null
    }

    def "a proxy target renders its retained address"() {
        given:
        def address = proxyAddress()
        def target = proxyTarget(address)

        when:
        def rendering = target.toString()

        then:
        rendering == "ProxyTarget[address=${address}]"
    }
}
