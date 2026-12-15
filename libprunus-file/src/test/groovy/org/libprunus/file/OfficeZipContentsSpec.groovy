package org.libprunus.file

import java.nio.file.Files
import java.nio.file.Path
import org.apache.commons.compress.archivers.zip.GeneralPurposeBit
import org.apache.commons.compress.archivers.zip.ZipFile
import org.libprunus.file.fixture.FileInspectionBudgetBuilder
import org.libprunus.file.fixture.ZipFields
import org.libprunus.file.fixture.ZipImages
import spock.lang.Specification
import spock.lang.TempDir

class OfficeZipContentsSpec extends Specification {
    private static final long GENEROUS_EXPANDED_BYTES = 1_000_000L
    private static final byte[] CONTENT = ('0123456789' * 100).getBytes('US-ASCII')
    private static final OfficePackageInspection.Rejected INCONSISTENT = new OfficePackageInspection.Rejected(OfficePackageRefusal.INCONSISTENT_ENTRY)

    @TempDir Path directory
    private final List<AutoCloseable> opened = []

    def cleanup() {
        opened*.close()
    }

    final class Archive {
        final ZipFile zip
        final FileInspectionBudget budget

        Archive(ZipFile zip, FileInspectionBudget budget) {
            this.zip = zip
            this.budget = budget
        }

        OfficeZipMember getEntry(String name) {
            OfficeZipMember.supported(zip.getEntry(name), new GeneralPurposeBit(), new byte[Short.BYTES])
        }
    }

    private Archive zip(byte[] bytes, long expanded = GENEROUS_EXPANDED_BYTES) {
        Path file = Files.createTempFile(directory, 'contents', '.zip')
        Files.write(file, bytes)
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(expanded).build()
        def input = new FileInspectionInput(file, budget)
        def validated = OfficeZipDirectory.validate(input, budget)
        def channel = new OfficeZipChannel(input, validated)
        def zip = ZipFile.builder().setSeekableByteChannel(channel).get()
        opened << zip << input
        new Archive(zip, budget)
    }

    private static OfficeZipContents contents(Archive archive, Runnable checkpoint = {} as Runnable) {
        new OfficeZipContents(archive.zip, archive.budget, checkpoint)
    }

    private ZipImages.Image image(int method = ZipImages.DEFLATED, ZipImages.Descriptor layout = ZipImages.Descriptor.NONE) {
        ZipImages.build([ZipImages.entry([method: method, descriptor: layout], 'a.bin', CONTENT),
            ZipImages.entry([method: method, descriptor: layout], 'b.bin', CONTENT)])
    }

    private static byte[] readAll(InputStream input) {
        input.readAllBytes()
    }

    def "reads a stored or deflated member whole and counts its expanded bytes"() {
        given:
        def archive = zip(image(method).bytes)
        def contents = contents(archive)
        byte[] seen

        when:
        contents.read(archive.getEntry('a.bin'), { InputStream input -> seen = readAll(input) } as OfficeZipContents.Reader)

        then:
        verifyAll {
            seen == CONTENT
            contents.expandedBytes() == CONTENT.length
        }

        where:
        method << [ZipImages.STORED, ZipImages.DEFLATED]
    }

    def "drains a second member and counts the expanded bytes of both"() {
        given:
        def archive = zip(image(method).bytes)
        def contents = contents(archive)
        contents.drain(archive.getEntry('a.bin'))

        when:
        contents.drain(archive.getEntry('b.bin'))

        then:
        contents.expandedBytes() == 2L * CONTENT.length

        where:
        method << [ZipImages.STORED, ZipImages.DEFLATED]
    }

    def "a reader that stops early still has the rest of the member verified and counted"() {
        given:
        def archive = zip(image().bytes)
        def contents = contents(archive)

        when:
        contents.read(archive.getEntry('a.bin'), { InputStream input -> input.read() } as OfficeZipContents.Reader)

        then:
        contents.expandedBytes() == CONTENT.length
    }

