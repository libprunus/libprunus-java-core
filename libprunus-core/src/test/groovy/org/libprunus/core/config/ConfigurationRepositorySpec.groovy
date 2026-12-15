package org.libprunus.core.config

import org.libprunus.core.log.runtime.AbstractLogConfig
import org.libprunus.core.log.runtime.LogRuntime
import org.libprunus.core.log.runtime.LogRuntimeConfig
import org.libprunus.core.log.runtime.LogRuntimeTestSupport
import spock.lang.Specification

class ConfigurationRepositorySpec extends Specification {

    def setup() {
        LogRuntimeTestSupport.resetBinding()
    }

    def cleanup() {
        LogRuntimeTestSupport.resetBinding()
    }

    private static CoreRuntimeConfig config(boolean enabled = true) {
        new CoreRuntimeConfig(new LogRuntimeConfig(enabled))
    }

    /** A non-DEFAULT sentinel keeps the binding-untouched assertions from collapsing into DEFAULT == DEFAULT. */
    private static AbstractLogConfig installNonDefaultBoundConfigSentinel(int maxMessageLength) {
        def sentinel = new AbstractLogConfig() {
            @Override
            int getMaxMessageLength() { maxMessageLength }

            @Override
            boolean isWhitelisted(Class<?> type) { false }
        }
        LogRuntime.boundConfig = sentinel
        LogRuntime.boundMaxMessageLength = maxMessageLength
        sentinel
    }

    def "ConfigurationRepository initializes snapshot and links runtime data plane"() {
        given: "initial config"
        def initialConfig = config(enabled)
        and: "compile-time baseline pinned to an identifiable non-DEFAULT sentinel"
        def sentinelBound = installNonDefaultBoundConfigSentinel(123)
        def boundConfigBefore = LogRuntime.boundConfig
        def boundMaxLenBefore = LogRuntime.getGlobalMaxMessageLength()
        assert boundConfigBefore.is(sentinelBound)
        assert boundMaxLenBefore == 123

        when:
        def repository = new ConfigurationRepository(initialConfig)

        then: "snapshot is the very instance - no defensive copy"
        repository.getGlobalSnapshot().is(initialConfig)

        and: "data plane forwards by reference to the same instance"
        LogRuntime.activeConfigSupplier.get().is(initialConfig.log())

        and:
        // Symmetric absence-of-side-effect closure on the unrelated compile-time axis:
        // construction must not perturb boundConfig or boundMaxMessageLength.
        LogRuntime.boundConfig.is(boundConfigBefore)
        LogRuntime.getGlobalMaxMessageLength() == boundMaxLenBefore

        where:
        enabled << [true, false]
    }

    def "ConfigurationRepository constructor rejects invalid initial config without touching the runtime data plane"() {
        given: "sentinel installed into data plane"
        // Explicit sentinel installation eliminates the false-positive risk of being silently
        // satisfied by whatever default value resetBinding() happens to leave behind.
        def sentinelLog = new LogRuntimeConfig(false)
        LogRuntime.linkToDataPlane({ sentinelLog })
        def linkedSupplierBefore = LogRuntime.activeConfigSupplier
        assert linkedSupplierBefore.get().is(sentinelLog)

        when:
        new ConfigurationRepository(null)

        then:
        def ex = thrown(NullPointerException)
        ex.message == "initialConfig must not be null"

        and:
        // Proves the failed construction did not call linkToDataPlane and therefore did not
        // publish any partial state - the installed supplier instance itself is unchanged.
        def linkedSupplierAfter = LogRuntime.activeConfigSupplier
        linkedSupplierAfter.is(linkedSupplierBefore)

        and:
        // No value-level mutation reached the data plane either: still the exact sentinel,
        // not the resetBinding default, not a half-built LogRuntimeConfig, not null.
        linkedSupplierAfter.get().is(sentinelLog)
    }

