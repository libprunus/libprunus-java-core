package org.libprunus.buildguard.report;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.cfg.CoercionAction;
import tools.jackson.databind.cfg.CoercionInputShape;
import tools.jackson.databind.json.JsonMapper;

public final class GuardReportJson {

    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
            .enable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)
            .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS)
            .withCoercionConfig(
                    String.class,
                    config -> config.setCoercion(CoercionInputShape.Integer, CoercionAction.Fail)
                            .setCoercion(CoercionInputShape.Float, CoercionAction.Fail)
                            .setCoercion(CoercionInputShape.Boolean, CoercionAction.Fail))
            .build();
    private static final int MAXIMUM_INPUT_BYTES = 16 * 1024 * 1024;

    private GuardReportJson() {}

    public static <T> T decode(Object data, Class<T> type) {
        return MAPPER.convertValue(data, type);
    }

    public static Object read(Path file) {
        return read(file, Object.class);
    }

    public static <T> T read(Path file, Class<T> type) {
        try (var input = Files.newInputStream(file)) {
            var content = input.readNBytes(MAXIMUM_INPUT_BYTES + 1);
            if (content.length > MAXIMUM_INPUT_BYTES) {
                throw new IllegalArgumentException("Guard report JSON exceeds its byte bound");
            }
            var decoded = MAPPER.readValue(content, type);
            if (decoded == null) {
                throw new IllegalArgumentException("Expected guard report JSON");
            }
            return decoded;
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot read guard report JSON", failure);
        }
    }

    public static void write(Path file, Object evidence) {
        byte[] bytes = MAPPER.writeValueAsBytes(evidence);
        try {
            var directory = Files.createDirectories(file.toAbsolutePath().getParent());
            var pending = Files.createTempFile(directory, ".guard-report-", ".json");
            try {
                Files.write(pending, bytes);
                Files.move(pending, file, StandardCopyOption.ATOMIC_MOVE);
            } finally {
                Files.deleteIfExists(pending);
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("Cannot publish guard report JSON", failure);
        }
    }

    public static String fingerprint(Object value) {
        try {
            return HexFormat.of()
                    .formatHex(MessageDigest.getInstance("SHA-256")
                            .digest(MAPPER.writeValueAsBytes(MAPPER.convertValue(value, Object.class))));
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }
}
