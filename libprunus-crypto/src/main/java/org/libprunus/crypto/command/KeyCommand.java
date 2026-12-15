package org.libprunus.crypto.command;

import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Set;
import org.libprunus.core.file.OwnerOnlyFiles;
import org.libprunus.crypto.CompositeSignatures;
import org.libprunus.crypto.SigningKeyEnvelope;
import org.libprunus.crypto.algorithm.AlgorithmRegistry.AlgorithmIdentifier;

public final class KeyCommand {
    private KeyCommand() {}

    public static void main(String[] arguments) {
        try {
            parse(arguments).generate(System.out);
        } catch (GeneralSecurityException | IOException | RuntimeException failure) {
            System.err.println("Key generation failed");
            System.exit(1);
        }
    }

    private static Generation parse(String[] arguments) {
        if (arguments.length == 5 && "keygen".equals(arguments[0])) {
            if ("--kid".equals(arguments[1]) && "--out".equals(arguments[3])) {
                return new Generation(Path.of(arguments[4]), arguments[2]);
            }
            if ("--out".equals(arguments[1]) && "--kid".equals(arguments[3])) {
                return new Generation(Path.of(arguments[2]), arguments[4]);
            }
        }
        throw new IllegalArgumentException("Expected keygen --kid identifier --out path");
    }

    private record Generation(Path output, String identifier) {
        Generation {
            if (identifier.isEmpty() || output.toString().isEmpty()) {
                throw new IllegalArgumentException("Missing key identifier or path");
            }
        }

        void generate(PrintStream destination) throws GeneralSecurityException, IOException {
            var keys = CompositeSignatures.generate(AlgorithmIdentifier.ML_DSA_87_ECDSA_P384_SHA512);
            byte[] publicEnvelope = SigningKeyEnvelope.publicKey(identifier, keys.getPublic());
            byte[] privateEnvelope = SigningKeyEnvelope.privateKey(identifier, keys.getPrivate());
            try {
                writePrivate(privateEnvelope);
            } finally {
                Arrays.fill(privateEnvelope, (byte) 0);
            }
            destination.write(publicEnvelope);
            destination.flush();
            if (destination.checkError()) {
                throw new IOException("Public key output failed");
            }
        }

        private void writePrivate(byte[] envelope) throws IOException {
            var channel = Files.newByteChannel(
                    output,
                    Set.of(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE),
                    OwnerOnlyFiles.creationAttribute());
            try (channel) {
                var bytes = java.nio.ByteBuffer.wrap(envelope);
                while (bytes.hasRemaining()) {
                    channel.write(bytes);
                }
            } catch (IOException | RuntimeException failure) {
                Files.deleteIfExists(output);
                throw failure;
            }
        }
    }
}
