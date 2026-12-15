package org.libprunus.document.word.template

import org.libprunus.document.word.fixture.BaseTemplates
import org.libprunus.document.word.fixture.OutputPackage
import org.libprunus.document.word.template.fixture.FillRun
import spock.lang.Specification

class WordPackageResidueIntegrationSpec extends Specification {
    def 'the base with metadata carries a thumbnail core properties custom properties and an attached template'() {
        given:
        byte[] base = BaseTemplates.withMetadata('Draft')

        expect:
        verifyAll {
            OutputPackage.entryNames(base).any { it.contains('thumbnail') }
            OutputPackage.relationshipsOfType(base, BaseTemplates.ATTACHED_TEMPLATE_RELATIONSHIP)*.target == [BaseTemplates.TEMPLATE_TARGET]
            OutputPackage.metadata(base).creator == BaseTemplates.AUTHOR
            OutputPackage.metadata(base).customCount == 1
            OutputPackage.metadata(base).company == BaseTemplates.COMPANY
            OutputPackage.metadata(base).hyperlinkBase == 'https://example.com/base/'
            OutputPackage.metadata(base).language == 'en-GB'
            OutputPackage.metadata(base).contentStatus == 'Final draft'
            OutputPackage.metadata(base).identifier == 'urn:draft:1'
            OutputPackage.metadata(base).version == '9.9'
            OutputPackage.metadata(base).contentType == 'Draft memo'
            OutputPackage.metadata(base).lastPrinted != null
            OutputPackage.metadata(base).application == BaseTemplates.APPLICATION
            OutputPackage.metadata(base).appVersion == '16.4321'
            OutputPackage.metadata(base).pages == 12
            OutputPackage.metadata(base).words == 3456
            OutputPackage.metadata(base).titlesOfParts
            BaseTemplates.PLANTED_TEXTS.every { OutputPackage.allText(base).contains(it) }
        }
    }

    def 'a fill keeps the metadata of its template'() {
        given:
        byte[] template = BaseTemplates.withMetadata('Dear {{name}}', false)

        when:
        FillRun run = FillRun.of(template, [name: 'Nora'])

        then:
        verifyAll {
            run.result instanceof WordFill.Filled
            run.readback().bodyTexts() == ['Dear Nora']
            OutputPackage.metadata(run.bytes) == OutputPackage.metadata(template)
            OutputPackage.metadata(run.bytes).application == BaseTemplates.APPLICATION
            OutputPackage.metadata(run.bytes).titlesOfParts
            BaseTemplates.PLANTED_TEXTS.every { OutputPackage.allText(run.bytes).contains(it) }
        }
    }

    def 'the base carries zip members that no relationship reaches'() {
        given:
        byte[] base = BaseTemplates.withOrphanMembers('Dear {{name}}')

        expect:
        verifyAll {
            OutputPackage.entryNames(base).containsAll([BaseTemplates.ORPHAN_IMAGE, BaseTemplates.ORPHAN_XML])
            OutputPackage.unresolvedTargets(base).isEmpty()
        }
    }

    def 'a fill keeps the members of its template that no relationship reaches unchanged'() {
        given:
        byte[] template = BaseTemplates.withOrphanMembers('Dear {{name}}')

        when:
        FillRun run = FillRun.of(template, [name: 'Nora'])

        then:
        verifyAll {
            run.result instanceof WordFill.Filled
            run.readback().bodyTexts() == ['Dear Nora']
            OutputPackage.entryBytes(run.bytes, BaseTemplates.ORPHAN_IMAGE) == OutputPackage.entryBytes(template, BaseTemplates.ORPHAN_IMAGE)
            OutputPackage.entryBytes(run.bytes, BaseTemplates.ORPHAN_XML) == OutputPackage.entryBytes(template, BaseTemplates.ORPHAN_XML)
            OutputPackage.entryBytes(run.bytes, BaseTemplates.ORPHAN_IMAGE) != null
            OutputPackage.unresolvedTargets(run.bytes).isEmpty()
        }
    }
}
