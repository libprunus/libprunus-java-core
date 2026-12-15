package org.libprunus.ai.openai.responses.fixture

import java.security.MessageDigest
import org.libprunus.ai.request.InlineMedia
import org.libprunus.ai.request.MediaType
import org.libprunus.core.bytes.Bytes

final class MediaSamples {
    static final byte[] PNG_HEADER = [0x89, 0x50, 0x4e, 0x47] as byte[]
    static final String PNG_BASE64 = 'iVBORw=='
    static final byte[] PDF_HEADER = '%PDF'.getBytes('US-ASCII')
    static final String PDF_BASE64 = 'JVBERg=='
    static final byte[] JPEG_HEADER = [0xff, 0xd8, 0xff] as byte[]
    static final String JPEG_BASE64 = '/9j/'

    static InlineMedia media(String mime, byte[] content, byte[] identified = content) {
        InlineMedia.builder().type(new MediaType(mime)).content(Bytes.copyOf(content))
            .contentHash(Bytes.copyOf(MessageDigest.getInstance('SHA-256').digest(identified))).build()
    }
}
