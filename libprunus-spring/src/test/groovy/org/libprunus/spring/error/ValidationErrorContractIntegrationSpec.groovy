package org.libprunus.spring.error

import org.libprunus.spring.error.fixture.ValidationFixture
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.http.MediaType
import org.springframework.http.ProblemDetail
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClient.RequestHeadersSpec
import org.springframework.web.client.RestClientResponseException
import spock.lang.Shared
import spock.lang.Specification

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, classes = ValidationFixture.App)
class ValidationErrorContractIntegrationSpec extends Specification {

    @Value('${local.server.port}')
    int port

    @Shared private RestClient client = RestClient.create()

    def "a rejected @Valid body reports each field violation with a JSON Pointer source and never echoes the value"() {
        given:
        RestClientResponseException failure = null

        when:
        try {
            client.post()
                    .uri("http://localhost:${port}/validate/body")
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body('{"name":"TOOLONG"}')
                    .retrieve()
                    .body(String)
        } catch (RestClientResponseException ex) {
            failure = ex
        }

        then:
        failure.statusCode.value() == 400
        def errors = failure.getResponseBodyAs(ProblemDetail).properties.get("errors") as List
        errors.size() == 1
        errors.first().source == [pointer: "/name"]

        and: "the detail is the constraint message resolved end-to-end through the message source"
        errors.first().detail == "name must be 3 characters or fewer"

        and: "the entry stays closed to detail and source, never echoing the rejected value"
        errors.first().keySet() == ["detail", "source"] as Set
        !(errors.first().detail as String).contains("TOOLONG")
    }

    def "a violated map entry escapes a reserved character in its key instead of splitting it into extra path segments"() {
        given:
        RestClientResponseException failure = null

        when:
        try {
            client.post()
                    .uri("http://localhost:${port}/validate/attributes")
                    .contentType(MediaType.APPLICATION_JSON)
                    .accept(MediaType.APPLICATION_JSON)
                    .body('{"attrs":{"cost/center":"TOOLONG"}}')
                    .retrieve()
                    .body(String)
        } catch (RestClientResponseException ex) {
            failure = ex
        }

        then:
        failure.statusCode.value() == 400
        def errors = failure.getResponseBodyAs(ProblemDetail).properties.get("errors") as List
        errors.size() == 1
        errors.first().source == [pointer: "/attrs/cost~1center"]

        and: "the pointer a nested object would have produced is never emitted for a keyed one"
        errors.first().source != [pointer: "/attrs/cost/center"]
    }

    def "a rejected method-level argument reports parameter or header as its source and never echoes the value"() {
        given:
        RestClientResponseException failure = null

        when:
        try {
            preparation.prepare(client.get().uri("http://localhost:${port}${uri}"))
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(String)
        } catch (RestClientResponseException ex) {
            failure = ex
        }

        then:
        failure.statusCode.value() == 400
        def errors = failure.getResponseBodyAs(ProblemDetail).properties.get("errors") as List
        errors.size() == 1
        errors.first().source == expectedSource

        and: "the entry stays closed to detail and source, never echoing the rejected value"
        errors.first().keySet() == ["detail", "source"] as Set
        !(errors.first().detail as String).contains("TOOLONG")

        where:
        uri                            | preparation                  || expectedSource
        "/validate/param?q=TOOLONG"    | RequestPreparation.UNCHANGED || [parameter: "q"]
        "/validate/path/TOOLONG"       | RequestPreparation.UNCHANGED || [parameter: "id"]
        "/validate/named-path/TOOLONG" | RequestPreparation.UNCHANGED || [parameter: "seg"]
        "/validate/header"             | RequestPreparation.HEADER    || [header: "X-Tenant"]
    }

    def "a method mixing a scalar constraint with a @Valid object reports both a parameter and a pointer source"() {
        given:
        RestClientResponseException failure = null

        when:
        try {
            client.get()
                    .uri("http://localhost:${port}/validate/mixed?page=0&name=TOOLONG")
                    .accept(MediaType.APPLICATION_JSON)
                    .retrieve()
                    .body(String)
        } catch (RestClientResponseException ex) {
            failure = ex
        }

        then:
        failure.statusCode.value() == 400
        def errors = failure.getResponseBodyAs(ProblemDetail).properties.get("errors") as List
        errors.size() == 2

        and: "the scalar parameter violation surfaces under source.parameter"
        errors.any { it.source == [parameter: "page"] }

        and: "the nested @Valid object violation surfaces under source.pointer"
        errors.any { it.source == [pointer: "/name"] }

        and: "no entry echoes the rejected value"
        errors.every { !(it.detail as String).contains("TOOLONG") }
    }

    private enum RequestPreparation {
        UNCHANGED {
            RequestHeadersSpec<?> prepare(RequestHeadersSpec<?> request) { request }
        },
        HEADER {
            RequestHeadersSpec<?> prepare(RequestHeadersSpec<?> request) {
                request.header("X-Tenant", "TOOLONG")
            }
        }

        abstract RequestHeadersSpec<?> prepare(RequestHeadersSpec<?> request)
    }
}
