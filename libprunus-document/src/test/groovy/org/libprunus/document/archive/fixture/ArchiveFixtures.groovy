package org.libprunus.document.archive.fixture

import static java.nio.charset.StandardCharsets.UTF_8

import org.libprunus.document.archive.ArchiveNames
import org.libprunus.document.archive.ZipEncryption
import org.libprunus.document.archive.ZipLimits
import org.libprunus.document.archive.ZipMember
import org.libprunus.document.archive.ZipProtection
import org.libprunus.document.archive.ZipRequest

final class ArchiveFixtures {
    static final String PASSWORD_VALUE = "sample archive value"
    static final String INVALID_AES_PASSWORD_VALUE = "\uD800"
    static final String INVALID_ZIP_CRYPTO_PASSWORD_VALUE = "é"
    static final long DOS_TIMESTAMP = 0x28210000L
    static final List<ZipEncryption> MODES = [null, ZipEncryption.AES_256, ZipEncryption.ZIP_CRYPTO].asImmutable()

    static MeasuredInput source(String text) {
        new MeasuredInput(text.getBytes(UTF_8))
    }

    static ZipProtection protection(ZipEncryption encryption, char[] password) {
        encryption == null ? new ZipProtection.None() : new ZipProtection.Password(encryption, password)
    }

    static ZipLimits limits(int members, long bytes) {
        ZipLimits.builder().maximumMembers(members).maximumInputBytes(bytes).build()
    }

    static ZipRequest request(ArchiveNames.Batch nameBatch, List<ZipMember> members, ZipLimits limits,
            ZipProtection protection) {
        request(names: nameBatch, members: members, limits: limits, protection: protection, cancelled: NamingFixtures.RUNNING)
    }

    static ZipRequest request(Map options) {
        ZipRequest.builder()
                .names(options.names)
                .members(options.members)
                .limits(options.limits)
                .protection(options.protection)
                .cancelled(options.cancelled)
                .build()
    }

    static byte[] incompressible() {
        def data = new byte[262144]
        new Random(32489L).nextBytes(data)
        data
    }
}
