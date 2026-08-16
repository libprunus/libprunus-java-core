package org.libprunus.spring.error

import org.springframework.boot.web.error.ErrorAttributeOptions
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.web.context.request.ServletWebRequest
import spock.lang.Specification

class CodeStampingErrorAttributesSpec extends Specification {

    private final CodeStampingErrorAttributes errorAttributes = new CodeStampingErrorAttributes()

    def "stamps the status-derived code while leaving Boot's own attributes intact"() {
        given:
        def request = new MockHttpServletRequest()
        request.setAttribute("jakarta.servlet.error.status_code", statusCode)
        def webRequest = new ServletWebRequest(request)

        when:
        def attributes = errorAttributes.getErrorAttributes(webRequest, ErrorAttributeOptions.defaults())

        then:
        attributes.get("code") == code
        attributes.get("status") == statusCode

        and: "Boot's own attributes are left intact"
        attributes.get("timestamp") != null

        where:
        statusCode || code
        404        || "NOT_FOUND"
        599        || "599"
        0          || "0"
    }
}
