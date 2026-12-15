package org.libprunus.document.archive;

import static org.libprunus.document.archive.ZipRefusal.INVALID_NAME;
import static org.libprunus.document.archive.ZipRefusal.INVALID_PASSWORD;
import static org.libprunus.document.archive.ZipRefusal.STREAM_LENGTH_MISMATCH;

import java.io.BufferedOutputStream;
import java.io.FilterOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.time.LocalDateTime;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.jspecify.annotations.Nullable;
import org.libprunus.crypto.SecretText;
import org.libprunus.crypto.zip.EncryptedZipWriter;
import org.libprunus.document.DocumentRefusal.ArchiveStage;

final class ArchiveWriting {
    private static final int BUFFER_BYTES = 8192;

    private ArchiveWriting() {}

    static ZipResult write(ZipRequest request, OutputStream destination) throws IOException {
        var output = new MeasuredOutput(destination, request.limits().maximumOutputBytes());
        try {
            ArchiveCancelled.check(request.cancelled());
            return switch (request.protection()) {
                case ZipProtection.None ignored -> writePlain(request, output);
                case ZipProtection.Password password -> writeEncrypted(request, output, password);
            };
        } catch (OutputLimit exceeded) {
            ZipRefusal.OUTPUT_LIMIT.log(ArchiveStage.WRITING);
            return new ZipResult.Refused(ZipRefusal.OUTPUT_LIMIT);
        } catch (ArchiveCancelled cancelled) {
            return new ZipResult.Cancelled();
        } catch (ArchiveInput.LengthMismatch mismatch) {
            STREAM_LENGTH_MISMATCH.log(ArchiveStage.WRITING);
            return new ZipResult.Refused(STREAM_LENGTH_MISMATCH);
        }
    }

    private static ZipResult writePlain(ZipRequest request, MeasuredOutput output) throws IOException {
        PlainZip archive = new PlainZip(output);
        try {
            writeMembers(request, archive);
            archive.finish();
            archive.flush();
            return new ZipResult.Written(output.count);
        } finally {
            archive.release();
        }
    }

    private static ZipResult writeEncrypted(ZipRequest request, MeasuredOutput output, ZipProtection.Password password)
            throws IOException {
        org.libprunus.crypto.zip.ZipEncryption encryption = switch (password.encryption()) {
            case AES_256 -> org.libprunus.crypto.zip.ZipEncryption.AES_256;
            case ZIP_CRYPTO -> org.libprunus.crypto.zip.ZipEncryption.ZIP_CRYPTO;
        };
        try (SecretText secret = SecretText.adopt(password.password().clone())) {
            EncryptedZip archive = new EncryptedZip(output, secret, encryption);
            try {
                writeMembers(request, archive);
                archive.writer.close();
                return new ZipResult.Written(output.count);
            } finally {
                archive.writer.abort();
            }
        } catch (EncryptedZipWriter.Refused refusal) {
            return new ZipResult.Refused(refusal.isAboutPassword() ? INVALID_PASSWORD : INVALID_NAME);
        }
    }

    private static void writeMembers(ZipRequest request, MemberSink sink) throws IOException {
        List<ArchiveName> names = request.names().names();
        List<ZipMember> members = request.members();
        long remaining = request.limits().maximumInputBytes();
        for (int index = 0; index < members.size(); index++) {
            ArchiveCancelled.check(request.cancelled());
            ZipMember member = members.get(index);
            if (index >= request.limits().maximumMembers() || member.size() > remaining) {
                throw new ArchiveInput.LengthMismatch();
            }
            sink.writeMember(names.get(index).text(), member.modified(), new ArchiveInput(member, request.cancelled()));
            remaining -= member.size();
        }
        ArchiveCancelled.check(request.cancelled());
    }

    private interface MemberSink {
        void writeMember(String name, LocalDateTime modified, ArchiveInput input) throws IOException;
    }

    private static final class PlainZip extends ZipOutputStream implements MemberSink {
        private byte @Nullable [] memberBuffer;

        private PlainZip(OutputStream output) {
            super(new BufferedOutputStream(new BorrowedOutput(output)));
        }

        @Override
        public void writeMember(String name, LocalDateTime modified, ArchiveInput input) throws IOException {
            ZipEntry entry = new ZipEntry(name);
            entry.setTimeLocal(modified);
            putNextEntry(entry);
            flush();
            if (memberBuffer == null) {
                memberBuffer = new byte[BUFFER_BYTES];
            }
            int count;
            while ((count = input.read(memberBuffer, 0, memberBuffer.length)) >= 0) {
                write(memberBuffer, 0, count);
            }
            closeEntry();
            flush();
        }

        private void release() {
            // Closing would finish the archive after a failed entry.
            def.end();
        }
    }

    private static final class EncryptedZip extends BorrowedOutput implements MemberSink {
        private final EncryptedZipWriter writer;

        private EncryptedZip(
                OutputStream output, SecretText password, org.libprunus.crypto.zip.ZipEncryption encryption) {
            super(output);
            writer = EncryptedZipWriter.open(this, password, encryption);
        }

        @Override
        public void writeMember(String name, LocalDateTime modified, ArchiveInput input) throws IOException {
            writer.add(name, modified, input);
        }
    }

    private static final class OutputLimit extends IOException {}

    private static final class MeasuredOutput extends OutputStream {
        private final OutputStream target;
        private final long maximum;
        private long count;

        MeasuredOutput(OutputStream target, long maximum) {
            this.target = target;
            this.maximum = maximum;
        }

        @Override
        public void write(int value) throws IOException {
            if (count == maximum) throw new OutputLimit();
            target.write(value);
            count++;
        }

        @Override
        public void write(byte[] buffer, int offset, int length) throws IOException {
            if (length > maximum - count) throw new OutputLimit();
            target.write(buffer, offset, length);
            count += length;
        }
    }

    private static class BorrowedOutput extends FilterOutputStream {
        private BorrowedOutput(OutputStream output) {
            super(output);
        }

        @Override
        public void write(byte[] buffer, int offset, int length) throws IOException {
            out.write(buffer, offset, length);
        }

        @Override
        public void flush() {}

        @Override
        public void close() {}
    }
}
