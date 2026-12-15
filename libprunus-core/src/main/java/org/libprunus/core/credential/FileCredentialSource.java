package org.libprunus.core.credential;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;
import java.util.OptionalInt;

public final class FileCredentialSource implements CredentialSource {
    private final Purpose purpose;
    private final Map<Binding, Path> files;
    private final OptionalInt maximumBytes;

    public FileCredentialSource(Purpose purpose, Map<Binding, Path> files, int maximumBytes) {
        this.purpose = purpose;
        this.files = Map.copyOf(files);
        this.maximumBytes = OptionalInt.of(maximumBytes);
    }

    public static FileCredentialSource model(Map<Binding, Path> files) {
        return new FileCredentialSource(files);
    }

    private FileCredentialSource(Map<Binding, Path> files) {
        purpose = Purpose.MODEL;
        this.files = Map.copyOf(files);
        maximumBytes = OptionalInt.empty();
    }

    @Override
    public CredentialUseResult useOnce(CredentialUseRequest request, CredentialConsumer consumer) {
        if (request.purpose() != purpose) return CredentialRefusal.PURPOSE.unavailable();
        Path path = files.get(request.binding());
        if (path == null) return CredentialRefusal.BINDING.unavailable();
        try (var stream = Files.newInputStream(path)) {
            byte[] bytes = maximumBytes.isPresent() ? new byte[maximumBytes.getAsInt()] : stream.readAllBytes();
            try {
                int length = bytes.length;
                if (maximumBytes.isPresent()) {
                    length = stream.readNBytes(bytes, 0, bytes.length);
                    if (stream.read() != -1) return CredentialRefusal.FILE_SIZE.unavailable();
                }
                if (purpose == Purpose.MODEL && length > 0 && bytes[length - 1] == '\n') {
                    length--;
                    if (length > 0 && bytes[length - 1] == '\r') length--;
                }
                return decode(bytes, length, consumer);
            } finally {
                Arrays.fill(bytes, (byte) 0);
            }
        } catch (IOException | SecurityException failure) {
            return CredentialUseResult.UNAVAILABLE;
        }
    }

    private static CredentialUseResult decode(byte[] bytes, int length, CredentialConsumer consumer) {
        var decoded = CharBuffer.allocate(length);
        try {
            var decoder = StandardCharsets.UTF_8.newDecoder();
            if (decoder.decode(ByteBuffer.wrap(bytes, 0, length), decoded, true).isError()
                    || decoder.flush(decoded).isError()) return CredentialRefusal.FILE_ENCODING.unavailable();
            return CredentialSource.lend(Arrays.copyOf(decoded.array(), decoded.position()), consumer);
        } finally {
            Arrays.fill(decoded.array(), Character.MIN_VALUE);
        }
    }
}
