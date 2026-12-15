package org.libprunus.spring.error;

import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.web.error.ErrorAttributeOptions;
import org.springframework.boot.webmvc.error.DefaultErrorAttributes;
import org.springframework.web.context.request.WebRequest;

/**
 * Adds the same stable {@code code} that {@link ApiErrorHandler} stamps to Boot's {@code /error}
 * attributes, so exceptions that bypass the dispatcher (thrown in a filter, or committed as a raw
 * error status) still carry it. Only {@code code} is added; every other Boot attribute is left
 * untouched, so the Whitelabel error page renders unchanged.
 */
public class CodeStampingErrorAttributes extends DefaultErrorAttributes {
    public CodeStampingErrorAttributes() {}

    @Override
    public Map<String, @Nullable Object> getErrorAttributes(WebRequest request, ErrorAttributeOptions options) {
        Map<String, @Nullable Object> attributes = super.getErrorAttributes(request, options);
        if (attributes.get("status") instanceof Integer status) {
            attributes.putIfAbsent(StatusErrorCode.PROPERTY, StatusErrorCode.forStatus(status));
        }
        return attributes;
    }
}
