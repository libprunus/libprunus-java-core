package org.libprunus.ai.catalog

import static org.libprunus.ai.catalog.fixture.CatalogTestData.BATCH
import static org.libprunus.ai.catalog.fixture.CatalogTestData.DIGEST_BYTES
import static org.libprunus.ai.catalog.fixture.CatalogTestData.MAXIMUM_ITEMS
import static org.libprunus.ai.catalog.fixture.CatalogTestData.NAMING_LIMITS
import static org.libprunus.ai.catalog.fixture.CatalogTestData.NAMING_RULE
import static org.libprunus.ai.catalog.fixture.CatalogTestData.SINGLE
import static org.libprunus.ai.catalog.fixture.CatalogTestData.destination
import static org.libprunus.ai.catalog.fixture.CatalogTestData.entry
import static org.libprunus.ai.catalog.fixture.CatalogTestData.identity
import static org.libprunus.ai.catalog.fixture.CatalogTestData.resourceLimit
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.unrestrictedIdentifiers
import static org.libprunus.ai.construction.fixture.ConstructionBoundsTestData.withItems

import java.time.Duration
import org.libprunus.ai.catalog.fixture.OversizedCurrentLinks
import org.libprunus.ai.catalog.fixture.OversizedEntries
import org.libprunus.ai.construction.ConstructionBounds
import org.libprunus.ai.construction.fixture.ConstructionEntryPoint
import org.libprunus.ai.identity.DescriptorId
import org.libprunus.ai.identity.EndpointId
import org.libprunus.ai.identity.ModelIdentity
import org.libprunus.ai.identity.ModelKey
import org.libprunus.ai.identity.ProcessingId
import org.libprunus.ai.identity.ToolNamingRuleId
import org.libprunus.ai.logging.RefusalRule
import org.libprunus.ai.logging.fixture.RefusalLogCapture
import org.libprunus.core.bytes.Bytes
import spock.lang.Specification

class ModelCatalogSpec extends Specification {
    private static final ModelIdentity INSTALLED = identity('kite', 'original')
    private static final ModelKey DIFFERENT_KEY = identity('sail', 'other').key()

    def "models are sorted by key text and exclude original-only keys"() {
        given:
        def late = identity('z-kite', 'z-current')
        def early = identity('a-kite', 'a-current')
        def retired = identity('m-kite', 'm-original')
        def links = [(late.key()): late, (early.key()): early]
        def originals = [entry(model: late), entry(model: retired), entry(model: early)]

        when:
        def catalog = ModelCatalog.assemble(links, originals, NAMING_LIMITS)
        links.clear()
        originals.clear()

        then:
        verifyAll {
            catalog.models() == [early.key(), late.key()]
            catalog.describe(retired.key()).isEmpty()
            catalog.pinned(retired).orElseThrow().registration().identity() == retired
        }
    }

    def "describes the current descriptor and omits keys absent from the current view"() {
        given:
        def current = identity('kite', 'current')
        def original = identity('kite', 'original')
        def retired = identity('sail', 'retired')
        def currentEntry = entry(model: current, edition: 2)
        def catalog = ModelCatalog.assemble([(current.key()): current], [entry(model: original), entry(model: retired), currentEntry], NAMING_LIMITS)

        when:
        def description = catalog.describe(current.key()).orElseThrow()

        then:
        verifyAll {
            description.registration().remoteModel() == currentEntry.registration().remoteModel()
            description.registration().identity() == current
            description.registration().identity() != original
            catalog.describe(retired.key()).isEmpty()
        }
    }

