package org.libprunus.buildguard.rule;

@FunctionalInterface
public interface FindingSink {

    void report(Finding finding);
}
