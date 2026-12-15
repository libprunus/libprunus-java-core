package org.libprunus.ai.identity.fixture

import java.lang.classfile.ClassFile
import java.lang.reflect.AccessFlag
import java.nio.file.Files
import java.nio.file.Path
import java.util.jar.JarFile
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.IdentityText
import org.libprunus.ai.identity.IdentityText.Disclosure

final class IdentityContracts {
    private static final Set<String> PROVIDER_NAMES = Set.of(
        'ObjectVersion', 'ProviderCallId', 'ProviderItemId', 'ProviderResponseId', 'RemoteBatchId', 'RemoteFileId')
    private static final Map<String, Contract> CONTRACTS = [
        AccountId: new Contract('account id', 'Account id is required', Representation.PRINTED_TEXT),
        AdapterName: new Contract('adapter name', 'Adapter name is required', Representation.PRINTED_TEXT),
        AdapterVersion: new Contract('adapter version', 'Adapter version is required', Representation.PRINTED_TEXT),
        BackendId: new Contract('backend id', 'Backend id is required', Representation.PRINTED_TEXT),
        BatchId: new Contract('batch id', 'Batch id is required', Representation.PRINTED_TEXT),
        BatchStageId: new Contract('batch stage id', 'Batch stage id is required', Representation.PRINTED_TEXT),
        CacheDomain: new Contract('cache domain', 'Cache domain is required', Representation.PRINTED_TEXT),
        CatalogId: new Contract('catalog id', 'Catalog id is required', Representation.PRINTED_TEXT),
        ContextBand: new Contract('context band', 'Context band is required', Representation.PRINTED_TEXT),
        CredentialSourceId: new Contract('credential source id', 'Credential source id is required', Representation.REDACTED_TEXT),
        CustomId: new Contract('custom id', 'Custom id is required', Representation.PRINTED_TEXT),
        DescriptorId: new Contract('descriptor id', 'Descriptor id is required', Representation.PRINTED_TEXT),
        EndpointId: new Contract('endpoint id', 'Endpoint id is required', Representation.PRINTED_TEXT),
        ErasureMethodId: new Contract('erasure method', 'Erasure method is required', Representation.PRINTED_TEXT),
        ExchangeId: new Contract('exchange id', 'Exchange id is required', Representation.PRINTED_TEXT),
        InstanceId: new Contract('instance id', 'Instance id is required', Representation.PRINTED_TEXT),
        MeteringRuleId: new Contract('metering rule id', 'Metering rule id is required', Representation.PRINTED_TEXT),
        ModelKey: new Contract('model key', 'Model key is required', Representation.PRINTED_TEXT),
        ModelRevision: new Contract('model revision', 'Model revision is required', Representation.PRINTED_TEXT),
        ObjectVersion: new Contract('object version', 'Object version is required', Representation.PRINTED_TEXT),
        PriceVersionId: new Contract('price version id', 'Price version id is required', Representation.PRINTED_TEXT),
        ProcessingId: new Contract('processing id', 'Processing id is required', Representation.PRINTED_TEXT),
        ProtocolId: new Contract('protocol id', 'Protocol id is required', Representation.PRINTED_TEXT),
        ProviderCallId: new Contract('provider call id', 'Provider call id is required', Representation.PRINTED_TEXT),
        ProviderItemId: new Contract('provider item id', 'Provider item id is required', Representation.PRINTED_TEXT),
        ProviderResponseId: new Contract('provider response id', 'Provider response id is required', Representation.PRINTED_TEXT),
        QuotaDomain: new Contract('quota domain', 'Quota domain is required', Representation.PRINTED_TEXT),
        ReadAttemptId: new Contract('read attempt id', 'Read attempt id is required', Representation.REDACTED_TEXT),
        ReadFenceId: new Contract('read fence id', 'Read fence id is required', Representation.REDACTED_TEXT),
        ReadPermitId: new Contract('read permit id', 'Read permit id is required', Representation.REDACTED_TEXT),
        ReceiverId: new Contract('receiver id', 'Receiver id is required', Representation.PRINTED_TEXT),
        RegionId: new Contract('region', 'Region is required', Representation.PRINTED_TEXT),
        RemoteBatchId: new Contract('remote batch id', 'Remote batch id is required', Representation.PRINTED_TEXT),
        RemoteFileId: new Contract('remote file id', 'Remote file id is required', Representation.PRINTED_TEXT),
        SearchBillingUnit: new Contract('search billing unit', 'Search billing unit is required', Representation.PRINTED_TEXT),
        SearchConversionVersion: new Contract('search conversion version', 'Search conversion version is required', Representation.PRINTED_TEXT),
        SendDomain: new Contract('send domain', 'Send domain is required', Representation.PRINTED_TEXT),
        SlotReservationId: new Contract('slot reservation id', 'Slot reservation id is required', Representation.PRINTED_TEXT),
        ToolNamingRuleId: new Contract('tool naming rule id', 'Tool naming rule id is required', Representation.PRINTED_TEXT)
    ].asImmutable()
    private static final String ROOT = 'org/libprunus/ai/'
    private static final String BASE = ROOT + 'identity/IdentityText'
    private static final List<Class<?>> TYPES = discover()

