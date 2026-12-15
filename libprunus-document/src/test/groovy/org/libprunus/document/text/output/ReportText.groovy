package org.libprunus.document.text.output

import org.libprunus.document.rendering.RenderKind
import org.libprunus.document.template.TemplateContract.TemplateSyntax
import org.libprunus.document.template.mapping.HiddenText
import org.libprunus.document.template.mapping.ValueTree
import org.libprunus.document.template.syntax.ValuePosition
import org.libprunus.document.text.preparation.TextPreparationAllowance
import org.libprunus.document.text.report.FrozenReportSection
import org.libprunus.json.JsonObject

final class ReportText {
    static final HiddenText HIDDEN = new HiddenText('en', '1', 'Cannot view')
    static final TextLimits LIMITS = TextLimits.builder().build()
    static final TextPreparationAllowance ALLOWANCE = TextPreparationAllowance.builder().build()
    static final ValueTree EMPTY = ValueTree.builder(new JsonObject([])).build()

    static TextTemplate template(String source) {
        new TextTemplate(source, TemplateSyntax.SCALAR_LIST)
    }

    static TextRequest.Builder layout(String source, int ordinal) {
        TextRequest.layout().template(template(source)).tree(EMPTY).hiddenText(HIDDEN).reportSectionOrdinal(ordinal)
    }

    static TextRequest.Builder main(String source, TextOutputKind output) {
        TextRequest.builder().template(template(source)).output(output).tree(EMPTY)
    }

    static FrozenReportSection.Word freezeForWord(String source, int ordinal) {
        def prepared = TextTemplates.prepare(layout(source, ordinal).build()).prepared()
        prepared.takeReportSection(PreparedText.ReportFormat.WORD, ALLOWANCE).section()
    }

    static TextFill renderPlainFields(String source) {
        def field = new TextTemplates.ReportField.Visible(
                'Site', ValuePosition.ROOT, RenderKind.MARKDOWN, source, Optional.empty())
        def member = LIMITS.newMemberBudget()
        def fields = TextTemplates.prepareReportFields(4, [field], HIDDEN, LIMITS, { false }, ALLOWANCE, member).prepared()
        def section = fields.takeReportSection(PreparedText.ReportFormat.PLAIN_TEXT, ALLOWANCE).section()
        def request = main('Body', TextOutputKind.PLAIN_TEXT).reportSections([new TextRequest.ReportSection(4, section)]).build()
        TextTemplates.prepare(request, ALLOWANCE, member).prepared().fill()
    }
}
