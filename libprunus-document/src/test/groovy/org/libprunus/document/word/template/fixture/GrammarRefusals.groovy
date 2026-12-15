package org.libprunus.document.word.template.fixture

import static org.libprunus.document.template.TemplateRefusal.CONFLICTING_FIELD
import static org.libprunus.document.template.TemplateRefusal.EMPTY_NAME
import static org.libprunus.document.template.TemplateRefusal.INVALID_NAME_CHARACTER
import static org.libprunus.document.template.TemplateRefusal.MISMATCHED_PART_END
import static org.libprunus.document.template.TemplateRefusal.NAME_TOO_LONG
import static org.libprunus.document.template.TemplateRefusal.NESTED_PART
import static org.libprunus.document.template.TemplateRefusal.RESERVED_LIST_SUFFIX
import static org.libprunus.document.template.TemplateRefusal.SCALAR_LIST_IN_PART
import static org.libprunus.document.template.TemplateRefusal.UNCLOSED_MARKER
import static org.libprunus.document.template.TemplateRefusal.UNCLOSED_PART
import static org.libprunus.document.template.TemplateRefusal.UNEXPECTED_PART_END
import static org.libprunus.document.template.fixture.NameLimit.LONGEST_NAME

import org.libprunus.document.template.TemplateRefusal

final class GrammarRefusals {
    static final Map<TemplateRefusal, Map<String, Object>> BY_REASON = [
        (EMPTY_NAME)            : [paragraphs: ['a', '{{ }}'], paragraph: 2],
        (NAME_TOO_LONG)         : [paragraphs: ['a', '{{' + 'a' * (LONGEST_NAME + 1) + '}}'], paragraph: 2],
        (INVALID_NAME_CHARACTER): [paragraphs: ['a', 'x {{a{b}}'], paragraph: 2],
        (UNCLOSED_MARKER)       : [paragraphs: ['a', 'b', 'tail {{name'], paragraph: 3],
        (UNCLOSED_PART)         : [paragraphs: ['a', '{{#batch}}', '{{name}}', 'z'], paragraph: 2],
        (UNEXPECTED_PART_END)   : [paragraphs: ['a', '{{/batch}}'], paragraph: 2],
        (MISMATCHED_PART_END)   : [paragraphs: ['a', '{{#batch}}', '{{/row}}'], paragraph: 3],
        (NESTED_PART)           : [paragraphs: ['{{#batch}}', 'x', '{{#row}}', '{{/row}}', '{{/batch}}'], paragraph: 3],
        (CONFLICTING_FIELD)     : [paragraphs: ['{{group}}', '{{#group}}', 'a', '{{/group}}'], paragraph: 2],
        (SCALAR_LIST_IN_PART)   : [paragraphs: ['{{#batch}}', '{{group[]}}', '{{/batch}}'], paragraph: 2],
        (RESERVED_LIST_SUFFIX)  : [paragraphs: ['a', '{{/group[]}}'], paragraph: 2]]

    static final Map<TemplateRefusal, Map<String, Object>> PADDED = [
        (UNCLOSED_PART)      : [paragraphs: ['a', '{{#  batch  }}', '{{name}}'], paragraph: 2],
        (UNEXPECTED_PART_END): [paragraphs: ['a', '{{/ batch }}'], paragraph: 2],
        (MISMATCHED_PART_END): [paragraphs: ['{{# batch }}', '{{/  row  }}'], paragraph: 2],
        (NESTED_PART)        : [paragraphs: ['{{#  batch }}', '{{# row  }}'], paragraph: 2],
        (CONFLICTING_FIELD)  : [paragraphs: ['{{ group }}', '{{#  group  }}', '{{/group}}'], paragraph: 2]]

    static boolean usesScalarLists(TemplateRefusal reason) {
        reason in [SCALAR_LIST_IN_PART, RESERVED_LIST_SUFFIX]
    }

    private GrammarRefusals() {}
}
