package org.libprunus.buildlogic.fixture

import static org.libprunus.buildlogic.fixture.ProcessExitWait.PROCESS_EXIT_WAIT

import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.Path

final class TestKitDaemons {
    static int stop(Path testKitDirectory) {
        // TestKit daemons otherwise stay idle beyond the end of the spec.
        // TestKitDaemonsIntegrationSpec pins the discovery of TestKit's internal daemon layout.
        def daemonDirectory = testKitDirectory?.resolve('test-kit-daemon')
        if (daemonDirectory == null || Files.notExists(daemonDirectory)) {
            return 0
        }

        def daemonLogs = Files.walk(daemonDirectory).withCloseable { paths ->
            paths.filter { it.fileName.toString() ==~ /daemon-\d+\.out\.log/ }.toList()
        }
        def daemons = daemonLogs.collect { log ->
            def pid = log.fileName.toString().split('-')[1].split('\\.')[0].toLong()
            ProcessHandle.of(pid).filter { it.isAlive() && ownsDaemon(log, it) }.orElse(null)
        }.findAll { it != null }
        daemons.each { it.destroy() }
        def processes = daemons.collectEntries { daemon ->
            [("Gradle daemon pid=${daemon.pid()}".toString()): daemon]
        }
        try {
            ProcessExitWait.await(processes, "TestKit daemon shutdown for $testKitDirectory")
        } catch (ProcessExitWait.Expired expiry) {
            throw forceAfterTimeout(processes, testKitDirectory, expiry)
        }

        daemonLogs.size()
    }

    private static AssertionError forceAfterTimeout(Map<String, ProcessHandle> processes, Path testKitDirectory,
        ProcessExitWait.Expired expiry) {
        Map<String, Boolean> forceRequested = [:]
        try {
            ProcessExitWait.forceAndAwait(processes, "forced TestKit daemon shutdown for $testKitDirectory", forceRequested)
        } catch (AssertionError failure) {
            expiry.addSuppressed(failure)
        }
        def outcomes = processes.collect { identity, daemon ->
            boolean alive = daemon.isAlive()
            "$identity (forced down=${forceRequested[identity] == true && !alive}, alive=$alive)"
        }
        new AssertionError("TestKit daemon shutdown exceeded $PROCESS_EXIT_WAIT for $testKitDirectory. $outcomes", expiry)
    }

    private static boolean ownsDaemon(Path log, ProcessHandle process) {
        if (System.getProperty('os.name') == 'Linux') {
            def cwd = Path.of('/proc', Long.toString(process.pid()), 'cwd')
            try {
                return Files.readSymbolicLink(cwd) == log.parent.toRealPath()
            } catch (NoSuchFileException | AccessDeniedException ignored) {
                return false
            }
        }
        def info = process.info()
        info.arguments().orElse(new String[0]).contains('org.gradle.launcher.daemon.bootstrap.GradleDaemon') &&
            info.startInstant().filter { !it.isAfter(Files.getLastModifiedTime(log).toInstant()) }.isPresent()
    }
}
