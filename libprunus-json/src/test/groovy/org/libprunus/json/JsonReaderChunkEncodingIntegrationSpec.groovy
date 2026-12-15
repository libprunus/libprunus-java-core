package org.libprunus.json

import static org.libprunus.json.fixture.JsonReaderFixture.ENCODING_CHUNK_SIZES
import static org.libprunus.json.fixture.JsonReaderFixture.ROOMY
import static org.libprunus.json.fixture.JsonReaderFixture.bytesOf
import static org.libprunus.json.fixture.JsonReaderFixture.drain
import static org.libprunus.json.fixture.JsonReaderFixture.tokensOf
import static org.libprunus.json.fixture.JsonReaderFixture.utf8

import spock.lang.Specification

class JsonReaderChunkEncodingIntegrationSpec extends Specification {

    def "a UTF-8 object delivers its member name and value in #chunkSize byte chunks"() {
        given:
        def content = utf8('{"é":"😀"}')
        def expectedTokens = [JsonToken.START_OBJECT, JsonToken.MEMBER_NAME, JsonToken.STRING, JsonToken.END_OBJECT]
        def reader = JsonReader.fromChunks(RecordingChunkSource.splitEvery(content, chunkSize), bytesOf(content), ROOMY)

        when:
        def seen = drain(reader.cursor())
        def result = reader.finish()

        then:
        verifyAll {
            seen.size() == expectedTokens.size() && !seen.isEmpty()
            tokensOf(seen) == expectedTokens
            seen[1].text == 'é'
            seen[2].text == '😀'
            result == new JsonReadResult.Accepted()
        }

        where:
        chunkSize << ENCODING_CHUNK_SIZES
    }
}