    def "a pinned descriptor retains route values keyed by complete operation identity"() {
        given:
        def original = entry()
        def model = original.registration().identity()
        def expected = original.registration().routes().get(SINGLE)
        def catalog = ModelCatalog.assemble([(model.key()): model], [original], NAMING_LIMITS)
        def equivalent = new OperationRoute(SINGLE.operation(), SINGLE.delivery(), new ProcessingId(SINGLE.processing().text()))
        def sibling = new OperationRoute(SINGLE.operation(), SINGLE.delivery(), BATCH.processing())

        when:
        def routes = catalog.pinned(model).orElseThrow().registration().routes()

        then:
        routes.get(equivalent) == expected
        !routes.containsKey(sibling)
    }

    def "returns the original descriptor after the current descriptor changes"() {
        given:
        def current = identity('kite', 'current')
        def original = identity('kite', 'original')
        def oldEntry = entry(model: original)
        def newEntry = entry(model: current, edition: 2)
        def catalog = ModelCatalog.assemble([(current.key()): current], [oldEntry, newEntry], NAMING_LIMITS)

        when:
        def pinned = catalog.pinned(original).orElseThrow()

        then:
        verifyAll {
            pinned.registration().identity() == original
            pinned.registration().remoteModel() == oldEntry.registration().remoteModel()
            pinned.destination() == oldEntry.destination()
            pinned.adapter() == oldEntry.adapter()
            pinned.semantics() == oldEntry.semantics()
            pinned.semantics().size() == DIGEST_BYTES
            pinned.registration().remoteModel() != newEntry.registration().remoteModel()
            pinned.destination() != newEntry.destination()
            pinned.adapter() != newEntry.adapter()
            pinned.semantics() != newEntry.semantics()
        }
    }

    def "returns empty when only the descriptor identity differs"() {
        given:
        def installed = identity('kite', 'original')
        def absent = identity('kite', 'unknown')
        def original = entry(model: installed)
        def catalog = ModelCatalog.assemble([(installed.key()): installed], [original], NAMING_LIMITS)

        when:
        def pinned = catalog.pinned(absent)

        then:
        verifyAll {
            pinned.isEmpty()
            catalog.pinned(installed).orElseThrow().registration().identity() == installed
        }
    }

    def "Unicode original identities pin independently and a one-field mutation misses"() {
        given:
        def bounds = unrestrictedIdentifiers()
        def first = new ModelIdentity(new ModelKey('Café モデル', bounds), INSTALLED.revision(), new DescriptorId('édition', bounds))
        def second = new ModelIdentity(first.key(), first.revision(), new DescriptorId('édition', bounds))
        def absent = new ModelIdentity(first.key(), first.revision(), new DescriptorId('Édition', bounds))

        when:
        def catalog = ModelCatalog.assemble([(first.key()): second], [entry(model: first), entry(model: second, edition: 2)], NAMING_LIMITS)

        then:
        first != second
        catalog.pinned(first).orElseThrow().registration().identity() == first
        catalog.pinned(second).orElseThrow().registration().identity() == second
        catalog.pinned(absent).isEmpty()
        catalog.describe(first.key()).orElseThrow().registration().identity() == second
        catalog.describe(new ModelKey('Café モデル', bounds)).isEmpty()
    }

    def "refuses the Unicode catalog descriptor with the default alphabet"() {
        when:
        new DescriptorId('édition')

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Registered identifier must use visible ASCII'
    }

