package org.libprunus.crypto;

import static org.libprunus.crypto.algorithm.AlgorithmRegistry.AlgorithmIdentifier.ML_DSA_87_ECDSA_P384_SHA512;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.InvalidKeyException;
import java.security.KeyPair;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.SignatureException;
import java.util.Arrays;
import org.bouncycastle.crypto.CryptoException;
import org.bouncycastle.crypto.params.ParametersWithContext;
import org.bouncycastle.crypto.params.ParametersWithRandom;
import org.bouncycastle.crypto.signers.MLDSASigner;
import org.libprunus.crypto.algorithm.AlgorithmRegistry;
import org.libprunus.crypto.algorithm.AlgorithmRegistry.AlgorithmIdentifier;
import org.libprunus.crypto.algorithm.AlgorithmRegistry.AlgorithmImplementation;

public final class CompositeSignatures {
    private static final AlgorithmRegistry ALGORITHMS =
            new AlgorithmRegistry().register(ML_DSA_87_ECDSA_P384_SHA512, new MlDsa87EcdsaP384());

    private CompositeSignatures() {}

    public record CompositeSignature(AlgorithmIdentifier algorithm, byte[] bytes) {
        public CompositeSignature {
            bytes = bytes.clone();
        }

        @Override
        public byte[] bytes() {
            return bytes.clone();
        }
    }

    public enum VerificationResult {
        VALID,
        INVALID
    }

    public static KeyPair generate(AlgorithmIdentifier algorithm) throws GeneralSecurityException {
        return ALGORITHMS.resolve(algorithm).generate();
    }

    /** The message is the complete signing input, including any protected algorithm header. */
    public static CompositeSignature sign(PrivateKey key, byte[] message) throws GeneralSecurityException {
        AlgorithmIdentifier algorithm = new AlgorithmIdentifier(key.getAlgorithm());
        return new CompositeSignature(algorithm, ALGORITHMS.resolve(algorithm).sign(key, message));
    }

    public static VerificationResult verify(PublicKey key, byte[] message, CompositeSignature signature)
            throws GeneralSecurityException {
        AlgorithmIdentifier algorithm = signature.algorithm();
        if (algorithm == null || !algorithm.oid().equals(key.getAlgorithm())) {
            return VerificationResult.INVALID;
        }
        AlgorithmImplementation implementation;
        try {
            implementation = ALGORITHMS.resolve(algorithm);
        } catch (GeneralSecurityException unknown) {
            return VerificationResult.INVALID;
        }
        try {
            return implementation.verify(key, message, signature.bytes)
                    ? VerificationResult.VALID
                    : VerificationResult.INVALID;
        } catch (InvalidKeyException | SignatureException invalid) {
            return VerificationResult.INVALID;
        }
    }

    private static final class MlDsa87EcdsaP384 implements AlgorithmImplementation {
        private static final byte[] PREFIX = "CompositeAlgorithmSignatures2025".getBytes(StandardCharsets.US_ASCII);
        private static final byte[] LABEL = "COMPSIG-MLDSA87-ECDSA-P384-SHA512".getBytes(StandardCharsets.US_ASCII);
        private static final String TRADITIONAL_SIGNATURE = "SHA384withECDSA";
        private static final int ML_SIGNATURE_BYTES = 4627;
        private static final SecureRandom RANDOM = new SecureRandom();

        @Override
        public KeyPair generate() throws GeneralSecurityException {
            return CompositeKeys.generate(RANDOM);
        }

        @Override
        public byte[] sign(PrivateKey key, byte[] message) throws GeneralSecurityException {
            byte[] representative = representative(message);
            try (var parts = CompositeKeys.signingParts(key)) {
                var lattice = new MLDSASigner();
                lattice.init(true, new ParametersWithContext(new ParametersWithRandom(parts.lattice(), RANDOM), LABEL));
                lattice.update(representative, 0, representative.length);
                byte[] first = lattice.generateSignature();
                Signature traditional = Signature.getInstance(TRADITIONAL_SIGNATURE, CompositeKeys.EC_PROVIDER);
                traditional.initSign(parts.traditional(), RANDOM);
                traditional.update(representative);
                byte[] second = traditional.sign();
                return ByteBuffer.allocate(first.length + second.length)
                        .put(first)
                        .put(second)
                        .array();
            } catch (CryptoException failure) {
                throw new SignatureException("Composite signing failed");
            }
        }

        @Override
        public boolean verify(PublicKey key, byte[] message, byte[] signature) throws GeneralSecurityException {
            if (signature.length <= ML_SIGNATURE_BYTES) {
                return false;
            }
            var parts = CompositeKeys.verificationParts(key);
            byte[] representative = representative(message);
            var lattice = new MLDSASigner();
            lattice.init(false, new ParametersWithContext(parts.lattice(), LABEL));
            lattice.update(representative, 0, representative.length);
            if (!lattice.verifySignature(Arrays.copyOf(signature, ML_SIGNATURE_BYTES))) {
                return false;
            }
            Signature traditional = Signature.getInstance(TRADITIONAL_SIGNATURE, CompositeKeys.EC_PROVIDER);
            traditional.initVerify(parts.traditional());
            traditional.update(representative);
            return traditional.verify(signature, ML_SIGNATURE_BYTES, signature.length - ML_SIGNATURE_BYTES);
        }

        private static byte[] representative(byte[] message) throws GeneralSecurityException {
            byte[] hash = MessageDigests.digest(MessageDigests.DigestAlgorithm.SHA_512, message)
                    .bytes();
            // The application context is empty. The ML-DSA primitive separately takes the label as its context.
            return ByteBuffer.allocate(PREFIX.length + LABEL.length + 1 + hash.length)
                    .put(PREFIX)
                    .put(LABEL)
                    .put((byte) 0)
                    .put(hash)
                    .array();
        }
    }
}
