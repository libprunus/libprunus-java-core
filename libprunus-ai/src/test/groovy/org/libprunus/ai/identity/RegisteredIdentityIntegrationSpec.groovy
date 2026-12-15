package org.libprunus.ai.identity

import static org.libprunus.ai.admission.fixture.AdmissionTestData.admission
import static org.libprunus.ai.admission.fixture.AdmissionTestData.slotReservation
import static org.libprunus.ai.construction.ConstructionBounds.PROFILE
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.unrestrictedIdentifiers
import static org.libprunus.ai.identity.fixture.IdentityTestData.destination
import static org.libprunus.ai.identity.fixture.RegisteredIdentifierBoundary.AT_CAP
import static org.libprunus.ai.identity.fixture.RegisteredIdentifierBoundary.OVER_CAP
import static org.libprunus.ai.identity.fixture.RegisteredIdentifierBoundary.UNICODE_WITH_SPACES
import static org.libprunus.ai.routing.fixture.RoutingTestData.endpoint
import static org.libprunus.ai.routing.fixture.RoutingTestData.endpointBuilder
import static org.libprunus.ai.routing.fixture.RoutingTestData.slotCandidate

import org.libprunus.ai.admission.SlotReservationId
import org.libprunus.ai.catalog.AdapterName
import org.libprunus.ai.catalog.AdapterVersion
import org.libprunus.ai.catalog.ErasureMethodId
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.identity.fixture.ModelIdentityBuilder
import org.libprunus.ai.routing.PhysicalSlot
import spock.lang.Specification

class RegisteredIdentityIntegrationSpec extends Specification {
    private static final String PRINTABLE_AT_CAP = '!' + AT_CAP.substring(1, AT_CAP.length() - 1) + '~'

    def "#entry preserves #sample exactly"() {
        when:
        def retained = retain(entry, supplied, bounds)

        then:
        retained == supplied

        where:
        [entry, [sample, supplied, bounds]] << [
            Entry.values().toList(),
            [
                ['visible ASCII at the inclusive cap', PRINTABLE_AT_CAP, PROFILE],
                ['Unicode with spaces under the unrestricted alphabet', UNICODE_WITH_SPACES, unrestrictedIdentifiers()]
            ]
        ].combinations()
    }

    def "#entry rejects the same Unicode identifier under the default alphabet"() {
        when:
        retain(entry, UNICODE_WITH_SPACES, PROFILE)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Registered identifier must use visible ASCII'

        where:
        entry << Entry.values().toList()
    }

    def "#entry refuses #scenario with the registered identifier diagnostic"() {
        given:

        when:
        retain(entry, supplied, PROFILE)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Invalid registered identifier'

        where:
        [entry, [scenario, supplied]] << [
            Entry.values().toList(),
            [
                ['empty text', ''],
                ['over-cap text', OVER_CAP],
                ['an unpaired surrogate', 'id' + String.valueOf((char) 0xD800)]
            ]
        ].combinations()
    }