    def "retains each original route's cache, retention and limits on a pin"() {
        given:
        def current = identity('kite', 'current')
        def original = identity('kite', 'original')
        def catalog = ModelCatalog.assemble([(current.key()): current], [entry(model: current, edition: 2), entry(model: original)], NAMING_LIMITS)

        when:
        def registration = catalog.pinned(original).orElseThrow().registration()
        def single = registration.routes().get(SINGLE)
        def batch = registration.routes().get(BATCH)
        def processing = registration.processing().collectEntries { [(it.id()): it] }
        def singleProfile = processing.get(SINGLE.processing())
        def batchProfile = processing.get(BATCH.processing())

        then:
        verifyAll {
            registration.routes().keySet() == Set.of(SINGLE, BATCH)
            single.cache() == new RouteCacheRestrictions(Set.of(CacheUse.REUSE), Set.of(singleProfile.cache()))
            batch.cache() == new RouteCacheRestrictions(Set.of(CacheUse.DISABLED), Set.of(batchProfile.cache()))
            singleProfile.cache().mechanism() == CacheMechanism.AUTOMATIC
            batchProfile.cache().mechanism() == CacheMechanism.DISABLED_EXPLICIT
            single.retention().mechanisms().keySet() == Set.of(RetentionMechanism.PROMPT_CACHE)
            batch.retention().mechanisms().keySet() == Set.of(RetentionMechanism.STORED_RESPONSE)
            single.retention().mechanisms().get(RetentionMechanism.PROMPT_CACHE).maximumRetention() == Duration.ofMinutes(1)
            batch.retention().mechanisms().get(RetentionMechanism.STORED_RESPONSE).maximumRetention() == Duration.ofHours(1)
            single.transport().encodedRequestBytes() == 8_192L
            batch.transport().encodedRequestBytes() == 16_384L
            single.transport().reception().wireBytes() == 65_536L
            batch.transport().reception().wireBytes() == 32_768L
            singleProfile.resources().limits() == [resourceLimit(kind: ResourceKind.INPUT, maximum: 1_000L,
                unit: ResourceUnit.TOKENS, scope: new CapabilityScope(SINGLE, Optional.empty()))]
            batchProfile.resources().limits() == [resourceLimit(kind: ResourceKind.INPUT, maximum: 2_000L,
                scope: new CapabilityScope(BATCH, Optional.empty()))]
            singleProfile.reconciliation() == new Reconciliation(Duration.ofMinutes(1), ReconciliationStart.SENT_COMMIT)
            batchProfile.reconciliation() == new Reconciliation(Duration.ofMinutes(1), ReconciliationStart.BATCH_ACCEPTED_COMMIT)
            single.batch().isEmpty()
            batch.batch() == Optional.of(new BatchLimits(8, Duration.ofMinutes(15)))
        }
    }

    def "reads a compiled registration through the catalog"() {
        given:
        def installed = identity('kite', 'current')
        def compiled = entry(model: installed)

        when:
        def catalog = ModelCatalog.assemble([(installed.key()): installed], [compiled], NAMING_LIMITS)

        then:
        verifyAll {
            catalog.describe(installed.key()).orElseThrow().registration().remoteModel() == compiled.registration().remoteModel()
            catalog.pinned(installed).orElseThrow().adapter() == compiled.adapter()
            catalog.describe(identity('sail', 'unregistered').key()).isEmpty()
        }
    }

    def "assembles an empty snapshot with no current or original descriptions"() {
        given:
        def absent = identity('kite', 'unregistered')

        when:
        def catalog = ModelCatalog.assemble(Map.of(), List.of(), ToolNameLimits.builder(ConstructionBounds.PROFILE).build())

        then:
        verifyAll {
            catalog.models().isEmpty()
            catalog.describe(absent.key()).isEmpty()
            catalog.pinned(absent).isEmpty()
        }
    }

    def "a later naming rule stays outside the catalog snapshot with current and pinned descriptors"() {
        given:
        def oldEntry = entry(model: identity('kite', 'original'))
        def newEntry = entry(model: identity('kite', 'current'), edition: 2)
        def oldIdentity = oldEntry.registration().identity()
        def newIdentity = newEntry.registration().identity()
        def source = ToolNameLimits.builder(ConstructionBounds.PROFILE).add(NAMING_RULE, 64)
        def laterRule = new ToolNamingRuleId('later-rule')
        def reference = new ToolNameInput('a' * 64, Bytes.copyOf(new byte[32]))
        def log = new RefusalLogCapture()

        when:
        def catalog = ModelCatalog.assemble([(newIdentity.key()): newIdentity], [oldEntry, newEntry], source.build())
        source.add(laterRule, 57)
        def name = catalog.toolName(NAMING_RULE, reference)

        then:
        verifyAll {
            name == 'a' * 64
            catalog.describe(newIdentity.key()).orElseThrow().registration().identity() == newIdentity
            catalog.pinned(oldIdentity).orElseThrow().semantics() == oldEntry.semantics()
        }

        when:
        catalog.toolName(laterRule, reference)

        then:
        def failure = thrown(IllegalArgumentException)
        failure.message == 'Tool naming rule is not registered'
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'tool naming rule')

