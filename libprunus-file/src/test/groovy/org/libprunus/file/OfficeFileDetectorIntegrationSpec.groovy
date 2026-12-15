package org.libprunus.file

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import org.libprunus.file.fixture.FileInspectionBudgetBuilder
import org.libprunus.file.fixture.OfficeCandidateFixtures
import org.libprunus.file.fixture.OfficeFileFixtures
import spock.lang.Specification
import spock.lang.TempDir

class OfficeFileDetectorIntegrationSpec extends Specification {
    private static final int PASSES = FileInspectionBudget.MAXIMUM_READ_PASSES
    private static final int PACKAGE_TRAVERSALS = 3
    private static final long ATTACHMENT_BYTES = 100_000L
    private static final long ORDINARY_PARTS_BYTES = 543L
    private static final long ATTACHMENT_TYPE_DECLARATION_BYTES = 65L
    private static final long EXACT_EXPANDED_BYTES = ATTACHMENT_BYTES + ORDINARY_PARTS_BYTES + ATTACHMENT_TYPE_DECLARATION_BYTES

    @TempDir Path directory

    def 'ordinary Office packages match the main relationship with strict and transitional namespaces'() {
        given:
        byte[] original = OfficeFileFixtures.zip(OfficeFileFixtures.parts(format, strict))
        Path file = directory.resolve('sample-ordinary.zip')
        Files.write(file, original)
        long expanded = OfficeFileFixtures.parts(format, strict).values()*.length.sum()
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(expanded).maximumMembers(3).build()
        def detector = new OfficeFileDetector(OfficeFileDetector.Kind.valueOf(format.name()))

        when:
        def result = FileContentInspection.inspect(detector, file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            budget.remainingExpandedBytes() == 0
            budget.remainingPhysicalBytes() < PASSES * original.length
            Files.readAllBytes(file) == original
        }

        where:
        [format, strict] << [OfficeFileFixtures.Format.values().toList(), [true, false]].combinations()
    }

    def 'Office packages resolve the main MIME through a Default declaration without an Override'() {
        given:
        def parts = OfficeFileFixtures.defaultContentTypeParts(format, strict)
        byte[] original = OfficeFileFixtures.zip(parts)
        Path file = directory.resolve('sample-default.zip')
        Files.write(file, original)
        long expanded = parts.values()*.length.sum()
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(expanded).maximumMembers(3).build()
        def detector = new OfficeFileDetector(OfficeFileDetector.Kind.valueOf(format.name()))
        String types = new String(parts['[Content_Types].xml'], StandardCharsets.UTF_8)
        assert types.contains('<Default Extension="xml"') && !types.contains('<Override')

        when:
        def result = FileContentInspection.inspect(detector, file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            budget.remainingExpandedBytes() == 0
            budget.remainingPhysicalBytes() < PASSES * original.length
            Files.readAllBytes(file) == original
        }

        where:
        [format, strict] << [OfficeFileFixtures.Format.values().toList(), [true, false]].combinations()
    }

    def 'Office packages refuse an incorrect Default MIME for an otherwise valid main part'() {
        given:
        def parts = OfficeFileFixtures.defaultContentTypeParts(format, strict)
        String types = new String(parts['[Content_Types].xml'], StandardCharsets.UTF_8)
        parts['[Content_Types].xml'] = OfficeFileFixtures.utf8(types.replaceFirst('ContentType="[^"]+"', 'ContentType="application/octet-stream"'))
        byte[] original = OfficeFileFixtures.zip(parts)
        Path file = directory.resolve('sample-default-mime.zip')
        Files.write(file, original)
        long expanded = parts.values()*.length.sum()
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(expanded).maximumMembers(3).build()
        def detector = new OfficeFileDetector(OfficeFileDetector.Kind.valueOf(format.name()))

        when:
        def result = FileContentInspection.inspect(detector, file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.MISMATCH
            budget.remainingExpandedBytes() > 0
            budget.remainingExpandedBytes() < expanded
            budget.remainingPhysicalBytes() < PASSES * original.length
            Files.readAllBytes(file) == original
        }

        where:
        [format, strict] << [OfficeFileFixtures.Format.values().toList(), [true, false]].combinations()
    }

