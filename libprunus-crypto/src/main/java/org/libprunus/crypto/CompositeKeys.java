package org.libprunus.crypto;

import static org.libprunus.crypto.algorithm.AlgorithmRegistry.AlgorithmIdentifier.ML_DSA_87_ECDSA_P384_SHA512;

import java.io.NotSerializableException;
import java.io.Serial;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.InvalidKeyException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECFieldFp;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;
import java.util.HexFormat;
import org.bouncycastle.crypto.params.MLDSAParameters;
import org.bouncycastle.crypto.params.MLDSAPrivateKeyParameters;
import org.bouncycastle.crypto.params.MLDSAPublicKeyParameters;

final class CompositeKeys {
    static final String EC_PROVIDER = "SunEC";
    private static final int SEED_BYTES = 32;
    private static final int ML_PUBLIC_BYTES = 2592;
    private static final int FIELD_BYTES = 384 / Byte.SIZE;
    private static final ECGenParameterSpec CURVE = new ECGenParameterSpec("secp384r1");
    private static final MLDSAParameters PARAMETERS = MLDSAParameters.ml_dsa_87;

    // Both DER structures have fixed widths and absent AlgorithmIdentifier parameters.
    private static final String IDENTIFIER = "300a06082b06010505070631";
    private static final byte[] PRIVATE_HEADER = HexFormat.of().parseHex("3071020100" + IDENTIFIER + "0460");
    private static final byte[] PUBLIC_HEADER = HexFormat.of().parseHex("30820a92" + IDENTIFIER + "03820a8200");
    private static final byte[] SCALAR_HEADER = HexFormat.of().parseHex("303e0201010430");
    private static final byte[] NAMED_CURVE = HexFormat.of().parseHex("a00706052b81040022");
    private static final int SCALAR_OFFSET = PRIVATE_HEADER.length + SEED_BYTES + SCALAR_HEADER.length;
    private static final int POINT_OFFSET = PUBLIC_HEADER.length + ML_PUBLIC_BYTES;
    private static final int PRIVATE_BYTES = SCALAR_OFFSET + FIELD_BYTES + NAMED_CURVE.length;
    private static final int PUBLIC_BYTES = POINT_OFFSET + 1 + 2 * FIELD_BYTES;

    private CompositeKeys() {}

