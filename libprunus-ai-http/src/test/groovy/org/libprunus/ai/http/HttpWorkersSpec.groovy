package org.libprunus.ai.http

import static org.libprunus.ai.http.fixture.TransportTestWait.BUDGET
import static org.libprunus.ai.http.fixture.TransportTestWait.EXHAUSTED_AWAIT
import static org.libprunus.ai.http.fixture.TransportTestWait.await
import static org.libprunus.ai.http.fixture.TransportTestWait.withinBudget

import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.atomic.AtomicBoolean
import spock.lang.Specification

class HttpWorkersSpec extends Specification {

    def "await returns without throwing for a never-started worker and the workers stay stopped"() {
        given:
        def workers = new HttpWorkers()
        def worker = workers.newThread({} as Runnable)
        boolean stoppedBeforeAwait = workers.stopped()

        when:
        withinBudget('unstarted HTTP worker await', {
            workers.await(BUDGET)
            null
        } as Callable<Void>)

        then:
        noExceptionThrown()
        verifyAll {
            stoppedBeforeAwait
            workers.stopped()
            worker.state == Thread.State.NEW
        }
    }

    def "a live worker stays running after a short await and stops after a timed join"() {
        given:
        def workers = new HttpWorkers()
        def entered = new CountDownLatch(1)
        def release = new CountDownLatch(1)
        def worker = workers.newThread({
            entered.countDown()
            await(release, 'worker release')
        } as Runnable)
        def joined = new FutureTask<Void>({ workers.await(BUDGET); null } as Callable<Void>)
        def joiningThread = Thread.ofPlatform().daemon().unstarted(joined)

        when:
        worker.start()
        await(entered, 'worker to start')
        withinBudget('short worker await', { workers.await(BUDGET.dividedBy(50)); null } as Callable<Void>)
        boolean stillRunning = !workers.stopped()
        joiningThread.start()
        def joinState = withinBudget('joining thread to enter its wait', {
            def state = joiningThread.state
            while (state in [Thread.State.NEW, Thread.State.RUNNABLE, Thread.State.BLOCKED] &&
                   !Thread.currentThread().isInterrupted()) {
                Thread.yield()
                state = joiningThread.state
            }
            state
        } as Callable<Thread.State>)
        boolean stillJoining = !joined.isDone()
        release.countDown()
        await(joined, 'worker join to finish')

        then:
        verifyAll {
            stillRunning
            joinState == Thread.State.TIMED_WAITING
            stillJoining
            workers.stopped()
        }

        cleanup:
        release?.countDown()
        if (worker?.isAlive()) {
            withinBudget('test worker cleanup', { workers.await(BUDGET); null } as Callable<Void>)
        }
        if (joiningThread?.isAlive()) {
            await(joined, 'test joining thread cleanup')
        }
    }

    def "await waits for a worker that a running worker starts during the wait, and the workers are stopped on return"() {
        given:
        def workers = new HttpWorkers()
        def gate = new CountDownLatch(1)
        def secondStarted = new CountDownLatch(1)
        def secondRelease = new CountDownLatch(1)
        def firstFinished = new AtomicBoolean()
        def secondFinished = new AtomicBoolean()
        def second = workers.newThread({
            await(secondRelease, 'second worker release')
            secondFinished.set(true)
        } as Runnable)
        def first = workers.newThread({
            await(gate, 'first worker gate')
            second.start()
            secondStarted.countDown()
            firstFinished.set(true)
        } as Runnable)
        def returned = new FutureTask<Map<String, Boolean>>({
            workers.await(BUDGET)
            [firstFinished: firstFinished.get(), secondFinished: secondFinished.get(), stopped: workers.stopped()]
        } as Callable<Map<String, Boolean>>)
        def awaiting = Thread.ofPlatform().daemon().unstarted(returned)

        when:
        first.start()
        awaiting.start()
        gate.countDown()
        await(secondStarted, 'second worker to be started by the first')
        secondRelease.countDown()
        def outcome = await(returned, 'workers await to return')

        then:
        verifyAll {
            outcome.firstFinished
            outcome.secondFinished
            outcome.stopped
            workers.stopped()
        }

        cleanup:
        gate?.countDown()
        secondRelease?.countDown()
        stopThread(first, 'first worker')
        stopThread(second, 'second worker')
        stopThread(awaiting, 'awaiting thread')
    }

    def "await returns once its budget is exhausted while a worker is still running, and that worker stays running"() {
        given:
        def workers = new HttpWorkers()
        def entered = new CountDownLatch(1)
        def release = new CountDownLatch(1)
        def worker = workers.newThread({
            entered.countDown()
            await(release, 'worker release')
        } as Runnable)
        worker.start()
        await(entered, 'worker to start')

        when:
        withinBudget('await with an exhausted budget', {
            workers.await(EXHAUSTED_AWAIT)
            null
        } as Callable<Void>)

        then:
        verifyAll {
            !workers.stopped()
            worker.isAlive()
        }

        cleanup:
        release?.countDown()
        stopThread(worker, 'running worker')
    }

    private static void stopThread(Thread thread, String name) {
        if (thread != null && thread.isAlive()) {
            thread.join(BUDGET.toMillis())
            if (thread.isAlive()) {
                throw new AssertionError("Wait budget exhausted for ${name} to stop".toString())
            }
        }
    }
}
