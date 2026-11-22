package org.libprunus.crypto.zip;

/** How each entry of an encrypted zip is locked. */
public enum ZipEncryption {
    /** WinZip AE-2 with AES-256. */
    AES_256,
    /** Traditional PKWARE encryption: weak, for archives that must open in tools without AES support. */
    ZIP_CRYPTO
}