    static KeyPair generate(SecureRandom random) throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC", EC_PROVIDER);
        generator.initialize(CURVE, random);
        KeyPair traditional = generator.generateKeyPair();
        byte[] seed = new byte[SEED_BYTES];
        random.nextBytes(seed);
        var lattice = new MLDSAPrivateKeyParameters(PARAMETERS, seed);
        try {
            ECPoint point = ((ECPublicKey) traditional.getPublic()).getW();
            byte[] publicDer = ByteBuffer.allocate(PUBLIC_BYTES)
                    .put(PUBLIC_HEADER)
                    .put(lattice.getPublicKey())
                    .put((byte) 4)
                    .put(field(point.getAffineX()))
                    .put(field(point.getAffineY()))
                    .array();
            byte[] scalar = field(((ECPrivateKey) traditional.getPrivate()).getS());
            try {
                byte[] privateDer = ByteBuffer.allocate(PRIVATE_BYTES)
                        .put(PRIVATE_HEADER)
                        .put(seed)
                        .put(SCALAR_HEADER)
                        .put(scalar)
                        .put(NAMED_CURVE)
                        .array();
                return new KeyPair(new VerificationKey(publicDer), new SigningKey(privateDer));
            } finally {
                Arrays.fill(scalar, (byte) 0);
            }
        } finally {
            lattice.destroy();
            Arrays.fill(seed, (byte) 0);
        }
    }

    private static byte[] field(BigInteger integer) {
        byte[] signed = integer.toByteArray();
        int length = Math.min(signed.length, FIELD_BYTES);
        byte[] result = new byte[FIELD_BYTES];
        System.arraycopy(signed, signed.length - length, result, FIELD_BYTES - length, length);
        Arrays.fill(signed, (byte) 0);
        return result;
    }

    static PrivateKey privateKey(byte[] der) throws GeneralSecurityException {
        requirePrivate(der);
        return new SigningKey(der.clone());
    }

    static PublicKey publicKey(byte[] der) throws GeneralSecurityException {
        requirePublic(der);
        return new VerificationKey(der.clone());
    }

    private static ECParameterSpec parameters() throws GeneralSecurityException {
        AlgorithmParameters parameters = AlgorithmParameters.getInstance("EC", EC_PROVIDER);
        parameters.init(CURVE);
        return parameters.getParameterSpec(ECParameterSpec.class);
    }

    private static boolean matches(byte[] der, int offset, byte[] value) {
        return Arrays.equals(der, offset, offset + value.length, value, 0, value.length);
    }

    static ECPrivateKeySpec requirePrivate(byte[] der) throws GeneralSecurityException {
        if (der.length != PRIVATE_BYTES
                || !matches(der, 0, PRIVATE_HEADER)
                || !matches(der, PRIVATE_HEADER.length + SEED_BYTES, SCALAR_HEADER)
                || !matches(der, SCALAR_OFFSET + FIELD_BYTES, NAMED_CURVE)) {
            throw new InvalidKeyException("Invalid composite private key");
        }
        BigInteger scalar = new BigInteger(1, der, SCALAR_OFFSET, FIELD_BYTES);
        ECParameterSpec parameters = parameters();
        if (scalar.signum() == 0 || scalar.compareTo(parameters.getOrder()) >= 0) {
            throw new InvalidKeyException("Invalid private scalar");
        }
        return new ECPrivateKeySpec(scalar, parameters);
    }

    static ECPublicKeySpec requirePublic(byte[] der) throws GeneralSecurityException {
        if (der.length != PUBLIC_BYTES || !matches(der, 0, PUBLIC_HEADER) || der[POINT_OFFSET] != 4) {
            throw new InvalidKeyException("Invalid composite public key");
        }
        BigInteger x = new BigInteger(1, der, POINT_OFFSET + 1, FIELD_BYTES);
        BigInteger y = new BigInteger(1, der, POINT_OFFSET + 1 + FIELD_BYTES, FIELD_BYTES);
        ECParameterSpec parameters = parameters();
        var curve = parameters.getCurve();
        BigInteger prime = ((ECFieldFp) curve.getField()).getP();
        if (x.compareTo(prime) >= 0
                || y.compareTo(prime) >= 0
                || !y.multiply(y)
                        .mod(prime)
                        .equals(x.multiply(x)
                                .add(curve.getA())
                                .multiply(x)
                                .add(curve.getB())
                                .mod(prime))) {
            throw new InvalidKeyException("Invalid public point");
        }
        return new ECPublicKeySpec(new ECPoint(x, y), parameters);
    }

    static SigningParts signingParts(PrivateKey key) throws GeneralSecurityException {
        byte[] der = key.getEncoded();
        if (der == null) {
            throw new InvalidKeyException("Missing private key encoding");
        }
        try {
            PrivateKey traditional = KeyFactory.getInstance("EC", EC_PROVIDER).generatePrivate(requirePrivate(der));
            byte[] seed = Arrays.copyOfRange(der, PRIVATE_HEADER.length, PRIVATE_HEADER.length + SEED_BYTES);
            return new SigningParts(traditional, new MLDSAPrivateKeyParameters(PARAMETERS, seed));
        } finally {
            Arrays.fill(der, (byte) 0);
        }
    }

    static VerificationParts verificationParts(PublicKey key) throws GeneralSecurityException {
        byte[] der = key.getEncoded();
        if (der == null) {
            throw new InvalidKeyException("Missing public key encoding");
        }
        PublicKey traditional = KeyFactory.getInstance("EC", EC_PROVIDER).generatePublic(requirePublic(der));
        var lattice =
                new MLDSAPublicKeyParameters(PARAMETERS, Arrays.copyOfRange(der, PUBLIC_HEADER.length, POINT_OFFSET));
        return new VerificationParts(traditional, lattice);
    }

    record SigningParts(PrivateKey traditional, MLDSAPrivateKeyParameters lattice) implements AutoCloseable {
        @Override
        public void close() {
            lattice.destroy();
        }

        @Override
        public String toString() {
            return "SigningParts[redacted]";
        }
    }

    record VerificationParts(PublicKey traditional, MLDSAPublicKeyParameters lattice) {}

    private static final class SigningKey implements PrivateKey {
        @Serial
        private static final long serialVersionUID = 1L;

        private final byte[] der;

        private enum State {
            ACTIVE,
            DESTROYED
        }

        private State state = State.ACTIVE;

        SigningKey(byte[] der) {
            this.der = der;
        }

        @Override
        public String getAlgorithm() {
            return ML_DSA_87_ECDSA_P384_SHA512.oid();
        }

        @Override
        public String getFormat() {
            return "PKCS#8";
        }

        @Override
        public synchronized byte[] getEncoded() {
            if (isDestroyed()) {
                throw new IllegalStateException("Private key has been destroyed");
            }
            return der.clone();
        }

        @Override
        public synchronized void destroy() {
            Arrays.fill(der, (byte) 0);
            state = State.DESTROYED;
        }

        @Override
        public synchronized boolean isDestroyed() {
            return state == State.DESTROYED;
        }

        @Serial
        private Object writeReplace() throws NotSerializableException {
            throw new NotSerializableException("Private key");
        }
    }

    private static final class VerificationKey implements PublicKey {
        @Serial
        private static final long serialVersionUID = 1L;

        private final byte[] der;

        VerificationKey(byte[] der) {
            this.der = der;
        }

        @Override
        public String getAlgorithm() {
            return ML_DSA_87_ECDSA_P384_SHA512.oid();
        }

        @Override
        public String getFormat() {
            return "X.509";
        }

        @Override
        public byte[] getEncoded() {
            return der.clone();
        }
    }
}
