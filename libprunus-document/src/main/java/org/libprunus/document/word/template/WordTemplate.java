package org.libprunus.document.word.template;

import java.io.InputStream;
import java.util.Objects;
import org.libprunus.document.template.TemplateContract.TemplateSyntax;

record WordTemplate(InputStream content, TemplateSyntax syntax) {
    public WordTemplate {
        Objects.requireNonNull(content);
        Objects.requireNonNull(syntax);
    }
}
