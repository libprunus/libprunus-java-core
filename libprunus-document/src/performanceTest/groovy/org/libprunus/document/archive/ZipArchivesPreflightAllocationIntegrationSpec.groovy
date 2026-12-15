package org.libprunus.document.archive

import java.nio.file.Files
import java.nio.file.Path
import org.libprunus.document.archive.fixture.ArchiveJvm
import org.libprunus.document.archive.fixture.CompressorAllocationProbe
import spock.lang.Specification
import spock.lang.TempDir

class ZipArchivesPreflightAllocationIntegrationSpec extends Specification {
    @TempDir
    Path directory

    def "observes the #mode compressor allocations in an isolated JVM"() {
        when:
        def outcome = runProbe(mode, "calibrate")

        then:
        assert outcome == 0 : Files.readString(directory.resolve("output.txt"))

        where:
        mode << ["plain", "AES_256", "ZIP_CRYPTO"]
    }

    def "preflight refusals allocate no compressor in #mode"() {
        when:
        def outcome = runProbe(mode, "preflight")

        then:
        assert outcome == 0 : Files.readString(directory.resolve("output.txt"))

        where:
        mode << ["plain", "AES_256", "ZIP_CRYPTO"]
    }

    private int runProbe(String mode, String action) {
        ArchiveJvm.run(directory, ["-XX:-UseTLAB"], CompressorAllocationProbe,
                [directory.resolve("allocations.jfr").toString(), mode, action])
    }
}
