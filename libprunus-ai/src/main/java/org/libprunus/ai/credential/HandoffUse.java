package org.libprunus.ai.credential;

import java.util.Arrays;
import org.jspecify.annotations.Nullable;
import org.libprunus.ai.identity.ModelKey;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.core.annotation.NotApi;
import org.libprunus.core.credential.CredentialSource;
import org.libprunus.core.credential.CredentialSource.CredentialConsumer;

@NotApi
public final class HandoffUse {
    private HandoffUse() {}

    public static void send(CredentialSource source, ModelKey model, CredentialConsumer send) {
        var request =
                new CredentialSource.Use(CredentialSource.Purpose.MODEL, CredentialSource.Binding.model(model.text()));
        var callback = new Callback(send);
        try {
            source.useOnce(request, callback);
        } catch (RuntimeException failure) {
            RuleRefusal.record(RefusalRule.SOURCE, "credential use");
        } finally {
            callback.close();
        }
    }

    private static final class Callback implements CredentialConsumer {
        private final Thread owner = Thread.currentThread();
        private @Nullable CredentialConsumer action;

        Callback(CredentialConsumer action) {
            this.action = action;
        }

        @Override
        public void use(char[] material) {
            try {
                if (Thread.currentThread() != owner) return;
                var selected = action;
                action = null;
                if (selected != null) selected.use(material);
            } finally {
                Arrays.fill(material, Character.MIN_VALUE);
            }
        }

        void close() {
            action = null;
        }
    }
}
