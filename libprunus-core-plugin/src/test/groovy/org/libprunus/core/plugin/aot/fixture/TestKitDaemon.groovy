package org.libprunus.core.plugin.aot.fixture

import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import org.gradle.util.GradleVersion

final class TestKitDaemon {

    private static final long DAEMON_EXIT_TIMEOUT_SECONDS = 30
    private static final String TEST_KIT_REGISTRY = 'test-kit-daemon'
    private static final Pattern DAEMON_LOG_NAME = ~/^daemon-(\d+)\.out\.log$/

    static List<Long> pids(File testKitDirectory) {
        pidsInRegistry(new File(testKitDirectory, TEST_KIT_REGISTRY))
    }

    private static List<Long> pidsInRegistry(File registry) {
        // Gradle has no public route to daemon identities, so read the versioned daemon logs.
        def versionDirectory = new File(registry, GradleVersion.current().version)
        versionDirectory.listFiles()?.findResults { log ->
            def daemonLog = DAEMON_LOG_NAME.matcher(log.name)
            daemonLog.matches() ? daemonLog.group(1).toLong() : null
        } ?: []
    }

    static void stop(File testKitDirectory) {
        stopRegistry(new File(testKitDirectory, TEST_KIT_REGISTRY))
    }

    static void stopRegistry(File registry) {
        pidsInRegistry(registry).each { pid ->
            ProcessHandle.of(pid).ifPresent { daemon ->
                daemon.destroy()
                daemon.onExit().get(DAEMON_EXIT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            }
        }
    }
}
