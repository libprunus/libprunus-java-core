package org.libprunus.document.template

import spock.lang.Specification

class TemplateValueSpec extends Specification {
    def 'an empty visible value is a different value from a hidden one'() {
        expect:
        verifyAll {
            empty != new TemplateValue.Scalar.Hidden()
            !(empty instanceof TemplateValue.Scalar.Hidden)
            new TemplateValue.Scalar.Hidden() == new TemplateValue.Scalar.Hidden()
        }

        where:
        empty << [new TemplateValue.Text(''), new TemplateValue.Markdown(''), new TemplateValue.ScalarList([]),
                  new TemplateValue.Part([])]
    }

    def 'a null text value is refused'() {
        when:
        new TemplateValue.Text(null)

        then:
        thrown(NullPointerException)
    }

    def 'a null Markdown value is refused'() {
        when:
        new TemplateValue.Markdown(null)

        then:
        thrown(NullPointerException)
    }

    def 'a scalar list keeps its items in order and is not changed by later changes to the given list'() {
        given:
        def items = [new TemplateValue.Text('a'), new TemplateValue.Markdown('b')] as List<TemplateValue.Scalar>
        def list = new TemplateValue.ScalarList(items)

        when:
        items.clear()

        then:
        list.items() == [new TemplateValue.Text('a'), new TemplateValue.Markdown('b')]
    }
}
