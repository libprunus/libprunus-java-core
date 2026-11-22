package org.libprunus.document.template;

import java.util.List;

sealed interface TemplateNode {
    record Literal(String text) implements TemplateNode {}

    record Field(String name) implements TemplateNode {}

    record Repeat(String name, List<TemplateNode> body) implements TemplateNode {}
}
