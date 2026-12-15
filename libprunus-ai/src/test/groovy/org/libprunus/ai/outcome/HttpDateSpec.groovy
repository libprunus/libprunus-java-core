package org.libprunus.ai.outcome

import java.time.Instant
import spock.lang.Specification

class HttpDateSpec extends Specification {
    private static final Instant REFERENCE = Instant.parse('2024-03-18T12:00:00Z')

    def "HTTP date accepts #format with its fixed English names"() {
        when:
        def result = HttpDate.parse(input, REFERENCE)

        then:
        result == expected

        where:
        format               | input                                  || expected
        'IMF-fixdate'        | 'Mon, 18 Mar 2024 12:00:01 GMT'          || REFERENCE.plusSeconds(1)
        'two day digits'     | 'Fri, 01 Mar 2024 12:00:00 GMT'          || Instant.parse('2024-03-01T12:00:00Z')
        'obsolete RFC 850'   | 'Monday, 18-Mar-24 12:00:01 GMT'         || REFERENCE.plusSeconds(1)
        'obsolete asctime'   | 'Fri Mar  1 12:00:00 2024'              || Instant.parse('2024-03-01T12:00:00Z')
        'leap second'       | 'Sun, 31 Dec 2023 23:59:60 GMT'          || Instant.parse('2024-01-01T00:00:00Z')
    }

    def "HTTP date refuses #scenario"() {
        when:
        def result = HttpDate.parse(input, REFERENCE)

        then:
        result == null

        where:
        scenario                           | input
        'a single IMF day digit'           | 'Fri, 1 Mar 2024 12:00:00 GMT'
        'a numeric time zone'              | 'Mon, 18 Mar 2024 12:00:00 +0000'
        'the UTC zone name'                | 'Mon, 18 Mar 2024 12:00:00 UTC'
        'a lowercase weekday'             | 'mon, 18 Mar 2024 12:00:00 GMT'
        'a translated month'               | 'Mon, 18 Mär 2024 12:00:00 GMT'
        'an inconsistent weekday'         | 'Tue, 18 Mar 2024 12:00:00 GMT'
        'an invalid calendar day'         | 'Mon, 32 Mar 2024 12:00:00 GMT'
        'a leap second before midnight'   | 'Mon, 18 Mar 2024 23:58:60 GMT'
        'a leap second in a daytime hour' | 'Mon, 18 Mar 2024 12:59:60 GMT'
        'a second beyond the leap second' | 'Mon, 18 Mar 2024 23:59:61 GMT'
    }

    def "obsolete dates resolve two-digit years against the fifty-year boundary for #scenario"() {
        when:
        def result = HttpDate.parse(input, REFERENCE)

        then:
        result == Instant.parse(expected)

        where:
        scenario               | input                             || expected
        'an earlier month'     | 'Sunday, 18-Feb-74 12:00:00 GMT'    || '2074-02-18T12:00:00Z'
        'a later month'        | 'Thursday, 18-Apr-74 12:00:00 GMT'  || '1974-04-18T12:00:00Z'
        'an earlier day'       | 'Saturday, 17-Mar-74 12:00:00 GMT'  || '2074-03-17T12:00:00Z'
        'a later day'          | 'Tuesday, 19-Mar-74 12:00:00 GMT'   || '1974-03-19T12:00:00Z'
        'the cut-off instant'  | 'Sunday, 18-Mar-74 12:00:00 GMT'    || '2074-03-18T12:00:00Z'
        'after the cut-off'    | 'Monday, 18-Mar-74 12:00:01 GMT'    || '1974-03-18T12:00:01Z'
        'after the limit year' | 'Tuesday, 01-Jan-80 00:00:00 GMT'   || '1980-01-01T00:00:00Z'
    }
}