        cleanup:
        log?.close()
    }

    def "refuses a compiled naming limit below the complete fallback length"() {
        given:
        def builder = ToolNameLimits.builder(ConstructionBounds.PROFILE)
        def log = new RefusalLogCapture()

        when:
        builder.add(NAMING_RULE, 56)

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Tool name limit must fit the complete fallback name'
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'tool name limit')

        cleanup:
        log?.close()
    }

    def "refuses an unknown naming rule with one safe event before deriving a tool name"() {
        given:
        def original = entry()
        def current = original.registration().identity()
        def probe = 'unregistered-rule-probe'
        def rule = new ToolNamingRuleId(probe)
        def log = new RefusalLogCapture()

        when:
        def catalog = ModelCatalog.assemble([(current.key()): current], [original], NAMING_LIMITS)
        catalog.toolName(rule, new ToolNameInput('valid-reference', Bytes.copyOf(new byte[32])))

        then:
        def refusal = thrown(IllegalArgumentException)
        verifyAll {
            refusal.message == 'Tool naming rule is not registered'
            log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'tool naming rule', probe)
        }

        cleanup:
        log?.close()
    }

    def "rejects #inconsistency when assembling the catalog"() {
        given:
        def descriptions = new ArrayList<>(entries)
        def links = [(key): link]
        def log = new RefusalLogCapture()

        when:
        ModelCatalog.assemble(links, descriptions, NAMING_LIMITS)

        then:
        def error = thrown(IllegalArgumentException)
        error.message == message
        links.keySet() == Set.of(key)
        links.get(key) == link
        descriptions.collect { it.registration().identity() } == entries.collect { it.registration().identity() }
        log.assertRefusal(rule.label(), subject)

        cleanup:
        log?.close()

        where:
        inconsistency         | key             | link                        | entries                                                                                                     || message | rule | subject
        'duplicate identity'  | INSTALLED.key() | INSTALLED                   | [entry(model: INSTALLED), entry(model: INSTALLED, edition: 2)]                                              || 'Duplicate original model identity' | RefusalRule.DUPLICATE | 'original model identity'
        'dangling link'       | INSTALLED.key() | identity('kite', 'missing') | [entry(model: INSTALLED)]                                                                                   || 'Current model identity has no original description' | RefusalRule.CONSTRAINT | 'current model identity'
        'mismatched key'      | DIFFERENT_KEY   | INSTALLED                   | [entry(model: INSTALLED)]                                                                                   || 'Current model key differs from the selected identity' | RefusalRule.CONSTRAINT | 'current model key'
        'mismatched endpoint' | INSTALLED.key() | INSTALLED                   | [entry(model: INSTALLED, destination: destination('kite-account-1', new EndpointId('different-endpoint')))] || 'Registration endpoint differs from the destination' | RefusalRule.CONSTRAINT | 'registration endpoint'
    }

    def "rejects a dangling link against an empty original index"() {
        given:
        def absent = identity('kite', 'unregistered')

        def log = new RefusalLogCapture()

        when:
        ModelCatalog.assemble([(absent.key()): absent], List.of(), ToolNameLimits.builder(ConstructionBounds.PROFILE).build())

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Current model identity has no original description'
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'current model identity')

        cleanup:
        log?.close()
    }


    def "refuses the first description over the assembly cap before scanning entries"() {
        given:
        def bounds = withItems(cap)
        def entries = new OversizedEntries(cap + 1)

        def log = new RefusalLogCapture()

        when:
        construction.invoke({ ModelCatalog.assemble(Map.of(), entries, NAMING_LIMITS) }, { ModelCatalog.assemble(Map.of(), entries, bounds, NAMING_LIMITS) })

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Collection exceeds the construction item limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'original descriptions')

        cleanup:
        log?.close()

        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]]
    }


    def "refuses the first current link over the assembly cap before scanning links"() {
        given:
        def bounds = withItems(cap)
        def links = new OversizedCurrentLinks(cap + 1)

        def log = new RefusalLogCapture()

        when:
        construction.invoke({ ModelCatalog.assemble(links, List.of(), ToolNameLimits.builder(ConstructionBounds.PROFILE).build()) }, { ModelCatalog.assemble(links, List.of(), bounds, ToolNameLimits.builder(bounds).build()) })

        then:
        def refusal = thrown(IllegalArgumentException)
        refusal.message == 'Collection exceeds the construction item limit'
        log.assertRefusal(RefusalRule.LIMIT_EXCEEDED.label(), 'current model links')

        cleanup:
        log?.close()

        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]]
    }


    def "assembles current and original indexes at the item limit"() {
        given:
        def bounds = withItems(cap)
        def identities = (0..<cap).collect { identity('kite-' + it, 'original') }
        def links = identities.collectEntries { [(it.key()): it] }
        def entries = identities.collect { entry(model: it) }

        when:
        def catalog = construction.invoke({ ModelCatalog.assemble(links, entries, NAMING_LIMITS) }, { ModelCatalog.assemble(links, entries, bounds, NAMING_LIMITS) })

        then:
        verifyAll {
            catalog.models().size() == cap
            catalog.models().first() == identities.first().key()
            catalog.pinned(identities.last()).orElseThrow().registration().identity() == identities.last()
            catalog.describe(identity('kite-outside', 'original').key()).isEmpty()
        }

        where:
        [construction, cap] << [[ConstructionEntryPoint.DEFAULT, MAXIMUM_ITEMS], [ConstructionEntryPoint.CONFIGURED, 2], [ConstructionEntryPoint.CONFIGURED, 1_025]]
    }

    def "refuses a #size-byte semantics digest when constructing an entry"() {
        given:
        def installed = identity('kite', 'original')
        def digest = Bytes.copyOf(new byte[size])

        def log = new RefusalLogCapture()

        when:
        entry(model: installed, semantics: digest)

        then:
        def error = thrown(exception)
        error.message == 'Description semantics must be 32 bytes'
        log.assertRefusal(RefusalRule.CONSTRAINT.label(), 'description semantics')

        cleanup:
        log?.close()

        where:
        size             || exception
        DIGEST_BYTES - 1 || IllegalArgumentException
        DIGEST_BYTES + 1 || IllegalArgumentException
    }


    def "catalog entry equality distinguishes #component"() {
        given:
        def original = entry()
        def compared = changes?.with { overrides ->
            def fields = [
                registration: original.registration(),
                destination: original.destination(),
                adapter: original.adapter(),
                semantics: Bytes.copyOf(original.semantics().toArray())
            ] + overrides
            new ModelCatalog.Entry(fields.registration, fields.destination, fields.adapter, fields.semantics)
        }

        when:
        def matches = original.equals(compared)

        then:
        matches == equal
        compared == null || compared.equals(original) == equal
        !equal || original.hashCode() == compared.hashCode()

        where:
        component               | changes                                           || equal
        'equivalent components' | [:]                                               || true
        'registration'          | [registration: entry(edition: 2).registration()] || false
        'destination'           | [destination: destination('account-secondary')] || false
        'adapter'               | [adapter: entry(edition: 2).adapter()]           || false
        'semantics digest'      | [semantics: Bytes.copyOf(new byte[32])]           || false
        'null'                  | null                                              || false
    }
}
