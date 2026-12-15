package org.libprunus.file

import spock.lang.Specification

class OfficePackageAbortSpec extends Specification {
    def "carries the result it was built with, without a stack trace or cause"() {
        when:
        def abort = new OfficePackageAbort.Cancelled()

        then:
        verifyAll {
            abort.result() == new OfficePackageInspection.Cancelled()
            abort.cause == null
            abort.stackTrace.length == 0
            abort.message == 'Office package inspection stopped'
        }
    }

    def "refused wraps the reason in a rejected result"() {
        expect:
        OfficePackageAbort.refused(reason, FileInspectionRefusalLog.Rule.MALFORMED_XML, FileInspectionRefusalLog.Stage.PACKAGE).result() == new OfficePackageInspection.Rejected(reason)

        where:
        reason << OfficePackageRefusal.values().toList()
    }

    def "require passes silently when the condition holds"() {
        when:
        OfficePackageAbort.require(true, OfficePackageAbort.FORMAT)

        then:
        noExceptionThrown()
    }

    def "require stops with the reason when the condition fails"() {
        when:
        OfficePackageAbort.require(false, OfficePackageAbort.MEMBERS)

        then:
        OfficePackageAbort stopped = thrown()
        stopped.result() == new OfficePackageInspection.Rejected(OfficePackageRefusal.MEMBERS)
    }
}
