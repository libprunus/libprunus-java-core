package org.libprunus.document.archive;

public sealed interface ZipResult {
    record Written(long outputBytes) implements ZipResult {}

    record Refused(ZipRefusal reason) implements ZipResult {}

    record Cancelled() implements ZipResult {}
}
