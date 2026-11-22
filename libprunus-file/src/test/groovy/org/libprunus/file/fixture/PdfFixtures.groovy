package org.libprunus.file.fixture

import java.nio.charset.StandardCharsets

final class PdfFixtures {
    enum Encryption { PLAIN, ENCRYPTED }

    private static final List<String> PAGE_OBJECTS = [
        '<< /Type /Catalog /Pages 2 0 R >>',
        '<< /Type /Pages /Kids [3 0 R] /Count 1 >>',
        '<< /Type /Page /Parent 2 0 R /MediaBox [0 0 100 100] /Resources << >> >>'].asImmutable()

    static byte[] document(String version = '1.7', Encryption encryption = Encryption.PLAIN) {
        List<String> objects = new ArrayList<>(PAGE_OBJECTS)
        String extra = switch (encryption) {
            case Encryption.PLAIN -> ''
            case Encryption.ENCRYPTED -> {
                objects.add('<< /Filter /Standard /V 1 /R 2 /Length 40 /O <' + ('00' * 32) +
                        '> /U <' + ('00' * 32) + '> /P -4 >>')
                yield '/Encrypt 4 0 R /ID [<' + ('00' * 16) + '><' + ('00' * 16) + '>]'
            }
        }
        StringBuilder content = new StringBuilder('%PDF-' + version + '\n')
        List<Integer> offsets = []
        objects.eachWithIndex { object, index ->
            offsets.add(content.length())
            content.append(index + 1).append(' 0 obj\n').append(object).append('\nendobj\n')
        }
        int start = content.length()
        content.append('xref\n0 ').append(objects.size() + 1).append('\n0000000000 65535 f \n')
        offsets.each { offset -> content.append(String.format(Locale.ROOT, '%010d 00000 n \n', offset)) }
        content.append('trailer\n<< /Size ').append(objects.size() + 1).append(' /Root 1 0 R ').append(extra)
                .append(' >>\nstartxref\n').append(start).append('\n%%EOF\n')
        content.toString().getBytes(StandardCharsets.ISO_8859_1)
    }

    static byte[] crossReferenceStreamDocument() {
        def content = new ByteArrayOutputStream()
        content.write('%PDF-1.7\n'.getBytes(StandardCharsets.ISO_8859_1))
        content.write([37, 226, 227, 207, 211, 10] as byte[])
        List<Integer> offsets = []
        PAGE_OBJECTS.eachWithIndex { object, index ->
            offsets.add(content.size())
            content.write(("${index + 1} 0 obj\n${object}\nendobj\n").getBytes(StandardCharsets.ISO_8859_1))
        }
        int crossReferenceOffset = content.size()
        offsets.add(crossReferenceOffset)
        def entries = new ByteArrayOutputStream()
        def data = new DataOutputStream(entries)
        data.writeByte(0)
        data.writeInt(0)
        data.writeShort(65535)
        offsets.each { offset ->
            data.writeByte(1)
            data.writeInt(offset)
            data.writeShort(0)
        }
        byte[] stream = entries.toByteArray()
        content.write(("4 0 obj\n<< /Type /XRef /Size 5 /Root 1 0 R /W [1 4 2] /Length ${stream.length} >>\nstream\n")
                .getBytes(StandardCharsets.ISO_8859_1))
        content.write(stream)
        content.write(("\nendstream\nendobj\nstartxref\n${crossReferenceOffset}\n%%EOF\n")
                .getBytes(StandardCharsets.ISO_8859_1))
        content.toByteArray()
    }
}
