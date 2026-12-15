package org.libprunus.document.word.packagefile

import org.apache.xmlbeans.XmlException
import spock.lang.Specification

class WordPackageSpec extends Specification {

    def 'unreadableXml returns an empty result when the cause is an XML parse failure'() {
        given:
        def failure = new IllegalArgumentException('unreadable', new XmlException('not well formed'))

        when:
        def result = WordPackage.unreadableXml(failure)

        then:
        result.isEmpty()
    }

    def 'unreadableXml rethrows the same illegal argument failure when it has no cause'() {
        given:
        def failure = new IllegalArgumentException('no cause')

        when:
        WordPackage.unreadableXml(failure)

        then:
        IllegalArgumentException propagated = thrown()
        propagated.is(failure)
    }

    def 'unreadableXml rethrows the same illegal argument failure when the cause is an I/O failure'() {
        given:
        def failure = new IllegalArgumentException('read failed', new IOException('broken'))

        when:
        WordPackage.unreadableXml(failure)

        then:
        IllegalArgumentException propagated = thrown()
        propagated.is(failure)
    }
}
