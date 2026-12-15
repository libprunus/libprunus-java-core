package org.libprunus.ai.openai.responses

import groovy.json.JsonSlurper
import org.libprunus.ai.request.SearchRequest
import org.libprunus.ai.search.DomainName
import org.libprunus.ai.search.SearchDomains
import org.libprunus.ai.search.SearchMode
import org.libprunus.json.JsonObject
import org.libprunus.json.JsonOutput
import org.libprunus.json.JsonWriter
import spock.lang.Specification

class ResponsesSearchSpec extends Specification {
    private static final int MAXIMUM_BYTES = 1024

    def 'offline search emits its bounded authorized domain selection and requests source evidence'() {
        given:
        def tools = []
        def fields = new ResponsesCountInput.Writer(ResponsesCountInput.Shape.PROJECTED)
        def request = new SearchRequest.OnDemand(SearchMode.OFFLINE, named(selected))

        when:
        ResponsesSearch.append(request, tools, fields)

        then:
        tools.size() == 1
        verifyAll {
            json(tools.first()) == [type: 'web_search', external_web_access: false, filters: [allowed_domains: [selected]]]
            json(fields.create()) == [include: ['web_search_call.action.sources']]
        }

        where:
        selected << ['example.org', 'catalog.example.org']
    }

    private static Map json(JsonObject value) {
        def output = JsonWriter.canonical(value, MAXIMUM_BYTES, JsonOutput.bytes(MAXIMUM_BYTES))
        new JsonSlurper().parse(output.utf8().toArray()) as Map
    }

    private static SearchDomains.Named named(String domain) {
        new SearchDomains.Named([new DomainName(domain)])
    }
}
