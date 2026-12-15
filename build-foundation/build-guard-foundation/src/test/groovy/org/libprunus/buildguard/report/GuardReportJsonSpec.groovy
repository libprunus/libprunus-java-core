package org.libprunus.buildguard.report

import java.nio.file.Files
import java.nio.file.Path
import spock.lang.Specification
import spock.lang.TempDir

class GuardReportJsonSpec extends Specification {

    private static final String CONTENT = '{"read":true}'

    @TempDir Path directory

    def "JSON at the input byte bound is read"() {
        given:
        def file = paddedInput(0)

        when:
        def evidence = GuardReportJson.read(file, Map.class)

        then:
        evidence == [read: true]
    }

    def "JSON one byte past the input bound is refused"() {
        given:
        def file = paddedInput(1)

        when:
        GuardReportJson.read(file, Map.class)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Guard report JSON exceeds its byte bound'
    }

    private Path paddedInput(int extraBytes) {
        int padding = GuardReportJson.MAXIMUM_INPUT_BYTES + extraBytes - CONTENT.length()
        Files.writeString(directory.resolve('evidence.json'), CONTENT + ' ' * padding)
    }
}
