package org.libprunus.buildlogic.fixture

import static java.nio.file.StandardWatchEventKinds.ENTRY_CREATE
import static java.util.concurrent.TimeUnit.NANOSECONDS
import static org.libprunus.buildlogic.fixture.ProcessExitWait.PROCESS_EXIT_WAIT

import java.nio.file.ClosedWatchServiceException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.WatchService
import java.time.Duration
import java.time.Instant
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeoutException
import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.GradleRunner

final class TaskTimeoutForks {
    // The harness measures both waits from TestKit build start.
    private static final Duration READINESS_WAIT = Duration.ofSeconds(90)
    // Gradle measures this deadline from task start, which is never earlier than build start, so it cannot
    // expire before the readiness wait does: a fork that is not ready in time fails the readiness wait.
    static final Duration SHORT_TIMEOUT = READINESS_WAIT
    private static final Duration BUILD_WAIT = Duration.ofMinutes(3)
    private static final Duration STOPPED_BUILD_WAIT = PROCESS_EXIT_WAIT
    static final Duration LATCH_FALLBACK = BUILD_WAIT.plus(PROCESS_EXIT_WAIT.multipliedBy(2))

    static {
        assert READINESS_WAIT <= SHORT_TIMEOUT && SHORT_TIMEOUT < BUILD_WAIT:
            "Expected readiness wait <= task deadline < build wait, got $READINESS_WAIT, $SHORT_TIMEOUT, $BUILD_WAIT"
    }

    static BuildResult run(GradleRunner runner, Path testKitDirectory, String task) {
        long buildStarted = System.nanoTime()
        def build = startBuild(runner, null)
        try (Closeable stopBuild = { stopUnfinishedBuild(build, testKitDirectory, task) } as Closeable) {
            return awaitBuild(build, buildStarted)
        } catch (TimeoutException failure) {
            throw new AssertionError("$task did not finish within $BUILD_WAIT", failure)
        }
    }

    static TimedOutBuild run(GradleRunner runner, Path testKitDirectory, Path readyFile, String task, List<String> roles) {
        Files.createDirectories(readyFile.parent)
        readyFile.fileSystem.newWatchService().withCloseable { watcher ->
            readyFile.parent.register(watcher, ENTRY_CREATE)
            long buildStarted = System.nanoTime()
            def build = startBuild(runner, watcher)

            Map<ForkIdentity, ProcessHandle> recorded = [:]
            try (Closeable stopBuild = { stopUnfinishedBuild(build, testKitDirectory, task) } as Closeable;
                Closeable stopForks = { terminateRecordedForks(readyFile, recorded, task) } as Closeable) {
                waitForReadiness(watcher, readyFile, buildStarted)
                assert Files.isRegularFile(readyFile): "No fork readiness for $task${buildSummary(build)}"
                readIdentities(readyFile).each { identity ->
                    recorded[identity] = identity.liveHandle()
                }
                assert recorded.keySet()*.role() == roles: "Unexpected fork identities for $task: ${recorded.keySet()}"
                assert recorded.values().every { it != null }: "Recorded forks did not resolve to live processes for $task: $recorded"

                def result = awaitBuild(build, buildStarted)
                def survivors = ProcessExitWait.survivorsAfterWait(recorded)
                return new TimedOutBuild(result, survivors*.toString())
            } catch (TimeoutException failure) {
                throw new AssertionError("$task did not finish within $BUILD_WAIT. Recorded forks: ${recorded.keySet()}", failure)
            }
        }
    }

    private static BuildResult awaitBuild(CompletableFuture<BuildResult> build, long buildStarted) {
        build.get(buildStarted + BUILD_WAIT.toNanos() - System.nanoTime(), NANOSECONDS)
    }

    private static CompletableFuture<BuildResult> startBuild(GradleRunner runner, WatchService watcher) {
        def build = new CompletableFuture<BuildResult>()
        Thread.startVirtualThread {
            try {
                BuildResult result
                try (WatchService buildWatcher = watcher) {
                    result = runner.run()
                }
                build.complete(result)
            } catch (Throwable failure) {
                build.completeExceptionally(failure)
            }
        }
        build
    }

    private static void stopUnfinishedBuild(CompletableFuture<BuildResult> build, Path testKitDirectory, String task) {
        if (!build.isDone()) {
            try (Closeable awaitCompletion = { awaitStoppedBuild(build, task) } as Closeable) {
                TestKitDaemons.stop(testKitDirectory)
            }
        }
    }

    private static void awaitStoppedBuild(CompletableFuture<BuildResult> build, String task) {
        try {
            build.get(STOPPED_BUILD_WAIT.toNanos(), NANOSECONDS)
        } catch (TimeoutException failure) {
            throw new AssertionError("$task build did not finish within $STOPPED_BUILD_WAIT after stopping its TestKit daemons", failure)
        } catch (ExecutionException ignoredAfterStoppingDaemons) {
        }
    }

    private static void waitForReadiness(WatchService watcher, Path readyFile, long buildStarted) {
        long deadline = buildStarted + READINESS_WAIT.toNanos()
        try {
            while (Files.notExists(readyFile)) {
                def key = watcher.poll(deadline - System.nanoTime(), NANOSECONDS)
                if (key == null) {
                    return
                }
                key.pollEvents()
                key.reset()
            }
        } catch (ClosedWatchServiceException ignored) {
            return
        }
    }

    private static String buildSummary(CompletableFuture<BuildResult> build) {
        if (!build.isDone()) {
            return " within $READINESS_WAIT"
        }
        "\n" + build.getNow(null).output.readLines().takeRight(18).join('\n')
    }

    private static List<ForkIdentity> readIdentities(Path readyFile) {
        if (Files.notExists(readyFile)) {
            return []
        }
        Files.readAllLines(readyFile).collect { line ->
            def (role, pid, started) = line.split(' ')
            new ForkIdentity(role, pid.toLong(), Instant.parse(started))
        }
    }

    private static void terminateRecordedForks(Path readyFile, Map<ForkIdentity, ProcessHandle> recorded, String task) {
        def live = readIdentities(readyFile).collectEntries { identity ->
            [(identity): recorded[identity] ?: identity.liveHandle()]
        }
        ProcessExitWait.forceAndAwait(live, "emergency fork cleanup for $task")
    }

    record TimedOutBuild(BuildResult result, List<String> liveForks) {}

    private record ForkIdentity(String role, long pid, Instant started) {
        ProcessHandle liveHandle() {
            ProcessHandle.of(pid).filter { process ->
                process.isAlive() && process.info().startInstant().orElse(null) == started
            }.orElse(null)
        }

        @Override
        String toString() {
            "$role pid=$pid started=$started"
        }
    }
}
