package org.libprunus.buildlogic.fixture

import static java.util.concurrent.TimeUnit.NANOSECONDS

import groovy.transform.PackageScope
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeoutException

@PackageScope
final class ProcessExitWait {
    static final Duration PROCESS_EXIT_WAIT = Duration.ofSeconds(15)

    static void await(Map<?, ProcessHandle> processes, String operation) {
        TimeoutException expiry = null
        try {
            awaitTermination(processes.values())
        } catch (TimeoutException failure) {
            expiry = failure
        }
        def pending = livingProcesses(processes).keySet()
        if (expiry != null) {
            def awaited = pending ?: processes.keySet()
            throw new Expired("Process exit timed out after $PROCESS_EXIT_WAIT during $operation. Pending: $awaited", expiry)
        }
        assert pending.isEmpty(): "Live processes after $operation: $pending"
    }

    static <Identity> List<Identity> survivorsAfterWait(Map<Identity, ProcessHandle> processes) {
        try {
            awaitTermination(processes.values())
        } catch (TimeoutException ignored) {
        }
        livingProcesses(processes).keySet().toList()
    }

    static <Identity> void forceAndAwait(Map<Identity, ProcessHandle> processes, String operation,
        Map<Identity, Boolean> forceRequested = null) {
        def survivors = livingProcesses(processes)
        survivors.each { identity, handle ->
            boolean requested = handle.destroyForcibly()
            forceRequested?.put(identity, requested)
        }
        await(survivors, operation)
    }

    private static void awaitTermination(Collection<ProcessHandle> processes) {
        CompletableFuture.allOf(processes.collect { it.onExit() } as CompletableFuture[])
            .get(PROCESS_EXIT_WAIT.toNanos(), NANOSECONDS)
    }

    private static <Identity> Map<Identity, ProcessHandle> livingProcesses(Map<Identity, ProcessHandle> processes) {
        processes.findAll { identity, handle -> handle?.isAlive() }
    }

    static final class Expired extends AssertionError {
        Expired(String message, TimeoutException cause) {
            super(message, cause)
        }
    }
}
