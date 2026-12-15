package org.libprunus.ai.request.fixture

import static org.libprunus.ai.request.fixture.RequestTestData.utf8

import org.libprunus.json.JsonLimits
import org.libprunus.json.JsonMember
import org.libprunus.json.JsonObject
import org.libprunus.json.JsonReadResult
import org.libprunus.json.JsonReader
import org.libprunus.json.JsonString
import org.libprunus.json.JsonToken

final class StringSchemaReader {
    static JsonObject read(String source) {
        def reader = JsonReader.open(utf8(source), new JsonLimits(256, 1))
        def cursor = reader.cursor()
        assert cursor.next() && cursor.token() == JsonToken.START_OBJECT
        def members = []
        while (cursor.next() && cursor.token() == JsonToken.MEMBER_NAME) {
            def name = cursor.text()
            assert cursor.next() && cursor.token() == JsonToken.STRING
            members.add(new JsonMember(name, new JsonString(cursor.text())))
        }
        assert cursor.token() == JsonToken.END_OBJECT
        assert reader.finish() instanceof JsonReadResult.Accepted
        new JsonObject(members)
    }
}