    private static String retain(Entry entry, String text, ConstructionBounds bounds) {
        switch (entry) {
            case Entry.ADAPTER_NAME:
                return new AdapterName(text, bounds).text()
            case Entry.ADAPTER_VERSION:
                return new AdapterVersion(text, bounds).text()
            case Entry.ERASURE_METHOD:
                return new ErasureMethodId(text, bounds).text()
            case Entry.TOOL_NAMING_RULE:
                return new ToolNamingRuleId(text, bounds).text()
            case Entry.ENDPOINT_ENDPOINT:
                return endpoint(destination: destination(endpoint: new EndpointId(text, bounds))).destination().endpoint().text()
            case Entry.ENDPOINT_RECEIVER:
                return endpoint(destination: destination(receiver: new ReceiverId(text, bounds))).destination().receiver().text()
            case Entry.ENDPOINT_ACCOUNT:
                return endpoint(destination: destination(account: new AccountId(text, bounds))).destination().account().text()
            case Entry.ENDPOINT_SEND:
                return endpoint(sendDomain: new SendDomain(text, bounds)).sendDomain().text()
            case Entry.ENDPOINT_QUOTA:
                return endpoint(quotaDomain: new QuotaDomain(text, bounds)).quotaDomain().text()
            case Entry.ENDPOINT_CACHE:
                return endpoint(cacheDomain: new CacheDomain(text, bounds)).cacheDomain().text()
            case Entry.ENDPOINT_SOURCE:
                return credentialEndpoint(new CredentialSourceId(text, bounds))
                    .credentialSource().orElseThrow().text()
            case Entry.ADMISSION_ENDPOINT:
                return admission(destination: destination(endpoint: new EndpointId(text, bounds))).destination().endpoint().text()
            case Entry.ADMISSION_RECEIVER:
                return admission(destination: destination(receiver: new ReceiverId(text, bounds))).destination().receiver().text()
            case Entry.ADMISSION_ACCOUNT:
                return admission(destination: destination(account: new AccountId(text, bounds))).destination().account().text()
            case Entry.ADMISSION_MODEL_KEY:
                return admission(model: new ModelIdentityBuilder(key: new ModelKey(text, bounds)).build()).model().key().text()
            case Entry.ADMISSION_MODEL_REVISION:
                return admission(model: new ModelIdentityBuilder(revision: new ModelRevision(text, bounds)).build()).model().revision().text()
            case Entry.ADMISSION_DESCRIPTOR:
                return admission(model: new ModelIdentityBuilder(descriptor: new DescriptorId(text, bounds)).build()).model().descriptor().text()
            case Entry.ADMISSION_STAGE:
                return admission(stage: new BatchStageId(text, bounds)).stage().orElseThrow().text()
            case Entry.RESERVATION_ENDPOINT:
                return slotReservation(destination: destination(endpoint: new EndpointId(text, bounds))).destination().endpoint().text()
            case Entry.RESERVATION_RECEIVER:
                return slotReservation(destination: destination(receiver: new ReceiverId(text, bounds))).destination().receiver().text()
            case Entry.RESERVATION_ACCOUNT:
                return slotReservation(destination: destination(account: new AccountId(text, bounds))).destination().account().text()
            case Entry.RESERVATION_EXCHANGE:
                return slotReservation(exchange: new ExchangeId(text, bounds)).exchange().text()
            case Entry.RESERVATION_ID:
                return new SlotReservationId(text, bounds).text()
            case Entry.PHYSICAL_BACKEND:
                return new PhysicalSlot(new BackendId(text, bounds), 0).backend().text()
            case Entry.CANDIDATE_INSTANCE:
                return slotCandidate(instance: new InstanceId(text, bounds)).instance().text()
        }
        throw new AssertionError(entry)
    }

    private static def credentialEndpoint(CredentialSourceId source) {
        endpointBuilder([credentialSource: source]).build()
    }

    private enum Entry {
        ADAPTER_NAME, ADAPTER_VERSION, ERASURE_METHOD, TOOL_NAMING_RULE,
        ENDPOINT_ENDPOINT, ENDPOINT_RECEIVER, ENDPOINT_ACCOUNT, ENDPOINT_SEND, ENDPOINT_QUOTA, ENDPOINT_CACHE,
        ENDPOINT_SOURCE,
        ADMISSION_ENDPOINT, ADMISSION_RECEIVER, ADMISSION_ACCOUNT, ADMISSION_MODEL_KEY,
        ADMISSION_MODEL_REVISION, ADMISSION_DESCRIPTOR, ADMISSION_STAGE,
        RESERVATION_ENDPOINT, RESERVATION_RECEIVER, RESERVATION_ACCOUNT, RESERVATION_EXCHANGE, RESERVATION_ID,
        PHYSICAL_BACKEND, CANDIDATE_INSTANCE
    }
}
