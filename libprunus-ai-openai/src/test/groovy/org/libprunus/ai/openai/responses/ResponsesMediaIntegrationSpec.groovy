package org.libprunus.ai.openai.responses

import static org.libprunus.ai.openai.responses.ResponsesData.*

import groovy.json.JsonSlurper
import java.security.MessageDigest
import org.libprunus.ai.catalog.MediaKind
import org.libprunus.ai.request.InlineMedia
import org.libprunus.ai.request.MediaType
import org.libprunus.ai.request.NamedValue
import org.libprunus.core.bytes.Bytes
import org.libprunus.json.JsonString
import spock.lang.Specification

class ResponsesMediaIntegrationSpec extends Specification {
    private static final byte[] PNG_HEADER = [0x89, 0x50, 0x4e, 0x47] as byte[]
    private static final String PNG_BASE64 = 'iVBORw=='
    private static final byte[] PDF_HEADER = '%PDF'.getBytes('US-ASCII')
    private static final String PDF_BASE64 = 'JVBERg=='

    private static Bytes sha256(byte[] content) {
        Bytes.copyOf(MessageDigest.getInstance('SHA-256').digest(content))
    }

    private static InlineMedia media(String mime, byte[] content, byte[] identified = content) {
        InlineMedia.builder().type(new MediaType(mime)).content(Bytes.copyOf(content)).contentHash(sha256(identified)).build()
    }

    private static Map parse(prepared) {
        new JsonSlurper().parse(prepared.request().body().toArray()) as Map
    }

    def "qualified inline media travels as its exact base64 data URL in the registered request position"() {
        when:
        def body = parse(prepare(mediaKinds:[MediaKind.PNG, MediaKind.PDF], versionContext:[new NamedValue('entry', new JsonString('Café'))],
            shared:[new NamedValue('entry', new JsonString('Café'))],
            media:[media('image/png', PNG_HEADER), media('application/pdf', PDF_HEADER)]))

        then:
        verifyAll {
            body.input*.role == ['developer', 'user', 'user', 'user', 'user']
            body.input[2].content == [[type:'input_image', image_url:'data:image/png;base64,' + PNG_BASE64]]
            body.input[3].content == [[type:'input_file', filename:'media-2.pdf', file_data:'data:application/pdf;base64,' + PDF_BASE64]]
            !body.input.any { item -> item.content.any { part -> part.containsKey('file_id') || part.image_url?.startsWith('http') } }
        }
    }

    def "a JPEG is sent as an image part when the registration qualifies it"() {
        when:
        def body = parse(prepare(mediaKinds:[MediaKind.JPEG], media:[media('image/jpeg', [0xff, 0xd8, 0xff] as byte[])]))

        then:
        body.input[1].content == [[type:'input_image', image_url:'data:image/jpeg;base64,/9j/']]
    }

    def "the actual encoded media must fit the request budget"() {
        given:
        def large = new byte[3000]
        Arrays.fill(large, (byte) 0x41)
        def items = [media('image/png', PNG_HEADER), media('image/png', large), media('image/png', large)]

        when:
        def prepared = prepare(mediaKinds:[MediaKind.PNG], media:items, budget:6000)

        then:
        verifyAll {
            tooLarge(prepared)
            !(prepared instanceof ResponsesRequest.Prepared)
        }
    }

    def "a request holding media freezes at its exact encoded byte count and refuses one byte less"() {
        given:
        def options = [mediaKinds:[MediaKind.PNG], media:[media('image/png', PNG_HEADER)]]
        def original = prepare(options).request().body()

        when:
        def exact = prepare(options + [budget:original.size()]).request().body()

        then:
        exact == original

        when:
        def refused = prepare(options + [budget:original.size() - 1])

        then:
        tooLarge(refused)
    }
}
