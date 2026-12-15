package org.libprunus.crypto;

import static org.libprunus.crypto.algorithm.AlgorithmRegistry.AlgorithmIdentifier.ML_DSA_87_ECDSA_P384_SHA512;

import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.util.Map;
import org.libprunus.core.credential.CredentialSource;
import org.libprunus.core.credential.FileCredentialSource;

/** A signing binding names its key id as recipient and its algorithm by dotted OID. */
public final class FileSigningCredentialSource implements CredentialSource {
    private final FileCredentialSource source;
    private final SigningKeyEnvelope.Kind kind;

    public FileSigningCredentialSource(Map<Binding, Path> files, int maximumBytes, SigningKeyEnvelope.Kind kind) {
        source = new FileCredentialSource(Purpose.SIGNING, files, maximumBytes);
        this.kind = kind;
    }

    @Override
    public CredentialUseResult useOnce(CredentialUseRequest request, CredentialConsumer consumer) {
        Binding binding = request.binding();
        if (request.purpose() != Purpose.SIGNING
                || binding.algorithm()
                        .filter(ML_DSA_87_ECDSA_P384_SHA512.oid()::equals)
                        .isEmpty()) {
            return CredentialUseResult.UNAVAILABLE;
        }
        var borrow = new Borrow(binding.recipient(), consumer);
        CredentialUseResult result = source.useOnce(new Use(Purpose.SIGNING, binding), borrow);
        return switch (result) {
            case UNAVAILABLE -> CredentialUseResult.UNAVAILABLE;
            case USED -> borrow.result;
        };
    }

    private final class Borrow implements CredentialConsumer {
        private final String kid;
        private final CredentialConsumer consumer;
        private CredentialUseResult result = CredentialUseResult.UNAVAILABLE;

        Borrow(String kid, CredentialConsumer consumer) {
            this.kid = kid;
            this.consumer = consumer;
        }

        @Override
        public void use(char[] document) {
            try {
                result = CredentialSource.lend(SigningKeyEnvelope.read(document, kid, kind), consumer);
            } catch (GeneralSecurityException invalid) {
                result = CredentialUseResult.UNAVAILABLE;
            }
        }
    }
}
