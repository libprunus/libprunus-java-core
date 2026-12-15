package org.libprunus.core.config

import java.util.concurrent.Callable
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import org.libprunus.core.log.runtime.LogRuntime
import org.libprunus.core.log.runtime.LogRuntimeConfig
import org.libprunus.core.log.runtime.LogRuntimeTestSupport
import spock.lang.Specification

/** Readers of {@code LogRuntime.isEnabled()} never observe a null graph while a writer refreshes the config. */
class ConfigurationRepositoryConcurrentRefreshIntegrationSpec extends Specification {

    private static final long WORKER_BUDGET_SECONDS = 30

    def setup() {
        LogRuntimeTestSupport.resetBinding()
    }

    def cleanup() {
        LogRuntimeTestSupport.resetBinding()
    }

    def "concurrent refresh and isEnabled reads never observe a null graph nor a non-boolean torn value"() {
        given: "repository, observers, and pool"
        def repository = new ConfigurationRepository(new CoreRuntimeConfig(new LogRuntimeConfig(true)))
        def linkedSupplier = LogRuntime.activeConfigSupplier
        def observedEnabled = new AtomicBoolean(false)
        def observedDisabled = new AtomicBoolean(false)
        def observedNullGraph = new AtomicBoolean(false)
        def sampledSupplierIsLinked = new AtomicBoolean(true)
        def unexpected = ConcurrentHashMap.newKeySet()
        def pool = Executors.newFixedThreadPool(9)
        def allReady = new CountDownLatch(9)
        def startGate = new CountDownLatch(1)

        when: "writer flips, readers sample"
        def writerDone = new AtomicBoolean(false)
        def writer = pool.submit({
            allReady.countDown()
            assert startGate.await(WORKER_BUDGET_SECONDS, TimeUnit.SECONDS), "start gate never opened"
            try {
                for (int i = 0; i < 4096; i++) {
                    repository.refresh(new CoreRuntimeConfig(new LogRuntimeConfig(i % 2 == 0)))
                }
            } finally {
                writerDone.set(true)
            }
        } as Runnable)
        def readers = (1..8).collect {
            pool.submit({
                allReady.countDown()
                assert startGate.await(WORKER_BUDGET_SECONDS, TimeUnit.SECONDS), "start gate never opened"
                while (!writerDone.get()) {
                    try {
                        def activeSupplier = LogRuntime.activeConfigSupplier
                        if (!activeSupplier.is(linkedSupplier)) {
                            sampledSupplierIsLinked.set(false)
                        }
                        def graph = activeSupplier.get()
                        if (graph == null) {
                            observedNullGraph.set(true)
                            continue
                        }
                        boolean sampled = LogRuntime.isEnabled()
                        if (sampled) {
                            observedEnabled.set(true)
                        } else {
                            observedDisabled.set(true)
                        }
                    } catch (Throwable t) {
                        unexpected.add(t.getClass().getName() + ":" + t.getMessage())
                    }
                }
            } as Runnable)
        }
        assert allReady.await(WORKER_BUDGET_SECONDS, TimeUnit.SECONDS), "worker threads failed to reach start gate"
        startGate.countDown()
        writer.get(WORKER_BUDGET_SECONDS, TimeUnit.SECONDS)
        readers*.get(WORKER_BUDGET_SECONDS, TimeUnit.SECONDS)

        then: "no reader throwables"
        unexpected.isEmpty()

        and: "the linked supplier is the one installed by the repository at every sample"
        sampledSupplierIsLinked.get()

        and: "no null graph observed"
        !observedNullGraph.get()

        and: "both boolean polarities observed"
        observedEnabled.get()
        observedDisabled.get()

        and: "post-burst final state"
        LogRuntime.activeConfigSupplier.is(linkedSupplier)
        !LogRuntime.isEnabled()

        cleanup: "pool teardown"
        pool?.shutdownNow()
        assert pool == null || pool.awaitTermination(WORKER_BUDGET_SECONDS, TimeUnit.SECONDS), "workers still running after shutdown"
    }

    def "a running reader thread sees a replacement repository and its later refresh while a refresh of the displaced repository stays invisible"() {
        given: "a displaced repository that is enabled, and one reader thread"
        def displaced = new ConfigurationRepository(new CoreRuntimeConfig(new LogRuntimeConfig(true)))
        def pool = Executors.newSingleThreadExecutor()

        when: "the reader starts waiting for the disabled state, then a disabled replacement is constructed"
        def sawReplacement = pool.submit(awaitEnabledState(false))
        def replacement = new ConfigurationRepository(new CoreRuntimeConfig(new LogRuntimeConfig(false)))
        def replacementObserved = sawReplacement.get(WORKER_BUDGET_SECONDS, TimeUnit.SECONDS)

        and: "the displaced repository refreshes to enabled"
        displaced.refresh(new CoreRuntimeConfig(new LogRuntimeConfig(true)))
        def enabledAfterDisplacedRefresh = pool.submit(new Callable<Boolean>() {
            @Override
            Boolean call() {
                LogRuntime.isEnabled()
            }
        }).get(WORKER_BUDGET_SECONDS, TimeUnit.SECONDS)

        and: "the reader waits for the enabled state, then the replacement refreshes to enabled"
        def sawRefresh = pool.submit(awaitEnabledState(true))
        replacement.refresh(new CoreRuntimeConfig(new LogRuntimeConfig(true)))
        def refreshObserved = sawRefresh.get(WORKER_BUDGET_SECONDS, TimeUnit.SECONDS)

        then:
        verifyAll {
            replacementObserved
            !enabledAfterDisplacedRefresh
            refreshObserved
            LogRuntime.activeConfigSupplier.get().is(replacement.getGlobalSnapshot().log())
        }

        cleanup: "worker teardown"
        pool?.shutdownNow()
        assert pool == null || pool.awaitTermination(WORKER_BUDGET_SECONDS, TimeUnit.SECONDS), "reader still running after shutdown"
    }

    private static Callable<Boolean> awaitEnabledState(boolean expected) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WORKER_BUDGET_SECONDS)
        return new Callable<Boolean>() {
            @Override
            Boolean call() {
                while (LogRuntime.isEnabled() != expected) {
                    if (System.nanoTime() - deadline > 0) {
                        return false
                    }
                    Thread.onSpinWait()
                }
                return true
            }
        }
    }
}
