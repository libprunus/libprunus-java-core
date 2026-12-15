package org.libprunus.ai.request;

@FunctionalInterface
public interface RequestAnnotator {

    RequestAnnotation annotate(CallRequest request);

    static RequestAnnotator none() {
        return request -> RequestAnnotation.EMPTY;
    }
}
