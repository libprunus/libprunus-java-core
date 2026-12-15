package org.libprunus.buildlogic.fixture

import static org.gradle.testkit.runner.TaskOutcome.SUCCESS
import static org.libprunus.buildlogic.fixture.ProcessExitWait.PROCESS_EXIT_WAIT

import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import spock.lang.Specification
import spock.lang.TempDir

class TestKitDaemonsIntegrationSpec extends Specification {
    private static final Duration SHUTDOWN_HOOK_WAIT = PROCESS_EXIT_WAIT.multipliedBy(2)

    @TempDir
    Path projectDirectory

    @TempDir
    Path testKitDirectory

    def 'stopping a failed user build leaves a concurrent build in another namespace running'() {
        given:
        def first = Files.createDirectory(projectDirectory.resolve('first'))
        def second = Files.createDirectory(projectDirectory.resolve('second'))
        def firstKit = Files.createDirectory(testKitDirectory.resolve('first'))
        def secondKit = Files.createDirectory(testKitDirectory.resolve('second'))
        def limit = Duration.ofMinutes(3)
        def listener = new ServerSocket(0, 1, InetAddress.loopbackAddress)
        listener.soTimeout = Math.toIntExact(limit.toMillis())
        Files.writeString(first.resolve('settings.gradle'), TestKitBuild.settings('first'))
        Files.writeString(second.resolve('settings.gradle'), TestKitBuild.settings('second'))
        Files.writeString(first.resolve('build.gradle'), """
            tasks.register('hold') {
                doLast {
                    new Socket(InetAddress.loopbackAddress, ${listener.localPort}).withCloseable { socket ->
                        socket.soTimeout = ${listener.soTimeout}
                        def output = new DataOutputStream(socket.outputStream)
                        output.writeLong(ProcessHandle.current().pid())
                        output.flush()
                        if (socket.inputStream.read() != 1) throw new GradleException('Missing release')
                    }
                }
            }
        """.stripIndent())
        Files.writeString(second.resolve('build.gradle'), """
            tasks.register('refuse') {
                doLast {
                    file('pid').text = ProcessHandle.current().pid().toString()
                    throw new GradleException('requested refusal')
                }
            }
        """.stripIndent())
        def active = CompletableFuture.supplyAsync {
            TaskTimeoutForks.run(TestKitBuild.runner(first, firstKit, 'hold'), firstKit, ':hold')
        }
        def connection = listener.accept()
        connection.soTimeout = listener.soTimeout
        def survivor = ProcessHandle.of(new DataInputStream(connection.inputStream).readLong()).orElseThrow()

        when:
        def failed = TaskTimeoutForks.run(TestKitBuild.runner(second, secondKit, 'refuse'), secondKit, ':refuse')
        def refused = ProcessHandle.of(Files.readString(second.resolve('pid')).toLong()).orElseThrow()
        def stopped = TestKitDaemons.stop(secondKit)

        then:
        failed.task(':refuse').outcome == org.gradle.testkit.runner.TaskOutcome.FAILED
        failed.output.contains('requested refusal')
        stopped == 1
        !refused.alive
        survivor.alive
        !active.done

        when:
        connection.outputStream.write(1)
        connection.outputStream.flush()
        def successful = active.get(limit.toMillis(), TimeUnit.MILLISECONDS)

        then:
        successful.task(':hold').outcome == SUCCESS
        TestKitDaemons.stop(firstKit) == 1
        !survivor.alive

        cleanup:
        connection?.close()
        listener?.close()
        TestKitDaemons.stop(firstKit)
        TestKitDaemons.stop(secondKit)
    }

    def 'a daemon that exceeds graceful shutdown is forced down and reported as a failure'() {
        given:
        ProcessHandle daemon = null
        assert ProcessHandle.current().supportsNormalTermination(): 'TestKit daemon escalation requires normal process termination'
        Files.writeString(projectDirectory.resolve('settings.gradle'), "rootProject.name = 'daemon-shutdown'\n")
        Files.writeString(projectDirectory.resolve('build.gradle'), '''
            import java.util.concurrent.CountDownLatch
            import java.util.concurrent.TimeUnit

            def shutdownHookWait = providers.gradleProperty('shutdownHookWait').get().toLong()
            tasks.register('installShutdownHook') {
                doLast {
                    Runtime.runtime.addShutdownHook(new Thread({
                        new CountDownLatch(1).await(shutdownHookWait, TimeUnit.SECONDS)
                    } as Runnable))
                    file('daemon-pid').text = ProcessHandle.current().pid().toString()
                }
            }
        '''.stripIndent())
        def task = 'installShutdownHook'
        def runner = TestKitBuild.runner(projectDirectory, testKitDirectory, task,
            "-PshutdownHookWait=${SHUTDOWN_HOOK_WAIT.toSeconds()}")
        def result = TaskTimeoutForks.run(runner, testKitDirectory, ":$task")
        assert result.task(":$task")?.outcome == SUCCESS
        def pid = Files.readString(projectDirectory.resolve('daemon-pid')).toLong()
        daemon = ProcessHandle.of(pid).orElseThrow()

        when:
        TestKitDaemons.stop(testKitDirectory)

        then:
        def failure = thrown(AssertionError)
        verifyAll {
            failure.message == "TestKit daemon shutdown exceeded $PROCESS_EXIT_WAIT for $testKitDirectory. " +
                "[Gradle daemon pid=$pid (forced down=true, alive=false)]"
            !daemon.isAlive()
        }

        cleanup:
        if (daemon != null) {
            ProcessExitWait.forceAndAwait([(daemon.pid()): daemon],
                "test cleanup for $testKitDirectory")
        }
        TestKitDaemons.stop(testKitDirectory)
    }
}
