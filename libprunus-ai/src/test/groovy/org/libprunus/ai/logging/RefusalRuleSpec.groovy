package org.libprunus.ai.logging

import org.libprunus.core.text.Utf8
import spock.lang.Specification

class RefusalRuleSpec extends Specification {

    def "fromUtf8 maps #refusal to #expected"() {
        when:
        def rule = RefusalRule.fromUtf8(refusal)

        then:
        rule == expected

        where:
        refusal                          || expected
        Utf8.Refused.BYTE_LIMIT_EXCEEDED || RefusalRule.LIMIT_EXCEEDED
        Utf8.Refused.MALFORMED_UTF16     || RefusalRule.UNPAIRED_SURROGATE
    }
}
