package org.libprunus.core.config

import java.util.concurrent.atomic.AtomicReference
import org.libprunus.core.log.runtime.AbstractLogConfig
import org.libprunus.core.log.runtime.LogRuntime
import org.libprunus.core.log.runtime.LogRuntimeConfig
import org.libprunus.core.log.runtime.LogRuntimeTestSupport
import spock.lang.Specification

// Alignment across surfaces is asserted by whole-graph identity (.is()), so a field added to
// CoreRuntimeConfig or LogRuntimeConfig is covered without a new assertion.
class ConfigurationRepositoryDataPlaneIntegrationSpec extends Specification {

    def setup() {
        LogRuntimeTestSupport.resetBinding()
    }

    def cleanup() {
        LogRuntimeTestSupport.resetBinding()
    }

    /** A non-DEFAULT sentinel, so that "binding untouched" assertions can fail. */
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

    def "construction aligns repo snapshot, data-plane ref, and isEnabled() to the initial graph by identity for enabled=#enabled"() {
        given: "initial graph and pre-construction baselines"
        def initialLog = new LogRuntimeConfig(enabled)
        def initial = new CoreRuntimeConfig(initialLog)
        def supplierBefore = LogRuntime.activeConfigSupplier
        def oldSupplierLog = supplierBefore.get()
        and: "compile-time baseline pinned to an identifiable non-DEFAULT sentinel so that the post-construction untouched assertions have a real failure mode"
        def sentinelBound = installNonDefaultBoundConfigSentinel(321)
        def boundConfigBefore = LogRuntime.boundConfig
        def boundMaxLenBefore = LogRuntime.getGlobalMaxMessageLength()
        assert boundConfigBefore.is(sentinelBound)
        assert boundMaxLenBefore == 321

        when: "constructing repository"
        def repository = new ConfigurationRepository(initial)

        then: "repo snapshot alignment"
        repository.getGlobalSnapshot().is(initial)
        repository.getGlobalSnapshot().log().is(initialLog)
        repository.getGlobalSnapshot().log().enabled() == enabled

        and: "data-plane re-linked"
        !LogRuntime.activeConfigSupplier.is(supplierBefore)

        and: "data-plane reference alignment"
        LogRuntime.activeConfigSupplier.get().is(repository.getGlobalSnapshot().log())
        LogRuntime.activeConfigSupplier.get().is(initialLog)
        LogRuntime.activeConfigSupplier.get().enabled() == enabled

        and: "displaced ref isolation"
        supplierBefore.get().is(oldSupplierLog)

        and: "public API surface alignment"
        LogRuntime.isEnabled() == enabled

        and: "compile-time binding untouched"
        LogRuntime.boundConfig.is(boundConfigBefore)
        LogRuntime.getGlobalMaxMessageLength() == boundMaxLenBefore

        where:
        enabled << [true, false]
    }

