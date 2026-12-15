package org.libprunus.crypto.algorithm;

import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

public final class AlgorithmRegistry {
    public record AlgorithmIdentifier(String oid) {
        public static final AlgorithmIdentifier ML_DSA_87_ECDSA_P384_SHA512 =
                new AlgorithmIdentifier("1.3.6.1.5.5.7.6.49");

        public AlgorithmIdentifier {
            Objects.requireNonNull(oid);
        }
    }

    public interface AlgorithmImplementation {
        KeyPair generate() throws GeneralSecurityException;

        byte[] sign(PrivateKey key, byte[] message) throws GeneralSecurityException;

        boolean verify(PublicKey key, byte[] message, byte[] signature) throws GeneralSecurityException;
    }

    private final Map<AlgorithmIdentifier, AlgorithmImplementation> implementations;

    public AlgorithmRegistry() {
        this(Map.of());
    }

    private AlgorithmRegistry(Map<AlgorithmIdentifier, AlgorithmImplementation> implementations) {
        this.implementations = implementations;
    }

    public AlgorithmRegistry register(AlgorithmIdentifier identifier, AlgorithmImplementation implementation) {
        var updated = new HashMap<>(implementations);
        updated.put(identifier, implementation);
        return new AlgorithmRegistry(Map.copyOf(updated));
    }

    public AlgorithmImplementation resolve(AlgorithmIdentifier identifier) throws GeneralSecurityException {
        var implementation = implementations.get(identifier);
        if (implementation == null) {
            throw new GeneralSecurityException("No implementation for the requested algorithm");
        }
        return implementation;
    }
}
