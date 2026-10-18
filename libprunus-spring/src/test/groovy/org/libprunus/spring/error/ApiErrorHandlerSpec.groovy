package org.libprunus.spring.error

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import java.util.Locale
import org.libprunus.core.error.ApiErrorException
import org.libprunus.core.error.ErrorCategory
import org.libprunus.core.error.ErrorCode
import org.slf4j.LoggerFactory
import org.springframework.context.support.DefaultMessageSourceResolvable
import org.springframework.context.support.StaticMessageSource
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.ProblemDetail
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.validation.FieldError
import org.springframework.validation.ObjectError
import org.springframework.web.ErrorResponseException
import org.springframework.web.context.request.ServletWebRequest
import spock.lang.Specification

class ApiErrorHandlerSpec extends Specification {

    private final ApiErrorHandler handler = new ApiErrorHandler()
    private final ServletWebRequest request = new ServletWebRequest(new MockHttpServletRequest())

    def "handleApiError logs a 5xx mapping at ERROR and attaches the originating cause"() {
        given:
        def logger = LoggerFactory.getLogger(ApiErrorHandler) as Logger
        def appender = new ListAppender<ILoggingEvent>()
        appender.start()
        logger.addAppender(appender)
        def exception = new ApiErrorException(
                SampleError.OUTAGE, "service down", new IllegalStateException("internal cause secret"))

        when:
        handler.handleApiError(exception, request)

        then:
        def errorEvents = appender.list.findAll { it.level == Level.ERROR }
        errorEvents.size() == 1
        errorEvents.first().formattedMessage.contains("OUTAGE")
        errorEvents.first().throwableProxy.cause.message == "internal cause secret"

        cleanup:
        logger.detachAppender(appender)
    }

    def "handleApiError stays silent for a 4xx client category, logging nothing at ERROR"() {
        given:
        def logger = LoggerFactory.getLogger(ApiErrorHandler) as Logger
        def appender = new ListAppender<ILoggingEvent>()
        appender.start()
        logger.addAppender(appender)
        def exception = new ApiErrorException(SampleError.MISSING, "order 42 not found")

        when:
        handler.handleApiError(exception, request)

        then:
        appender.list.findAll { it.level == Level.ERROR }.isEmpty()

        cleanup:
        logger.detachAppender(appender)
    }

    def "handleApiError localizes the detail through the message source keyed by problemDetail plus code"() {
        given:
        def messages = new StaticMessageSource()
        messages.addMessage("problemDetail.MISSING", Locale.default, "Localized not-found text")
        handler.messageSource = messages
        def exception = new ApiErrorException(SampleError.MISSING, "raw fallback message")

        when:
        def problem = handler.handleApiError(exception, request).body as ProblemDetail

        then:
        problem.status == 404
        problem.detail == "Localized not-found text"

        and: "the stable code still rides alongside the localized detail"
        problem.properties.get("code") == "MISSING"
    }

    def "handleApiError falls back to the exception message when no message source resolves the code"() {
        given:
        def exception = new ApiErrorException(SampleError.MISSING, "human readable fallback")

        when:
        def problem = handler.handleApiError(exception, request).body as ProblemDetail

        then:
        problem.status == 404
        problem.detail == "human readable fallback"

        and: "the fallback path still carries the stable code"
        problem.properties.get("code") == "MISSING"
    }

    def "handleUnexpected logs the generic INTERNAL fallback at ERROR with the original cause"() {
        given:
        def logger = LoggerFactory.getLogger(ApiErrorHandler) as Logger
        def appender = new ListAppender<ILoggingEvent>()
        appender.start()
        logger.addAppender(appender)
        def exception = new IllegalStateException("internal secret diagnostics")

        when:
        def problem = handler.handleUnexpected(exception, request).body as ProblemDetail

        then:
        def errorEvents = appender.list.findAll { it.level == Level.ERROR }
        errorEvents.size() == 1
        errorEvents.first().throwableProxy.message == "internal secret diagnostics"

        and: "the body is the generic INTERNAL problem, never leaking the internal message"
        problem.status == 500
        problem.properties.get("code") == "INTERNAL"
        problem.detail != "internal secret diagnostics"

        cleanup:
        logger.detachAppender(appender)
    }

    def "a built-in exception whose ProblemDetail the framework materializes receives a status-derived code"() {
        when: "the framework path: body is null and materialized inside handleExceptionInternal"
        def response = handler.handleExceptionInternal(
                new ErrorResponseException(HttpStatus.NOT_FOUND), null, new HttpHeaders(), HttpStatus.NOT_FOUND, request)

        then:
        (response.body as ProblemDetail).properties.get("code") == "NOT_FOUND"
    }

    def "createResponseEntity leaves an already-coded ProblemDetail's code untouched"() {
        given:
        def problem = ProblemDetail.forStatus(HttpStatus.NOT_FOUND)
        problem.setProperty("code", "ORDER_NOT_FOUND")

        when:
        handler.createResponseEntity(problem, new HttpHeaders(), HttpStatus.NOT_FOUND, request)

        then:
        problem.properties.get("code") == "ORDER_NOT_FOUND"
    }

