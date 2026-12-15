package org.libprunus.document.link;

/** The destination has already passed the format's protocol and encoding rules. */
@FunctionalInterface
public interface LinkDecision {
    LinkDecision ALLOW = target -> Result.ALLOW;

    Result decide(String target);

    enum Result {
        ALLOW,
        LABEL_ONLY
    }
}
