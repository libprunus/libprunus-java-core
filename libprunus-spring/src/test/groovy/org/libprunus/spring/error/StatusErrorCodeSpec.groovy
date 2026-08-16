package org.libprunus.spring.error

import org.springframework.http.HttpStatus
import org.springframework.http.HttpStatusCode
import spock.lang.Specification

class StatusErrorCodeSpec extends Specification {

    def "forStatus uses the status reason name, falling back to the numeric value for non-standard codes"() {
        expect:
        StatusErrorCode.forStatus(statusCode) == code

        where:
        statusCode                  || code
        HttpStatus.NOT_FOUND        || "NOT_FOUND"
        HttpStatus.BAD_REQUEST      || "BAD_REQUEST"
        HttpStatusCode.valueOf(599) || "599"
    }

    def "forStatus on a raw int tolerates out-of-range values instead of throwing"() {
        expect:
        StatusErrorCode.forStatus(statusCode) == code

        where:
        statusCode || code
        404        || "NOT_FOUND"
        0          || "0"
        1000       || "1000"
    }
}
