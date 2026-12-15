package org.libprunus.document.text.output;

import java.util.Objects;
import org.libprunus.document.template.TemplateContract.TemplateSyntax;

record TextTemplate(String source, TemplateSyntax syntax) {
    public TextTemplate {
        Objects.requireNonNull(source);
        Objects.requireNonNull(syntax);
    }
}
