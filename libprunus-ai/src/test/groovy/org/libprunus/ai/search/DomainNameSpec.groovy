package org.libprunus.ai.search

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import spock.lang.Specification

class DomainNameSpec extends Specification {

    private static final int MAXIMUM_LABEL_OCTETS = 63
    private static final int MAXIMUM_WIRE_OCTETS = 255
    private static final int ROOT_OCTETS = 1
    private static final int LABEL_LENGTH_OCTETS = 1
    private static final int FULL_LABEL_COUNT = 3
    private static final int FINAL_LABEL_OCTETS = MAXIMUM_WIRE_OCTETS - ROOT_OCTETS -
        FULL_LABEL_COUNT * (MAXIMUM_LABEL_OCTETS + LABEL_LENGTH_OCTETS) - LABEL_LENGTH_OCTETS

    private static final String MAXIMUM_LABEL = 'a' * MAXIMUM_LABEL_OCTETS
    private static final String FULL_LABEL_PREFIX = ([MAXIMUM_LABEL] * FULL_LABEL_COUNT).join('.') + '.'
    private static final String MAXIMUM_WIRE_NAME = FULL_LABEL_PREFIX + ('b' * FINAL_LABEL_OCTETS)
    private static final String WIRE_NAME_ONE_OCTET_TOO_LONG = MAXIMUM_WIRE_NAME + 'b'

    def "constructing a domain from #scenario accepts the canonical name and preserves its exact spelling"() {
        given:
        String ascii = input

        when:
        def domain = new DomainName(ascii)

        then:
        ascii.equals(domain.ascii())

        where:
        scenario                           | input
        'a one-octet letter label'         | 'a'
        'a one-octet digit label'          | '0'
        'a digit-led label with a hyphen'  | '9-z0.example.org'
        'an A-label'                       | 'xn--bcher-kva.example.org'
        'a 63-octet label'                 | MAXIMUM_LABEL
        'a 255-octet wire name'            | MAXIMUM_WIRE_NAME
    }

    def "constructing a domain from #scenario rejects the input without returning a domain"() {
        given:
        String ascii = input

        when:
        new DomainName(ascii)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message

        where:
        scenario                          | input                        || message
        'empty text'                      | ''                           || 'Domain name contains a label of invalid length'
        'an uppercase label'             | 'Cedar.example.org'                 || 'Domain name contains an invalid character'
        'a trailing dot'                  | 'cedar.example.org.'                || 'Domain name contains a label of invalid length'
        'a leading empty label'           | '.cedar.example.org'                || 'Domain name contains a label of invalid length'
        'an interior empty label'         | 'cedar..example.org'                || 'Domain name contains a label of invalid length'
        'a hyphen at the start of a label'| 'cedar.-ash.example.org'            || 'Domain label starts or ends with a hyphen'
        'a hyphen at the end of a label'  | 'cedar-.example.org'                || 'Domain label starts or ends with a hyphen'
        'an underscore'                   | 'cedar_ash.example.org'             || 'Domain name contains an invalid character'
        'a non-ASCII letter'              | 'café.example.org'                  || 'Domain name contains an invalid character'
        'leading whitespace'              | ' cedar.example.org'                || 'Domain name contains an invalid character'
        'trailing whitespace'             | 'cedar.example.org '                || 'Domain name contains an invalid character'
        'a 64-octet label'                | MAXIMUM_LABEL + 'a'          || 'Domain name contains a label of invalid length'
        'a 256-octet wire name'           | WIRE_NAME_ONE_OCTET_TOO_LONG || 'Domain name exceeds the wire length limit'
    }

    def "a null domain name logs one required-field refusal"() {
        given:
        def log = new RefusalLogCapture()

        when:
        new DomainName(null)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Domain name is required'
        log.assertRefusal(RefusalRule.REQUIRED.label(), 'domain name')

        cleanup:
        log?.close()
    }
}
