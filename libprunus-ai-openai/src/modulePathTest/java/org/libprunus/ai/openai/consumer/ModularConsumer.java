package org.libprunus.ai.openai.consumer;

import com.sun.source.util.JavacTask;
import java.io.IOException;
import java.io.Writer;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Locale;
import javax.tools.Diagnostic;
import javax.tools.DiagnosticCollector;
import javax.tools.JavaFileObject;
import javax.tools.SimpleJavaFileObject;
import javax.tools.ToolProvider;
import org.libprunus.ai.catalog.AdapterIdentity;
import org.libprunus.ai.catalog.AdapterName;
import org.libprunus.ai.catalog.AdapterVersion;
import org.libprunus.ai.catalog.OperationRoute;
import org.libprunus.ai.catalog.ReceptionLimits;
import org.libprunus.ai.client.ModelClient;
import org.libprunus.ai.identity.AccountId;
import org.libprunus.ai.identity.Delivery;
import org.libprunus.ai.identity.DestinationBinding;
import org.libprunus.ai.identity.EndpointId;
import org.libprunus.ai.identity.Operation;
import org.libprunus.ai.identity.ProcessingId;
import org.libprunus.ai.identity.ReceiverId;
import org.libprunus.ai.openai.registration.OpenAi;
import org.libprunus.ai.openai.responses.fixture.ResponsesRegistration;
import org.libprunus.ai.request.InstructionBindings;

public final class ModularConsumer {
    private static final Duration SHUTDOWN_BUDGET = Duration.ofSeconds(10);
    private static final String RESPONSES_PACKAGE = "org.libprunus.ai.openai.responses";
    private static final int RESPONSE_RECORD_BYTES = 4_096;

    private ModularConsumer() {}

    public static void main(String[] arguments) throws IOException, InterruptedException {
        if (arguments.length != 2) {
            throw new AssertionError("Expected the candidate artifact version and test compile module path");
        }
        var consumerModule = ModularConsumer.class.getModule();
        var openAiModule = OpenAi.class.getModule();
        requireModule(consumerModule, "org.libprunus.ai.openai.consumer");
        requireModule(openAiModule, "org.libprunus.ai.openai");
        requireModule(ModelClient.class.getModule(), "org.libprunus.ai");
        verifyResponsesCompilationBoundary(openAiModule, arguments[1]);
        if (!openAiModule.getPackages().contains(RESPONSES_PACKAGE)
                || openAiModule.isExported(RESPONSES_PACKAGE, consumerModule)
                || openAiModule.isOpen(RESPONSES_PACKAGE, consumerModule)) {
            throw new AssertionError("The OpenAI Responses implementation must stay encapsulated");
        }

        var operation = new OperationRoute(Operation.GENERATE, Delivery.SINGLE, new ProcessingId("standard"));
        var destination =
                new DestinationBinding(new EndpointId("catalog"), new ReceiverId("receiver"), new AccountId("account"));
        var reception = ReceptionLimits.builder()
                .recordBytes(RESPONSE_RECORD_BYTES)
                .records(1)
                .build();
        var fixture = new ResponsesRegistration();
        var registration = fixture.build(operation, ResponsesRegistration.REMOTE_MODEL, destination, reception);
        var client = ModelClient.builder()
                .endpoint(fixture.endpoint(destination))
                .model(registration.model())
                .protocol(OpenAi.protocols())
                .instructions(InstructionBindings.of(List.of()))
                .maximumConcurrentExchanges(1)
                .build();
        try {
            if (client.isTerminated()) {
                throw new AssertionError("The HTTP transport must be running after ModelClient builds");
            }
            var description = client.catalog()
                    .describe(registration.model().identity().key())
                    .orElseThrow(
                            () -> new AssertionError("The configured Responses model is missing from the catalog"));
            var expectedArtifact =
                    new AdapterIdentity(new AdapterName("libprunus-ai-openai"), new AdapterVersion(arguments[0]));
            if (!expectedArtifact.equals(description.adapter())) {
                throw new AssertionError("Unexpected OpenAI Responses artifact " + description.adapter());
            }
        } finally {
            client.shutdown();
            if (client.awaitTermination(SHUTDOWN_BUDGET) != org.libprunus.ai.client.CloseOutcome.TERMINATED) {
                throw new AssertionError("Timed out waiting for ModelClient transport termination");
            }
        }
    }

    private static void requireModule(Module module, String expectedName) {
        if (!expectedName.equals(module.getName())) {
            throw new AssertionError("Expected module " + expectedName + ", got " + module);
        }
    }

    private static void verifyResponsesCompilationBoundary(Module openAiModule, String modulePath) throws IOException {
        var openAiModuleName = openAiModule.getName();
        var descriptor = SimpleJavaFileObject.forSource(
                URI.create("memory:///module-info.java"),
                "module org.libprunus.ai.openai.probe { requires " + openAiModuleName + "; }");
        var source = SimpleJavaFileObject.forSource(
                URI.create("memory:///probe/ResponsesInternals.java"),
                "package probe; record ResponsesInternals(" + RESPONSES_PACKAGE + ".ResponsesProtocol protocol) {}");
        var compiler = ToolProvider.getSystemJavaCompiler();
        var diagnostics = new DiagnosticCollector<JavaFileObject>();
        try (var files = compiler.getStandardFileManager(diagnostics, Locale.ROOT, StandardCharsets.UTF_8)) {
            var task = (JavacTask) compiler.getTask(
                    Writer.nullWriter(),
                    files,
                    diagnostics,
                    List.of("--module-path", modulePath),
                    List.of(),
                    List.of(descriptor, source));
            task.analyze();
        }

        var errors = diagnostics.getDiagnostics().stream()
                .filter(diagnostic -> diagnostic.getKind() == Diagnostic.Kind.ERROR)
                .toList();
        var exportRefusal = "package " + RESPONSES_PACKAGE + " is declared in module " + openAiModuleName
                + ", which does not export it";
        if (errors.size() == 1) {
            var error = errors.getFirst();
            if (source.equals(error.getSource())
                    && error.getCode().equals("compiler.err.package.not.visible")
                    && error.getMessage(Locale.ROOT).contains(exportRefusal)) {
                return;
            }
        }
        throw new AssertionError(
                "Expected the named compiler to reject access to " + RESPONSES_PACKAGE + ": " + errors);
    }
}
