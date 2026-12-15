package org.libprunus.document.markdown.fixture

import org.commonmark.node.Heading
import org.commonmark.node.Node

final class VisitCountingHeading extends Heading {
    private int visits

    VisitCountingHeading(Heading original) {
        setLevel(original.level)
        setSourceSpans(original.sourceSpans)
        original.insertBefore(this)
        while (original.firstChild != null) {
            appendChild(original.firstChild)
        }
        original.unlink()
    }

    @Override
    Node getFirstChild() {
        visits++
        super.getFirstChild()
    }

    int visits() {
        visits
    }
}