    def "single byte reads return unsigned values and end of data, and a zero length read returns zero without consuming"() {
        given:
        def archive = zip(ZipImages.build([ZipImages.entry('a.bin', [(byte) 0xff, 0x01] as byte[])]).bytes)
        def contents = contents(archive)
        List<Integer> seen = []
        int zero = -1

        when:
        contents.read(archive.getEntry('a.bin'), { InputStream input ->
            zero = input.read(new byte[4], 0, 0)
            int next
            while ((next = input.read()) >= 0) seen << next
            seen << input.read()
        } as OfficeZipContents.Reader)

        then:
        verifyAll {
            seen == [255, 1, -1]
            zero == 0
            contents.expandedBytes() == 2
        }
    }

    def "refuses a read window outside the buffer"() {
        given:
        def archive = zip(image().bytes)
        def contents = contents(archive)

        when:
        contents.read(archive.getEntry('a.bin'), { InputStream input -> input.read(new byte[4], 3, 5) } as OfficeZipContents.Reader)

        then:
        thrown(IndexOutOfBoundsException)
    }

    def "stops at the expanded bound, accepting a member that ends exactly on it"() {
        given:
        def archive = zip(image(method).bytes, limit)
        def contents = contents(archive)

        expect:
        XmlProbe.outcome { contents.drain(archive.getEntry('a.bin')) } == null

        where:
        method              | limit
        ZipImages.DEFLATED  | CONTENT.length
        ZipImages.STORED    | CONTENT.length
    }

    def "refuses a member that holds one byte more than the expanded bound as exhausting the expanded bytes"() {
        given:
        def archive = zip(image(method).bytes, CONTENT.length - 1)
        def contents = contents(archive)

        when:
        contents.drain(archive.getEntry('a.bin'))

        then:
        FileInspectionBudget.Exceeded exhausted = thrown()
        exhausted.limit() == FileInspectionBudget.Limit.EXPANDED_BYTES

        where:
        method << [ZipImages.DEFLATED, ZipImages.STORED]
    }

    def "a deflated member that declares fewer bytes than it holds is stopped by the bound derived from the declaration"() {
        given:
        def built = image()
        def declared = ZipFields.applied(built, 'central', 'size', CONTENT.length - 1)
        def archive = zip(ZipFields.patched(declared, 'local', 'size', CONTENT.length - 1), CONTENT.length - 1)
        def contents = contents(archive)

        when:
        contents.drain(archive.getEntry('a.bin'))

        then:
        FileInspectionBudget.Exceeded exhausted = thrown()
        exhausted.limit() == FileInspectionBudget.Limit.EXPANDED_BYTES
    }

    def "refuses a member whose data does not match its checksum or its declared size"() {
        given:
        def built = image(method)
        def archive = zip(ZipFields.patched(built, 'central', field, value))
        def contents = contents(archive)

        expect:
        XmlProbe.outcome { contents.drain(archive.getEntry('a.bin')) } == INCONSISTENT

        where:
        method              | field | value
        ZipImages.DEFLATED  | 'crc' | 1
        ZipImages.STORED    | 'crc' | 1
        ZipImages.DEFLATED  | 'size'| 5
        ZipImages.STORED    | 'size'| 5
        ZipImages.STORED    | 'size'| 5000
    }

    def "refuses a deflated member whose compressed stream is damaged or whose compressed size is not the stream length"() {
        given:
        def built = image()
        byte[] damaged = built.bytes.clone()
        damaged[(int) built.entries[0].dataOffset] = (byte) 0xff
        byte[] longer = ZipFields.patched(built, 'central', 'compressed', built.entries[0].compressedLength + 1)

        def damagedArchive = zip(damaged)

        expect:
        XmlProbe.outcome { contents(damagedArchive).drain(damagedArchive.getEntry('a.bin')) } == INCONSISTENT
        XmlProbe.outcome { def archive = zip(longer); contents(archive).drain(archive.getEntry('a.bin')) } == INCONSISTENT
    }

    def "checks for cancellation before a member and before every read"() {
        given:
        def archive = zip(image().bytes)
        int polls = 0
        def contents = contents(archive, {
            if (++polls > limit) throw new OfficePackageAbort.Cancelled()
        } as Runnable)

        when:
        contents.drain(archive.getEntry('a.bin'))

        then:
        OfficePackageAbort stopped = thrown()
        stopped.result() == new OfficePackageInspection.Cancelled()

        where:
        limit << [0, 1, 2]
    }
}
