package org.libprunus.document.template.syntax;

import java.util.List;

public sealed interface TemplateNode {
    record Literal(String text) implements TemplateNode {}

    record Field(String name, int offset) implements TemplateNode {}

    record ListPrototype(String name, List<TemplateNode> body, boolean finalLine) implements TemplateNode {}

    record Repeat(String name, int offset, List<TemplateNode> body) implements TemplateNode {}
}
