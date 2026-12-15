package org.libprunus.json;

import org.libprunus.core.bytes.Bytes;

interface ByteSink extends Utf8Sink {

    Bytes seal();
}
