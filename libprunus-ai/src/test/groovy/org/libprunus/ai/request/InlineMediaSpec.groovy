package org.libprunus.ai.request

import static org.libprunus.ai.construction.fixture.BuilderTestData.spentBuilder
import static org.libprunus.ai.request.fixture.RequestTestData.DIGEST_BYTES
import static org.libprunus.ai.request.fixture.RequestTestData.mediaBuilder

import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.RuleRefusal
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class InlineMediaSpec extends Specification {
    def "named construction keeps the MIME type, original bytes and supplied digest in their own fields"() {
        given:
        def type = new MediaType('image/jpeg')
        def content = bytes('ffd8ff')
        def digest = bytes('72' * DIGEST_BYTES)

        when:
        def media = mediaBuilder(type: type, content: content, contentHash: digest).build()

        then:
        verifyAll {
            media.type() == type
            media.content() == content
            media.contentHash() == digest
            media.contentHash() != content
        }
    }

    def "compares inline media by #component equality"() {
        given:
        def original = mediaBuilder().build()
        def other = mediaBuilder(fields).build()

        when:
        def equal = original.equals(other)

        then:
        equal == expected
        !equal || original.hashCode() == other.hashCode()

        where:
        component  | fields                                       || expected
        'all'      | [:]                                          || true
        'type'     | [type: new MediaType('image/jpeg')]           || false
        'content'  | [content: bytes('0103')]                     || false
        'digest'   | [contentHash: bytes('01' * DIGEST_BYTES)]     || false
    }

    def "rejects #invalid"() {
        given:
        def builder = invalidBuilder(invalid)
        def log = new RefusalLogCapture(RuleRefusal)

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == message
        log.assertRefusal(rule.label(), subject)

        cleanup:
        log?.close()

        where:
        invalid                      || rule                   | subject                     | message
        InvalidInput.MISSING_TYPE    || RefusalRule.REQUIRED   | 'type'                      | 'Type is required'
        InvalidInput.MISSING_CONTENT || RefusalRule.REQUIRED   | 'content'                   | 'Content is required'
        InvalidInput.MISSING_HASH    || RefusalRule.REQUIRED   | 'content hash'              | 'Content hash is required'
        InvalidInput.EMPTY_CONTENT  || RefusalRule.NONEMPTY   | 'inline media content'      | 'Inline media requires nonempty content and a 32-byte SHA-256 digest'
        InvalidInput.SHORT_HASH     || RefusalRule.CONSTRAINT | 'inline media content hash' | 'Inline media requires nonempty content and a 32-byte SHA-256 digest'
        InvalidInput.LONG_HASH      || RefusalRule.CONSTRAINT | 'inline media content hash' | 'Inline media requires nonempty content and a 32-byte SHA-256 digest'
    }

    def "building inline media retains its media type"() {
        given:
        def builder = mediaBuilder()

        when:
        def first = builder.build()

        then:
        first.type() == new MediaType('image/png')
    }

    def "a spent builder refuses a second build"() {
        given:
        def builder = spentBuilder(mediaBuilder())

        when:
        builder.build()

        then:
        def refusal = thrown(IllegalStateException)
        refusal.message == 'The builder has already been used'
    }

    private static InlineMedia.Builder invalidBuilder(InvalidInput invalid) {
        switch (invalid) {
            case InvalidInput.MISSING_TYPE -> InlineMedia.builder().content(bytes('0102')).contentHash(bytes('72' * DIGEST_BYTES))
            case InvalidInput.MISSING_CONTENT -> InlineMedia.builder().type(new MediaType('image/png')).contentHash(bytes('72' * DIGEST_BYTES))
            case InvalidInput.MISSING_HASH -> InlineMedia.builder().type(new MediaType('image/png')).content(bytes('0102'))
            case InvalidInput.EMPTY_CONTENT -> mediaBuilder(content: bytes(''))
            case InvalidInput.SHORT_HASH -> mediaBuilder(contentHash: bytes('72' * (DIGEST_BYTES - 1)))
            case InvalidInput.LONG_HASH -> mediaBuilder(contentHash: bytes('72' * (DIGEST_BYTES + 1)))
        }
    }

    private static Bytes bytes(String hexadecimal) {
        Bytes.copyOf(HexFormat.of().parseHex(hexadecimal))
    }

    private enum InvalidInput {
        MISSING_TYPE, MISSING_CONTENT, MISSING_HASH, EMPTY_CONTENT, SHORT_HASH, LONG_HASH
    }
}