    def "constructor installs a fresh supplier into LogRuntime rather than reusing a pre-existing one"() {
        given:
        def preExistingSupplier = LogRuntime.activeConfigSupplier

        when:
        def repository = new ConfigurationRepository(config(true))

        then: "the data-plane link has been replaced - construction did not piggyback"
        !LogRuntime.activeConfigSupplier.is(preExistingSupplier)

        and: "the published link reads the repository's own snapshot"
        LogRuntime.activeConfigSupplier.get().is(repository.getGlobalSnapshot().log())
    }

    def "getGlobalSnapshot returns the currently held snapshot without mutating internal or global state"() {
        given:
        def initial = config(true)
        def repository = new ConfigurationRepository(initial)

        when:
        def result = repository.getGlobalSnapshot()

        then: "exact instance returned by identity"
        result.is(initial)

        and: "the repository still holds the same snapshot after the read"
        repository.@currentSnapshot.is(initial)

        and: "global data-plane link is unaffected by the read"
        LogRuntime.activeConfigSupplier.get().is(initial.log())
    }

    def "refresh propagates the new configuration to both snapshot and runtime data plane regardless of identity overlap with the old config"() {
        given: "repository plus captured link"
        def initialConfig = config(true)
        def repository = new ConfigurationRepository(initialConfig)
        def linkedSupplierBefore = LogRuntime.activeConfigSupplier
        // useSameReference=true: refresh receives the instance already published; the identity
        // assertions below cannot detect a short-circuit on equality.
        def newConfig = useSameReference ? initialConfig : config(false)

        when:
        repository.refresh(newConfig)

        then: "local snapshot resolves to the input by identity"
        repository.getGlobalSnapshot().is(newConfig)

        and: "data plane resolves to the input by identity - refresh writes through the same link"
        LogRuntime.activeConfigSupplier.get().is(newConfig.log())

        and:
        // Refresh must update the value inside the existing link, not replace the link.
        def linkedSupplierAfter = LogRuntime.activeConfigSupplier
        linkedSupplierAfter.is(linkedSupplierBefore)

        where:
        useSameReference << [false, true]
    }

    def "refresh rejects invalid config and leaves both snapshot and runtime data plane unchanged"() {
        given: "repository seeded with identifiable sentinel oldConfig; baseline captured"
        // Pre-condition assert eliminates any false-positive risk from environmental drift:
        // the sentinel must actually be the published value before we attempt the failing refresh.
        def oldConfig = config(true)
        def repository = new ConfigurationRepository(oldConfig)
        def linkedSupplierBefore = LogRuntime.activeConfigSupplier
        def runtimeLogBefore = linkedSupplierBefore.get()
        assert runtimeLogBefore.is(oldConfig.log())

        when:
        repository.refresh(null)

        then:
        def ex = thrown(NullPointerException)
        ex.message == "newConfig must not be null"

        and: "local snapshot still resolves to the original old config by identity"
        repository.getGlobalSnapshot().is(oldConfig)

        and:
        // Proves the failed refresh did not detour through linkToDataPlane - the
        // installed supplier instance is unchanged.
        def linkedSupplierAfter = LogRuntime.activeConfigSupplier
        linkedSupplierAfter.is(linkedSupplierBefore)

        and: "the value read through the unchanged supplier is still the pre-refresh log config - no partial publication"
        linkedSupplierAfter.get().is(runtimeLogBefore)

        and: "the repository still holds the original snapshot after the failed refresh"
        repository.@currentSnapshot.is(oldConfig)
    }

    def "refresh applied twice in succession leaves only the latest config reachable by identity from both snapshot and data plane"() {
        given:
        def repository = new ConfigurationRepository(config(true))
        def first = config(true)
        def second = config(false)

        when:
        repository.refresh(first)
        repository.refresh(second)

        then: "latest config wins on both surfaces"
        repository.getGlobalSnapshot().is(second)
        LogRuntime.activeConfigSupplier.get().is(second.log())

        and: "the earlier-refreshed instance has lost identity from both surfaces - no latch, no cache"
        !repository.getGlobalSnapshot().is(first)
        !LogRuntime.activeConfigSupplier.get().is(first.log())
    }

}
