package org.libprunus.document.markdown;

import org.libprunus.document.rendering.MarkdownRefusal;

@MarkdownInternal
public sealed interface MarkdownParse {
    record Parsed(MarkdownTree tree) implements MarkdownParse {}

    record Refused(MarkdownRefusal reason) implements MarkdownParse {}
}
