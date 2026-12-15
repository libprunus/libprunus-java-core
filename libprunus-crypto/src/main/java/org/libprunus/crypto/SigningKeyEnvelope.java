package org.libprunus.crypto;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.InvalidKeyException;
import java.security.Key;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import org.libprunus.core.text.Utf8;

public final class SigningKeyEnvelope {
    private enum Field {
        ID,
        MATERIAL
    }

    private static final String KEY_ID = "kid";
    private static final Base64.Encoder ENCODER = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder DECODER = Base64.getUrlDecoder();

    public enum Kind {
        PRIVATE("privateKey"),
        PUBLIC("publicKey");

        private final String field;

        Kind(String field) {
            this.field = field;
        }

        void validate(byte[] der) throws GeneralSecurityException {
            switch (this) {
                case PRIVATE -> CompositeKeys.requirePrivate(der);
                case PUBLIC -> CompositeKeys.requirePublic(der);
            }
        }
    }

    private SigningKeyEnvelope() {}

    public static byte[] privateKey(String kid, PrivateKey key) throws GeneralSecurityException {
        return encode(kid, Kind.PRIVATE, key);
    }

    public static byte[] publicKey(String kid, PublicKey key) throws GeneralSecurityException {
        return encode(kid, Kind.PUBLIC, key);
    }

    private static void requireIdentifier(String kid) throws InvalidKeyException {
        if (kid.isEmpty() || !Utf8.isWellFormed(kid)) {
            throw invalid();
        }
    }

    private static byte[] encode(String kid, Kind kind, Key key) throws GeneralSecurityException {
        requireIdentifier(kid);
        byte[] header = ("{\"" + KEY_ID + "\":\"" + escape(kid) + "\",\"" + kind.field + "\":\"")
                .getBytes(StandardCharsets.UTF_8);
        byte[] der = key.getEncoded();
        if (der == null) {
            throw invalid();
        }
        try {
            kind.validate(der);
            byte[] encoded = ENCODER.encode(der);
            try {
                return ByteBuffer.allocate(Math.addExact(header.length, encoded.length + 2))
                        .put(header)
                        .put(encoded)
                        .put((byte) '"')
                        .put((byte) '}')
                        .array();
            } finally {
                Arrays.fill(encoded, (byte) 0);
            }
        } finally {
            Arrays.fill(der, (byte) 0);
        }
    }

    private static String escape(String kid) {
        var result = new StringBuilder();
        for (int index = 0; index < kid.length(); index++) {
            char unit = kid.charAt(index);
            if (unit < ' ') {
                result.append("\\u").append(HexFormat.of().toHexDigits(unit));
            } else {
                if (unit == '"' || unit == '\\') {
                    result.append('\\');
                }
                result.append(unit);
            }
        }
        return result.toString();
    }

    /** Decodes the unpadded DER material lent by a signing credential source. */
    public static PrivateKey privateKey(char[] material) throws GeneralSecurityException {
        byte[] der = decode(material);
        try {
            return CompositeKeys.privateKey(der);
        } finally {
            Arrays.fill(der, (byte) 0);
        }
    }

    public static PublicKey publicKey(char[] material) throws GeneralSecurityException {
        return CompositeKeys.publicKey(decode(material));
    }

    private static byte[] decode(char[] material) throws InvalidKeyException {
        byte[] encoded = new byte[material.length];
        try {
            for (int index = 0; index < material.length; index++) {
                char unit = material[index];
                if (unit > 0x7f || unit == '=') {
                    throw invalid();
                }
                encoded[index] = (byte) unit;
            }
            byte[] der = DECODER.decode(encoded);
            byte[] canonical = ENCODER.encode(der);
            try {
                if (!Arrays.equals(encoded, canonical)) {
                    Arrays.fill(der, (byte) 0);
                    throw invalid();
                }
                return der;
            } finally {
                Arrays.fill(canonical, (byte) 0);
            }
        } catch (IllegalArgumentException malformed) {
            throw invalid();
        } finally {
            Arrays.fill(encoded, (byte) 0);
        }
    }

    static char[] read(char[] document, String kid, Kind kind) throws GeneralSecurityException {
        requireIdentifier(kid);
        var reader = new Reader(document);
        try {
            reader.require('{');
            Field first = reader.readField(kind);
            reader.readValue(first, kid);
            reader.require(',');
            Field second = reader.readField(kind);
            if (first == second) {
                throw invalid();
            }
            reader.readValue(second, kid);
            reader.require('}');
            reader.whitespace();
            if (reader.index != document.length) {
                throw invalid();
            }
            byte[] der = decode(reader.material);
            try {
                kind.validate(der);
            } finally {
                Arrays.fill(der, (byte) 0);
            }
            return reader.release();
        } finally {
            reader.clear();
        }
    }

    private static InvalidKeyException invalid() {
        return new InvalidKeyException("Invalid signing key envelope");
    }

    // Parse only the two string members, without materialising immutable strings containing key bytes.
    private static final class Reader {
        private final char[] document;
        private final char[] scratch;
        private char[] material = new char[0];
        private int index;

        Reader(char[] document) {
            this.document = document;
            scratch = new char[document.length];
        }

        char[] release() {
            char[] result = material;
            material = new char[0];
            return result;
        }

        void clear() {
            Arrays.fill(material, '\0');
            Arrays.fill(scratch, '\0');
        }

        Field readField(Kind kind) throws InvalidKeyException {
            CharBuffer field = string();
            require(':');
            if (KEY_ID.contentEquals(field)) {
                return Field.ID;
            }
            if (!kind.field.contentEquals(field)) {
                throw invalid();
            }
            return Field.MATERIAL;
        }

        void readValue(Field field, String kid) throws InvalidKeyException {
            CharBuffer value = string();
            switch (field) {
                case ID -> {
                    if (!kid.contentEquals(value)) {
                        throw invalid();
                    }
                }
                case MATERIAL -> material = Arrays.copyOf(scratch, value.length());
            }
        }

        private CharBuffer string() throws InvalidKeyException {
            require('"');
            int size = 0;
            for (; ; ) {
                char unit = next();
                if (unit == '"') {
                    return CharBuffer.wrap(scratch, 0, size);
                }
                if (unit < ' ') {
                    throw invalid();
                }
                scratch[size++] = unit == '\\' ? escape() : unit;
            }
        }

        private char escape() throws InvalidKeyException {
            char escaped = next();
            return switch (escaped) {
                case '"', '\\', '/' -> escaped;
                case 'b' -> '\b';
                case 'f' -> '\f';
                case 'n' -> '\n';
                case 'r' -> '\r';
                case 't' -> '\t';
                case 'u' -> unicodeUnit();
                default -> throw invalid();
            };
        }

        private char unicodeUnit() throws InvalidKeyException {
            int value = 0;
            for (int digit = 0; digit < 4; digit++) {
                char unit = next();
                if (!HexFormat.isHexDigit(unit)) {
                    throw invalid();
                }
                value = value * 16 + HexFormat.fromHexDigit(unit);
            }
            return (char) value;
        }

        void whitespace() {
            while (index < document.length) {
                switch (document[index]) {
                    case ' ', '\t', '\n', '\r' -> index++;
                    default -> {
                        return;
                    }
                }
            }
        }

        void require(char expected) throws InvalidKeyException {
            whitespace();
            if (next() != expected) {
                throw invalid();
            }
        }

        private char next() throws InvalidKeyException {
            if (index == document.length) {
                throw invalid();
            }
            return document[index++];
        }
    }
}