    def 'Office ZIP comments containing false end records preserve the verified central directory'() {
        given:
        def parts = OfficeFileFixtures.parts(format)
        byte[] original = OfficeFileFixtures.zipWithEndRecordComment(parts, comment)
        Path file = directory.resolve('sample-comment.zip')
        Files.write(file, original)
        long expanded = parts.values()*.length.sum()
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(expanded).maximumMembers(3).build()
        def detector = new OfficeFileDetector(OfficeFileDetector.Kind.valueOf(format.name()))

        when:
        def result = FileContentInspection.inspect(detector, file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            budget.remainingExpandedBytes() == 0
            budget.remainingPhysicalBytes() < PASSES * original.length
            Files.readAllBytes(file) == original
        }

        where:
        [format, comment] << [OfficeFileFixtures.Format.values().toList(),
                OfficeFileFixtures.EndRecordComment.values().toList()].combinations()
    }

    def 'Office #format ZIP comments with #candidates false end records remain valid at the exact inspection limits'() {
        given:
        def parts = OfficeFileFixtures.parts(format)
        byte[] original = OfficeCandidateFixtures.comments(parts, candidates)
        Path file = Files.write(directory.resolve('sample.zip'), original)
        long expanded = parts.values()*.length.sum()
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(expanded).maximumMembers(parts.size()).maximumDepth(1).build()

        when:
        def result = FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.valueOf(format.name())), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            budget.remainingExpandedBytes() == 0
            budget.depth == 0
            budget.remainingPhysicalBytes() < PASSES * original.length
            Files.size(file) == original.length
            Files.readAllBytes(file) == original
        }

        where:
        [format, candidates] << [OfficeFileFixtures.Format.values().toList(), [0, 1, 50]].combinations()
    }

    def 'Office directory candidate validation preserves underlying read failures'() {
        given:
        def parts = OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD)
        byte[] original = OfficeFileFixtures.zip(parts)
        Path file = Files.write(directory.resolve('sample.docx'), original)
        int directoryOffset = OfficeCandidateFixtures.centralOffset(original)
        assert directoryOffset == 558
        def failure = new IOException('The invented directory read failed.')
        def boundary = OfficeCandidateFixtures.failAt(file, directoryOffset, failure)
        long expanded = parts.values()*.length.sum()
        assert expanded == 543
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(expanded).maximumMembers(parts.size()).maximumDepth(1).build()
        FileInspectionResult result = null

        when:
        result = FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), boundary.path, budget)

        then:
        def actual = thrown(IOException)
        verifyAll {
            actual.is(failure)
            result == null
            boundary.channel.failurePosition == directoryOffset
            boundary.channel.afterFailureReads == 0
            !boundary.channel.open && !boundary.channel.original.open
            budget.remainingExpandedBytes() == expanded
            budget.depth == 0
            Files.size(file) == original.length
            Files.readAllBytes(file) == original
        }

        cleanup:
        boundary?.channel?.close()
    }

    def 'ZIP comments spanning multiple footer pages preserve a valid Office package'() {
        given:
        String comment = 'Sample text. ' * 1000
        byte[] original = OfficeFileFixtures.zip(OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD), comment)
        Path file = directory.resolve('sample-long-comment.zip')
        Files.write(file, original)
        def budget = new FileInspectionBudgetBuilder().build()

        when:
        def result = FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            budget.remainingPhysicalBytes() < PASSES * original.length - comment.length()
            Files.readAllBytes(file) == original
        }
    }

    enum Damage {
        NO_TYPES, NO_RELATIONSHIP, NO_MAIN_PART, WRONG_MIME, WRONG_ROOT, WRONG_NAMESPACE,
        EXTERNAL_MAIN_TARGET, DUPLICATE_RELATIONSHIP, DUPLICATE_OVERRIDE, DUPLICATE_MEMBER,
        DOCTYPE, EXTERNAL_ENTITY, XINCLUDE, MALFORMED_XML, MALFORMED_ENCODING,
        MALFORMED_NAME, FALSE_EXPANDED_SIZE, TRUNCATED_DIRECTORY, CENTRAL_FLAGS
    }

    def 'Office packages refuse mismatched metadata malformed archives and unsafe XML'() {
        given:
        byte[] original = damaged(damage)
        Path file = directory.resolve('sample-damaged.zip')
        Files.write(file, original)
        def budget = new FileInspectionBudgetBuilder().build()

        when:
        def result = FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.MISMATCH
            budget.depth == 0
            Files.readAllBytes(file) == original
        }

        where:
        damage << Damage.values()
    }

    def 'a valid Office package is refused by the other Office kinds'() {
        given:
        Path file = directory.resolve('sample-extra.zip')
        byte[] original = OfficeFileFixtures.zip(OfficeFileFixtures.parts(format))
        Files.write(file, original)
        def budget = new FileInspectionBudgetBuilder().build()

        when:
        def result = FileContentInspection.inspect(new OfficeFileDetector(kind), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.MISMATCH
            Files.readAllBytes(file) == original
        }

        where:
        [format, kind] << mismatchedFormatsAndKinds()
    }

    def 'OPC main target and content-type override use ASCII case-insensitive part equivalence'() {
        given:
        def parts = OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD)
        parts['_rels/.rels'] = replace(parts['_rels/.rels'], 'letters/main.xml', 'LETTERS/MAIN.XML')
        parts['[Content_Types].xml'] = replace(parts['[Content_Types].xml'], '/letters/main.xml', '/Letters/Main.Xml')
        Path file = directory.resolve('sample-casing.zip')
        byte[] original = OfficeFileFixtures.zip(parts)
        Files.write(file, original)
        def budget = new FileInspectionBudgetBuilder().maximumMembers(3).build()

        when:
        def result = FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            Files.readAllBytes(file) == original
        }
    }

    def 'case-equivalent package member aliases are refused instead of selecting an arbitrary main part'() {
        given:
        def parts = OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD)
        parts['LETTERS/MAIN.XML'] = parts['letters/main.xml']
        Path file = directory.resolve('sample-alias.zip')
        byte[] original = OfficeFileFixtures.zip(parts)
        Files.write(file, original)
        def budget = new FileInspectionBudgetBuilder().maximumMembers(memberLimit).build()

        when:
        def result = FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, budget)

        then:
        verifyAll {
            result == expected
            Files.readAllBytes(file) == original
        }

        where:
        memberLimit || expected
        4           || FileInspectionResult.MISMATCH
        3           || FileInspectionResult.TOO_MANY_MEMBERS
    }

    def 'a directory entry is skipped but still counts against the member cap'() {
        given:
        def parts = OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD)
        parts['drawings/'] = new byte[0]
        Path file = directory.resolve('sample-drawings.zip')
        byte[] original = OfficeFileFixtures.zip(parts)
        Files.write(file, original)
        def budget = new FileInspectionBudgetBuilder().maximumMembers(memberLimit).build()

        when:
        def result = FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, budget)

        then:
        verifyAll {
            result == expected
            budget.depth == 0
            Files.readAllBytes(file) == original
        }

        where:
        memberLimit || expected
        3           || FileInspectionResult.TOO_MANY_MEMBERS
        4           || FileInspectionResult.MATCH
    }

    def 'a content-bearing slash-ending entry or one equal to a part name is a mismatch'() {
        given:
        def parts = OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD)
        parts[extraName] = extraContent
        Path file = directory.resolve('sample-slash.zip')
        Files.write(file, OfficeFileFixtures.zip(parts))

        when:
        def result = FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, new FileInspectionBudgetBuilder().build())

        then:
        result == FileInspectionResult.MISMATCH

        where:
        extraName || extraContent
        'x/'      || 'content'.bytes
        'Letters/Main.xml/' || new byte[0]
    }

    def 'a part nested to the Office XML depth of the budget is a match and one level deeper is too complex'() {
        given:
        def parts = OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD)
        int limit = limitOrNull == null ? FileInspectionLimits.DEFAULT_OFFICE_XML_DEPTH : limitOrNull
        int nested = limit - 1 + extraLevels
        parts['letters/main.xml'] = OfficeFileFixtures.utf8('<document xmlns="http://schemas.openxmlformats.org/wordprocessingml/2006/main">' + '<a>' * nested + '</a>' * nested + '</document>')
        Path file = directory.resolve('sample-deep.zip')
        Files.write(file, OfficeFileFixtures.zip(parts))
        def budgetBuilder = new FileInspectionBudgetBuilder()
        if (limitOrNull != null) budgetBuilder.maximumOfficeXmlDepth(limitOrNull)

        when:
        def result = FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, budgetBuilder.build())

        then:
        result == expected

        where:
        limitOrNull || extraLevels || expected
        null        || 0           || FileInspectionResult.MATCH
        null        || 1           || FileInspectionResult.TOO_COMPLEX
        5           || 0           || FileInspectionResult.MATCH
        5           || 1           || FileInspectionResult.TOO_COMPLEX
        3           || 0           || FileInspectionResult.MATCH
        3           || 1           || FileInspectionResult.TOO_COMPLEX
    }

    def 'expanded attachment bytes beyond the allowance exhaust the budget and leave no open container'() {
        given:
        def parts = OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD)
        parts['attachments/blob.dat'] = new byte[(int) ATTACHMENT_BYTES]
        OfficeFileFixtures.withDefaultType(parts, 'dat', 'application/octet-stream')
        Path file = directory.resolve('sample-attachment.zip')
        byte[] original = OfficeFileFixtures.zip(parts)
        Files.write(file, original)
        assert parts.values()*.length.sum() == EXACT_EXPANDED_BYTES
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(limit).build()

        when:
        def result = FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, budget)

        then:
        verifyAll {
            result == expected
            budget.remainingExpandedBytes() == 0
            budget.depth == 0
            Files.readAllBytes(file) == original
        }

        where:
        limit                      || expected
        1024L                      || FileInspectionResult.EXPANDED_TOO_LARGE
        4096L                      || FileInspectionResult.EXPANDED_TOO_LARGE
        16384L                     || FileInspectionResult.EXPANDED_TOO_LARGE
        EXACT_EXPANDED_BYTES - 1   || FileInspectionResult.EXPANDED_TOO_LARGE
        EXACT_EXPANDED_BYTES       || FileInspectionResult.MATCH
    }

    def 'XML events remain bounded by actual expansion and the package is read in a fixed number of traversals'() {
        given:
        def parts = OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD)
        String paragraph = '<p><r><t>Sample text.</t></r></p>'
        int paragraphCount = 10000
        parts['letters/main.xml'] = OfficeFileFixtures.utf8('<document xmlns="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><body>' + paragraph * paragraphCount + '</body></document>')
        byte[] original = OfficeFileFixtures.zip(parts)
        long expanded = parts.values()*.length.sum()
        assert paragraphCount * 6 > original.length * 8L + 10000
        Path file = directory.resolve('sample-large.zip')
        Files.write(file, original)
        def budget = new FileInspectionBudgetBuilder().maximumExpandedBytes(expanded).build()

        when:
        def result = FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, budget)

        then:
        verifyAll {
            result == FileInspectionResult.MATCH
            budget.remainingExpandedBytes() == 0
            budget.remainingPhysicalBytes() < PASSES * original.length
            budget.remainingPhysicalBytes() >= (PASSES - PACKAGE_TRAVERSALS) * original.length
            Files.readAllBytes(file) == original
        }
    }

    def 'missing file remains an I/O failure without classifying or consuming a budget'() {
        given:
        Path file = directory.resolve('missing-sample.zip')
        def budget = new FileInspectionBudgetBuilder().build()

        when:
        FileContentInspection.inspect(new OfficeFileDetector(OfficeFileDetector.Kind.WORD), file, budget)

        then:
        thrown(NoSuchFileException)
        verifyAll {
            budget.remainingExpandedBytes() == budget.maximumExpandedBytes()
            budget.remainingPhysicalBytes() == 0
            budget.depth == 0
            !Files.exists(file)
        }
    }

    private static List<List<Object>> mismatchedFormatsAndKinds() {
        [[OfficeFileFixtures.Format.WORD, OfficeFileDetector.Kind.SPREADSHEET],
         [OfficeFileFixtures.Format.WORD, OfficeFileDetector.Kind.PRESENTATION],
         [OfficeFileFixtures.Format.SPREADSHEET, OfficeFileDetector.Kind.WORD],
         [OfficeFileFixtures.Format.SPREADSHEET, OfficeFileDetector.Kind.PRESENTATION],
         [OfficeFileFixtures.Format.PRESENTATION, OfficeFileDetector.Kind.WORD],
         [OfficeFileFixtures.Format.PRESENTATION, OfficeFileDetector.Kind.SPREADSHEET]]
    }

    private static byte[] damaged(Damage damage) {
        def parts = OfficeFileFixtures.parts(OfficeFileFixtures.Format.WORD)
        String types = '[Content_Types].xml'
        String relations = '_rels/.rels'
        String main = 'letters/main.xml'
        switch (damage) {
            case Damage.NO_TYPES -> { parts.remove(types) }
            case Damage.NO_RELATIONSHIP -> { parts.remove(relations) }
            case Damage.NO_MAIN_PART -> { parts.remove(main) }
            case Damage.WRONG_MIME -> { parts[types] = replace(parts[types], 'wordprocessingml.document', 'spreadsheetml.sheet') }
            case Damage.WRONG_ROOT -> { parts[main] = replace(parts[main], 'document', 'workbook') }
            case Damage.WRONG_NAMESPACE -> { parts[main] = replace(parts[main], 'wordprocessingml', 'spreadsheetml') }
            case Damage.EXTERNAL_MAIN_TARGET -> { parts[relations] = replace(parts[relations], 'Target=', 'TargetMode="External" Target=') }
            case Damage.DUPLICATE_RELATIONSHIP -> {
                String relationship = new String(parts[relations], StandardCharsets.UTF_8)
                parts[relations] = replace(parts[relations], '</Relationships>', relationship.substring(relationship.indexOf('<Relationship Id='), relationship.indexOf('</Relationships>')) + '</Relationships>')
            }
            case Damage.DUPLICATE_OVERRIDE -> {
                String content = new String(parts[types], StandardCharsets.UTF_8)
                parts[types] = replace(parts[types], '</Types>', content.substring(content.indexOf('<Override'), content.indexOf('</Types>')) + '</Types>')
            }
            case Damage.DUPLICATE_MEMBER -> { parts['x' * types.length()] = parts[types] }
            case Damage.DOCTYPE -> { parts[types] = OfficeFileFixtures.utf8('<!DOCTYPE Types []>' + new String(parts[types], StandardCharsets.UTF_8)) }
            case Damage.EXTERNAL_ENTITY -> { parts[types] = OfficeFileFixtures.utf8('<!DOCTYPE Types [<!ENTITY include SYSTEM "file:///unavailable-sample">]><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">&include;</Types>') }
            case Damage.XINCLUDE -> { parts[main] = replace(parts[main], '/>', '><include xmlns="http://www.w3.org/2001/XInclude" href="file:///unavailable-sample"/></document>') }
            case Damage.MALFORMED_XML -> { parts[types] = OfficeFileFixtures.utf8('<Types>') }
            case Damage.MALFORMED_ENCODING -> { parts[types] = [60, 84, (byte) 0xc0, 62] as byte[] }
            case Damage.MALFORMED_NAME, Damage.FALSE_EXPANDED_SIZE, Damage.TRUNCATED_DIRECTORY, Damage.CENTRAL_FLAGS -> { }
        }
        byte[] bytes = OfficeFileFixtures.zip(parts)
        switch (damage) {
            case Damage.DUPLICATE_MEMBER -> { bytes = patchName(bytes, 'x' * types.length(), types) }
            case Damage.MALFORMED_NAME -> {
                bytes[30] = (byte) 0xc0
            }
            case Damage.FALSE_EXPANDED_SIZE -> {
                for (int offset = 0; offset < bytes.length - 16; offset++) {
                    if (bytes[offset] == 0x50 && bytes[offset + 1] == 0x4b && bytes[offset + 2] == 7 && bytes[offset + 3] == 8) {
                        OfficeFileFixtures.putLittleEndianInt(bytes, offset + 12, 1)
                        break
                    }
                }
            }
            case Damage.TRUNCATED_DIRECTORY -> { bytes = Arrays.copyOf(bytes, bytes.length - 22) }
            case Damage.CENTRAL_FLAGS -> {
                def buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                int directoryOffset = buffer.getInt(bytes.length - 22 + 16)
                buffer.putShort(directoryOffset + 8, (short) (Short.toUnsignedInt(buffer.getShort(directoryOffset + 8)) | 1))
            }
            default -> { }
        }
        bytes
    }

    private static byte[] replace(byte[] bytes, String before, String after) {
        OfficeFileFixtures.utf8(new String(bytes, StandardCharsets.UTF_8).replace(before, after))
    }

    private static byte[] patchName(byte[] bytes, String before, String after) {
        byte[] source = OfficeFileFixtures.utf8(before)
        byte[] replacement = OfficeFileFixtures.utf8(after)
        assert source.length == replacement.length
        for (int offset = 0; offset <= bytes.length - source.length; offset++) {
            boolean same = true
            for (int index = 0; index < source.length; index++) same &= bytes[offset + index] == source[index]
            if (same) System.arraycopy(replacement, 0, bytes, offset, source.length)
        }
        bytes
    }
}
