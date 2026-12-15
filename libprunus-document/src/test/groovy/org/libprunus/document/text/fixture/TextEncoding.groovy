package org.libprunus.document.text.fixture

import static java.nio.charset.StandardCharsets.*

import java.nio.charset.Charset

enum TextEncoding {
    UNSIGNED_UTF8(UTF_8, false),
    SIGNED_UTF8(UTF_8, true),
    LITTLE_ENDIAN(UTF_16LE, true),
    BIG_ENDIAN(UTF_16BE, true)

    final Charset charset
    final boolean signed

    private TextEncoding(Charset charset, boolean signed) {
        this.charset = charset
        this.signed = signed
    }

    byte[] encode(String body) {
        (signed ? '\uFEFF' + body : body).getBytes(charset)
    }
}
