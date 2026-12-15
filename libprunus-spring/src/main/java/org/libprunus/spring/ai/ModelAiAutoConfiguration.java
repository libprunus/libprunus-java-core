package org.libprunus.spring.ai;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;
import org.libprunus.ai.catalog.ModelRegistration;
import org.libprunus.ai.client.CloseOutcome;
import org.libprunus.ai.client.ModelClient;
import org.libprunus.ai.identity.CredentialSourceId;
import org.libprunus.ai.logging.RefusalRule;
import org.libprunus.ai.logging.RuleRefusal;
import org.libprunus.ai.routing.EndpointRegistration;
import org.libprunus.core.credential.CredentialSource;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.context.properties.bind.BindException;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

@AutoConfiguration
@ConditionalOnClass(name = "org.libprunus.ai.client.ModelClient")
@ConditionalOnBooleanProperty(name = "libprunus.ai.enabled")
public final class ModelAiAutoConfiguration {

    private static final String NEVER = "never";
    private static final String ENDPOINTS = "libprunus.ai.endpoints";
    private static final String MODELS = "libprunus.ai.models";
    private static final String CREDENTIAL_SOURCES = "libprunus.ai.credential-sources";
    private static final String STOP_TIMEOUT = "libprunus.ai.stop-timeout";
    private static final Duration DEFAULT_STOP_TIMEOUT = Duration.ofSeconds(30);

    ModelAiAutoConfiguration(Environment environment) {
        Binder binder = Binder.get(environment);
        requireHiddenValues(binder, "management.endpoint.env.show-values");
        requireHiddenValues(binder, "management.endpoint.configprops.show-values");
    }

    @Configuration(proxyBeanMethods = false)
    @ConditionalOnMissingBean(ModelClient.class)
    static class DefaultClientConfiguration {

        @Bean
        ManagedClient managedModelClient(ModelClient.Builder builder, Environment environment, BeanFactory beans) {
            Binder settings = Binder.get(environment);
            settings.bind("libprunus.ai.maximum-concurrent-exchanges", Integer.class)
                    .ifBound(builder::maximumConcurrentExchanges);
            settings.bind("libprunus.ai.frozen-request-bytes", Integer.class).ifBound(builder::frozenRequestBytes);
            Duration stopTimeout = bindReference(
                    STOP_TIMEOUT,
                    () -> settings.bind(STOP_TIMEOUT, Duration.class).orElse(DEFAULT_STOP_TIMEOUT));
            if (stopTimeout.isZero() || stopTimeout.isNegative()) {
                RuleRefusal.record(RefusalRule.BINDING, STOP_TIMEOUT);
                throw new IllegalStateException(STOP_TIMEOUT + " must be positive");
            }
            registerReferences(settings, ENDPOINTS, EndpointRegistration.class, beans, builder::endpoint);
            registerReferences(settings, MODELS, ModelRegistration.class, beans, builder::model);
            Map<String, String> sources = bindReference(
                    CREDENTIAL_SOURCES,
                    () -> settings.bind(CREDENTIAL_SOURCES, Bindable.mapOf(String.class, String.class))
                            .orElse(Map.of()));
            sources.forEach(sourceRegistration(beans, builder));
            return new ManagedClient(builder.build(), stopTimeout);
        }

        @Bean(destroyMethod = "")
        ModelClient modelClient(ManagedClient managed) {
            return managed.client();
        }

        private static BiConsumer<String, String> sourceRegistration(BeanFactory beans, ModelClient.Builder builder) {
            return (identity, reference) -> {
                CredentialSource source = resolve(beans, reference, CredentialSource.class, CREDENTIAL_SOURCES);
                builder.credentialSource(new CredentialSourceId(identity), source);
            };
        }

        private static <T> void registerReferences(
                Binder settings, String property, Class<T> type, BeanFactory beans, Consumer<T> registration) {
            List<String> references = bindReference(
                    property,
                    () -> settings.bind(property, Bindable.listOf(String.class)).orElse(List.of()));
            for (String reference : references) {
                registration.accept(resolve(beans, reference, type, property));
            }
        }

        private static <T> T bindReference(String property, Supplier<T> binding) {
            try {
                return binding.get();
            } catch (BindException _) {
                // Binding failures may retain the rejected property value.
                throw invalidReference(property);
            }
        }

        private static <T> T resolve(BeanFactory beans, String reference, Class<T> type, String property) {
            if (!beans.containsBean(reference) || !beans.isTypeMatch(reference, type)) {
                throw invalidReference(property);
            }
            return beans.getBean(reference, type);
        }

        private static IllegalStateException invalidReference(String property) {
            RuleRefusal.record(RefusalRule.BINDING, property);
            return new IllegalStateException(property + " has no usable registered value");
        }
    }

    record ManagedClient(ModelClient client, Duration stopTimeout) implements DisposableBean {
        @Override
        public void destroy() throws InterruptedException {
            client.shutdown();
            try {
                if (client.awaitTermination(stopTimeout) != CloseOutcome.TERMINATED) {
                    throw new IllegalStateException("Model client did not drain within " + STOP_TIMEOUT);
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
                throw interrupted;
            }
        }
    }

    private static void requireHiddenValues(Binder binder, String property) {
        String setting;
        try {
            setting = binder.bind(property, String.class).orElse(NEVER);
        } catch (BindException _) {
            // Binding failures may retain the rejected property value.
            throw unsafeDisclosure(property);
        }
        if (!NEVER.equalsIgnoreCase(setting.strip())) {
            throw unsafeDisclosure(property);
        }
    }

    private static IllegalStateException unsafeDisclosure(String property) {
        RuleRefusal.record(RefusalRule.CONSTRAINT, property);
        return new IllegalStateException(property + " must be never");
    }
}
