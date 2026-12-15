package org.libprunus.document.word.body;

import org.jspecify.annotations.Nullable;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.document.word.body.BodyTraversal.Item;
import org.w3c.dom.Element;

@NotApi
public final class WordBodyChoices {
    public static final String COMPATIBILITY_NAMESPACE = "http://schemas.openxmlformats.org/markup-compatibility/2006";

    private WordBodyChoices() {}

    /** The branch of an alternate-content element that a reader supporting the main namespace takes, if any. */
    @Nullable
    public static Element alternateBranch(Element alternate) {
        try {
            return new BodyTraversal(WordBodyLimits.builder().build())
                    .branch(new Item(alternate, 0))
                    .element();
        } catch (BodyTraversal.Stopped unsupported) {
            return null;
        }
    }
}
