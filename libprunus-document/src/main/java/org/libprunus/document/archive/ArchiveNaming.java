package org.libprunus.document.archive;

public sealed interface ArchiveNaming {
    record Named(ArchiveNames.Batch batch) implements ArchiveNaming {}

    record Refused(ZipRefusal reason) implements ArchiveNaming {}

    record Cancelled() implements ArchiveNaming {}
}
