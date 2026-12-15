package org.libprunus.ai.request;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Optional;
import org.libprunus.ai.request.CommittedHistory.Issuer.Sequence;
import org.libprunus.core.bytes.Bytes;

final class CommittedTurn {
    final Bytes sequence;
    final int results;
    private final Bytes digest;

    final int leadingBytes;
    final Optional<Bytes> source;

    CommittedTurn(Sequence value, Optional<Bytes> source) {
        sequence = value.bytes();
        results = value.results();
        leadingBytes = value.leadingBytes();
        this.source = source;
        if (leadingBytes != 0
                && (leadingBytes < 3
                        || leadingBytes >= sequence.size()
                        || sequence.asReadOnlyBuffer().get(leadingBytes - 1) != ',')) {
            throw new IllegalArgumentException("Invalid leading input boundary");
        }
        try {
            var hash = MessageDigest.getInstance("SHA-256");
            hash.update(sequence.asReadOnlyBuffer());
            digest = Bytes.copyOf(hash.digest());
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException(unavailable);
        }
    }

    private CommittedTurn(CommittedTurn original, Optional<Bytes> source) {
        sequence = original.sequence;
        results = original.results;
        leadingBytes = original.leadingBytes;
        digest = original.digest;
        this.source = source;
    }

    CommittedTurn bind(Optional<Bytes> source) {
        return new CommittedTurn(this, source);
    }

    CommittedTurn leading() {
        var prefix = new byte[leadingBytes];
        sequence.asReadOnlyBuffer().get(prefix);
        prefix[leadingBytes - 1] = ']';
        return new CommittedTurn(new Sequence(Bytes.copyOf(prefix), 0, 0), source);
    }

    Bytes digest() {
        return digest;
    }
}
