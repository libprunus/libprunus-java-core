package org.libprunus.crypto.zip.fixture

final class ZipCountNames {

    static final List<String> NAMES = (0..<65_536).collect { int index ->
        "entry-" + Integer.toString(index).padLeft(5, '0')
    }.asImmutable()
}