    def "refresh writes through the linked supplier on every transition without latching across a disabled-enabled-disabled round trip"() {
        given: "disabled repository, linked ref, baselines"
        def initialLog = new LogRuntimeConfig(false)
        def initial = new CoreRuntimeConfig(initialLog)
        def repository = new ConfigurationRepository(initial)
        def linkedSupplier = LogRuntime.activeConfigSupplier
        and: "compile-time baseline pinned to an identifiable non-DEFAULT sentinel so that the per-step untouched assertions have a real failure mode"
        def sentinelBound = installNonDefaultBoundConfigSentinel(777)
        def boundConfigBefore = LogRuntime.boundConfig
        def boundMaxLenBefore = LogRuntime.getGlobalMaxMessageLength()
        assert boundConfigBefore.is(sentinelBound)
        assert boundMaxLenBefore == 777

        expect: "initial preconditions on all surfaces"
        repository.getGlobalSnapshot().is(initial)
        LogRuntime.activeConfigSupplier.is(linkedSupplier)
        LogRuntime.activeConfigSupplier.get().is(initialLog)
        !LogRuntime.activeConfigSupplier.get().enabled()
        !LogRuntime.isEnabled()
        LogRuntime.boundConfig.is(boundConfigBefore)
        LogRuntime.getGlobalMaxMessageLength() == boundMaxLenBefore

        when: "refresh to enabled"
        def enabledLog = new LogRuntimeConfig(true)
        def enabledConfig = new CoreRuntimeConfig(enabledLog)
        repository.refresh(enabledConfig)

        then: "repo snapshot migrated to enabled"
        repository.getGlobalSnapshot().is(enabledConfig)
        repository.getGlobalSnapshot().log().is(enabledLog)
        repository.getGlobalSnapshot().log().enabled()

        and: "initial unreachable from repo"
        !repository.getGlobalSnapshot().is(initial)
        !repository.getGlobalSnapshot().log().is(initialLog)

        and: "data-plane writes through, no re-link"
        LogRuntime.activeConfigSupplier.is(linkedSupplier)
        LogRuntime.activeConfigSupplier.get().is(repository.getGlobalSnapshot().log())
        LogRuntime.activeConfigSupplier.get().is(enabledLog)
        LogRuntime.activeConfigSupplier.get().enabled()

        and: "initial unreachable from data plane"
        !LogRuntime.activeConfigSupplier.get().is(initialLog)

        and: "public API flips on"
        LogRuntime.isEnabled()

        and: "compile-time binding untouched"
        LogRuntime.boundConfig.is(boundConfigBefore)
        LogRuntime.getGlobalMaxMessageLength() == boundMaxLenBefore

        when: "refresh to new disabled"
        def reDisabledLog = new LogRuntimeConfig(false)
        def reDisabled = new CoreRuntimeConfig(reDisabledLog)
        repository.refresh(reDisabled)

        then: "repo snapshot migrated, not latched"
        repository.getGlobalSnapshot().is(reDisabled)
        repository.getGlobalSnapshot().log().is(reDisabledLog)
        !repository.getGlobalSnapshot().log().enabled()

        and: "prior graphs unreachable from repo"
        !repository.getGlobalSnapshot().is(initial)
        !repository.getGlobalSnapshot().is(enabledConfig)
        !repository.getGlobalSnapshot().log().is(initialLog)
        !repository.getGlobalSnapshot().log().is(enabledLog)

        and: "data-plane migrated, still write-through"
        LogRuntime.activeConfigSupplier.is(linkedSupplier)
        LogRuntime.activeConfigSupplier.get().is(repository.getGlobalSnapshot().log())
        LogRuntime.activeConfigSupplier.get().is(reDisabledLog)
        !LogRuntime.activeConfigSupplier.get().enabled()

        and: "prior graphs unreachable from data plane"
        !LogRuntime.activeConfigSupplier.get().is(initialLog)
        !LogRuntime.activeConfigSupplier.get().is(enabledLog)

        and: "public API flips back off"
        !LogRuntime.isEnabled()

        and: "compile-time binding untouched"
        LogRuntime.boundConfig.is(boundConfigBefore)
        LogRuntime.getGlobalMaxMessageLength() == boundMaxLenBefore
    }

    def "sequentially constructing two repositories causes the second to win the data plane and the first's snapshot to remain isolated from the new link"() {
        given: "first repository and its installed ref"
        def first = new ConfigurationRepository(new CoreRuntimeConfig(new LogRuntimeConfig(true)))
        def firstSupplier = LogRuntime.activeConfigSupplier

        when:
        def second = new ConfigurationRepository(new CoreRuntimeConfig(new LogRuntimeConfig(false)))

        then:
        !LogRuntime.activeConfigSupplier.is(firstSupplier)

        and:
        LogRuntime.activeConfigSupplier.get().is(second.getGlobalSnapshot().log())

        and:
        !LogRuntime.isEnabled()

        and:
        first.getGlobalSnapshot().log().enabled()

        and:
        firstSupplier.get().enabled()
    }

    def "a caller-owned reference linked after a repository replaces its link and later caller updates are read while refreshes of the displaced repository are not"() {
        given: "a displaced enabled repository and a disabled caller-owned reference"
        def displaced = new ConfigurationRepository(new CoreRuntimeConfig(new LogRuntimeConfig(true)))
        def callerReference = new AtomicReference<LogRuntimeConfig>(new LogRuntimeConfig(false))

        when: "the caller links its reference, the displaced repository refreshes, then the caller updates its reference"
        LogRuntime.linkToDataPlane(callerReference.&get)
        def enabledAfterLink = LogRuntime.isEnabled()
        displaced.refresh(new CoreRuntimeConfig(new LogRuntimeConfig(true)))
        def enabledAfterDisplacedRefresh = LogRuntime.isEnabled()
        callerReference.set(new LogRuntimeConfig(true))
        def enabledAfterCallerUpdate = LogRuntime.isEnabled()

        then:
        verifyAll {
            LogRuntime.activeConfigSupplier.get().is(callerReference.get())
            !enabledAfterLink
            !enabledAfterDisplacedRefresh
            enabledAfterCallerUpdate
        }
    }
}