    static List<Class<?>> types() {
        assert !TYPES.isEmpty()
        assert TYPES.size() == CONTRACTS.size()
        assert TYPES*.simpleName.toSet() == CONTRACTS.keySet()
        TYPES
    }

    static List<Class<?>> genericTypes() {
        types().findAll { it.simpleName != 'RegionId' }
    }

    static List<Class<?>> registeredTypes() {
        genericTypes().findAll { !PROVIDER_NAMES.contains(it.simpleName) }
    }

    static List<Class<?>> providerTypes() {
        genericTypes().findAll { PROVIDER_NAMES.contains(it.simpleName) }
    }

    static Contract contract(Class<?> type) {
        CONTRACTS[type.simpleName]
    }

    static IdentityText create(Class<?> type, String text, ConstructionBounds bounds) {
        type.metaClass.invokeConstructor([text, bounds] as Object[])
    }

    static String rawValue(IdentityText value) {
        contract(value.class).representation().read(value)
    }

    private enum Representation {
        PRINTED_TEXT(Disclosure.PRINTED),
        REDACTED_TEXT(Disclosure.REDACTED)

        private final Disclosure disclosure

        Representation(Disclosure disclosure) {
            this.disclosure = disclosure
        }

        String read(IdentityText value) {
            switch (this) {
                case PRINTED_TEXT:
                case REDACTED_TEXT: return value.text()
            }
            throw new AssertionError(this)
        }
    }

    record Contract(String subject, String requiredMessage, Representation representation) {
        String rendering(Class<?> type, String text) {
            switch (representation.disclosure) {
                case Disclosure.PRINTED: return "${type.simpleName}[text=${text}]"
                case Disclosure.REDACTED: return type.simpleName
            }
            throw new AssertionError(representation)
        }
    }

    private static List<Class<?>> discover() {
        def origin = Path.of(IdentityText.protectionDomain.codeSource.location.toURI())
        if (Files.isDirectory(origin)) {
            return Files.walk(origin.resolve(ROOT)).withCloseable { paths ->
                paths.filter { Files.isRegularFile(it) && it.fileName.toString().endsWith('.class') }
                    .map { subtype(Files.readAllBytes(it)) }.filter { it != null }.sorted().toList()
                    .collect { IdentityText.classLoader.loadClass(it) }.asImmutable()
            }
        }
        new JarFile(origin.toFile()).withCloseable { jar ->
            jar.stream().filter { it.name.startsWith(ROOT) && it.name.endsWith('.class') }
                .map { jar.getInputStream(it).withCloseable { stream -> subtype(stream.readAllBytes()) } }
                .filter { it != null }.sorted().toList()
                .collect { IdentityText.classLoader.loadClass(it) }.asImmutable()
        }
    }

    private static String subtype(byte[] bytes) {
        def model = ClassFile.of().parse(bytes)
        def flags = model.flags()
        if (flags.has(AccessFlag.FINAL) && !flags.has(AccessFlag.ABSTRACT) &&
            model.superclass().map { it.asInternalName() }.orElse('') == BASE) {
            return model.thisClass().asInternalName().replace('/', '.')
        }
        null
    }
}