    def "createResponseEntity derives a code when the ProblemDetail has other properties but none named code"() {
        given:
        def problem = ProblemDetail.forStatus(HttpStatus.NOT_FOUND)
        problem.setProperty("instanceId", "abc")

        when:
        handler.createResponseEntity(problem, new HttpHeaders(), HttpStatus.NOT_FOUND, request)

        then:
        problem.properties.get("code") == "NOT_FOUND"
        problem.properties.get("instanceId") == "abc"
    }

    def "createResponseEntity passes a non-ProblemDetail body through untouched, stamping no code"() {
        given:
        def body = "not a problem detail"

        when:
        def response = handler.createResponseEntity(body, new HttpHeaders(), HttpStatus.INTERNAL_SERVER_ERROR, request)

        then:
        response.body.is(body)

        and: "a non-ProblemDetail body is never coerced into a ProblemDetail"
        !(response.body instanceof ProblemDetail)
    }

    def "httpStatusFor maps every error category to its canonical HTTP status"() {
        expect:
        ApiErrorHandler.httpStatusFor(category) == status

        where:
        category                          || status
        ErrorCategory.INVALID_ARGUMENT    || HttpStatus.BAD_REQUEST
        ErrorCategory.FAILED_PRECONDITION || HttpStatus.BAD_REQUEST
        ErrorCategory.UNAUTHENTICATED     || HttpStatus.UNAUTHORIZED
        ErrorCategory.PERMISSION_DENIED   || HttpStatus.FORBIDDEN
        ErrorCategory.NOT_FOUND           || HttpStatus.NOT_FOUND
        ErrorCategory.CONFLICT            || HttpStatus.CONFLICT
        ErrorCategory.RESOURCE_EXHAUSTED  || HttpStatus.TOO_MANY_REQUESTS
        ErrorCategory.UNAVAILABLE         || HttpStatus.SERVICE_UNAVAILABLE
        ErrorCategory.INTERNAL            || HttpStatus.INTERNAL_SERVER_ERROR
    }

    def "resolveMessage resolves through the message source when one is configured"() {
        given:
        def messages = new StaticMessageSource()
        messages.addMessage("validation.tooLong", Locale.default, "Resolved via message source")
        handler.messageSource = messages
        def resolvable = new DefaultMessageSourceResolvable(["validation.tooLong"] as String[], "ignored default")

        expect:
        handler.resolveMessage(resolvable) == "Resolved via message source"
    }

    def "resolveMessage falls back to the resolvable default, or empty string when the default is absent"() {
        expect:
        handler.resolveMessage(resolvable) == expected

        where:
        resolvable                                                                 || expected
        new DefaultMessageSourceResolvable(["missing"] as String[], "the default") || "the default"
        new DefaultMessageSourceResolvable(["missing"] as String[], (String) null) || ""
    }

    def "resolveMessage swallows NoSuchMessageException when a configured source cannot resolve a defaultless code"() {
        given:
        handler.messageSource = new StaticMessageSource()
        def resolvable = new DefaultMessageSourceResolvable(["absent.code"] as String[], (String) null)

        expect:
        handler.resolveMessage(resolvable) == ""
    }

    def "pointer converts a bean-validation field path into a bare RFC 6901 JSON Pointer, taking a bracketed map key whole and escaping only the two characters the syntax reserves"() {
        expect:
        ApiErrorHandler.pointer(field) == pointer

        where:
        field            || pointer
        "name"           || "/name"
        "address.city"   || "/address/city"
        "items[0]"       || "/items/0"
        "items[0].sku"   || "/items/0/sku"
        "attrs[a.b]"     || "/attrs/a.b"
        "attrs[a/b]"     || "/attrs/a~1b"
        "attrs[a~b]"     || "/attrs/a~0b"
        "attrs[a/b~c]"   || "/attrs/a~1b~0c"
        "attrs[a[b]"     || "/attrs/a[b"
        "attrs[]"        || "/attrs/"
        "attrs[100% up]" || "/attrs/100% up"
        "attrs[k].leaf"  || "/attrs/k/leaf"
    }

    def "error maps a field error to a detail with a JSON Pointer source"() {
        given:
        def fieldError = new FieldError("orderForm", "name", "must not be blank")

        expect:
        handler.error(fieldError) == [detail: "must not be blank", source: [pointer: "/name"]]
    }

    def "error maps a global object error to a sourceless detail entry"() {
        given:
        def objectError = new ObjectError("orderForm", "start must precede end")

        expect:
        handler.error(objectError) == [detail: "start must precede end"]
    }

    enum SampleError implements ErrorCode {
        MISSING(ErrorCategory.NOT_FOUND),
        OUTAGE(ErrorCategory.UNAVAILABLE)

        private final ErrorCategory category

        SampleError(ErrorCategory category) { this.category = category }

        @Override
        String code() { name() }

        @Override
        ErrorCategory category() { this.category }
    }
}
