package org.libprunus.crypto.zip.fixture

import static java.nio.charset.StandardCharsets.UTF_8
import static java.util.concurrent.TimeUnit.NANOSECONDS

import groovy.transform.CompileStatic
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeoutException

@CompileStatic
final class PythonInteropProcess {

    enum PythonInteropWaitBudget {
        ENTRIES("entries", Duration.ofSeconds(60)),
        DIGESTS("digests", Duration.ofSeconds(600))

        final String mode
        final long nanos

        private PythonInteropWaitBudget(String mode, Duration duration) {
            this.mode = mode
            this.nanos = duration.toNanos()
        }
    }

    static final class Result {
        final int exitCode
        final String text

        private Result(int exitCode, String text) {
            this.exitCode = exitCode
            this.text = text
        }
    }

    private enum State { ACTIVE, SUCCESSFUL, CANCELLING, CLOSED, FAILED }
    private enum Event { LAUNCH, STDIN, EXIT, STDOUT, STDERR, FAILURE }
    private enum Worker { LAUNCHER, STDOUT, STDERR, CLOSE_STDIN, CLOSE_STDOUT, CLOSE_STDERR }

    private static final Path SCRIPT = Path.of("src", "test", "python", "read_archive.py").toAbsolutePath()
    private final LinkedBlockingQueue<Event> events = new LinkedBlockingQueue<>()
    private final Set<Event> pending = EnumSet.range(Event.LAUNCH, Event.STDERR)
    private final Set<Event> unclaimed = EnumSet.of(Event.STDIN, Event.STDOUT, Event.STDERR)
    private final Set<Event> closed = EnumSet.noneOf(Event)
    private final Map<Worker, Thread> workers = new EnumMap<Worker, Thread>(Worker.class)
    private final ByteArrayOutputStream stdout = new ByteArrayOutputStream()
    private final long budgetNanos
    private long startedAt
    private State state = State.ACTIVE
    private Process child
    private int exitCode
    private volatile Throwable firstFailure
    private boolean interrupted

    private PythonInteropProcess(PythonInteropWaitBudget budget) {
        budgetNanos = budget.nanos
    }

    static Result read(Path archive, String encryption, byte[] password, PythonInteropWaitBudget budget) {
        def builder = new ProcessBuilder(System.getProperty("libprunus.python"), "-B", SCRIPT.toString(),
                archive.toString(), encryption, budget.mode)
        new PythonInteropProcess(budget).supervise(builder, password)
    }

    private Result supervise(ProcessBuilder builder, byte[] password) {
        startedAt = System.nanoTime()
        try {
            start(Worker.LAUNCHER) { launch(builder, password) }
            while (!pending.isEmpty()) {
                Event event = events.poll(remaining("completion"), NANOSECONDS)
                if (event == null) {
                    throw new TimeoutException("Waiting for Python completion")
                }
                remaining("completion")
                if (event == Event.FAILURE) {
                    throw firstFailure
                }
                pending.remove(event)
                if (event == Event.LAUNCH) {
                    start(Worker.STDOUT) { drain(Event.STDOUT, child.inputStream, stdout) }
                    start(Worker.STDERR) { drain(Event.STDERR, child.errorStream, OutputStream.nullOutputStream()) }
                }
            }
            for (Thread worker : snapshot()) {
                joinWorker(worker)
            }
            remaining("result")
            Result result = new Result(exitCode, stdout.toString(UTF_8))
            remaining("result")
            state = State.SUCCESSFUL
            return result
        } catch (Throwable failure) {
            if (!failure.is(firstFailure)) {
                remember(failure)
            }
            try {
                cancel()
            } catch (Throwable cleanupFailure) {
                remember(cleanupFailure)
            } finally {
                if (interrupted) {
                    Thread.currentThread().interrupt()
                }
            }
            throw firstFailure
        }
    }

    private long left() {
        budgetNanos - (System.nanoTime() - startedAt)
    }

    private long remaining(String operation) {
        if (Thread.interrupted()) {
            throw new InterruptedException("Interrupted during Python " + operation)
        }
        long nanos = left()
        if (nanos <= 0) {
            throw new TimeoutException("Waiting for Python " + operation)
        }
        nanos
    }

    private void start(Worker role, Runnable action) {
        remaining(role.name())
        if (firstFailure != null) {
            throw firstFailure
        }
        register(role) {
            try {
                action.run()
            } catch (Throwable failure) {
                recordFailure(failure)
                events.add(Event.FAILURE)
            }
        }
    }

    private void register(Worker role, Runnable action) {
        Thread worker = Thread.ofPlatform().daemon().name("Python-" + role.name()).unstarted(action)
        synchronized (this) {
            workers.put(role, worker)
        }
        try {
            worker.start()
        } catch (Throwable failure) {
            synchronized (this) {
                workers.remove(role)
            }
            throw failure
        }
    }

    private synchronized List<Thread> snapshot() {
        new ArrayList<Thread>(workers.values())
    }

    private void joinWorker(Thread worker) {
        if (!worker.join(Duration.ofNanos(remaining(worker.name)))) {
            throw new TimeoutException("Waiting for " + worker.name)
        }
        remaining(worker.name)
    }

    private void launch(ProcessBuilder builder, byte[] password) {
        checkActive(Event.LAUNCH)
        Process process = builder.start()
        boolean late
        synchronized (this) {
            child = process
            late = state != State.ACTIVE
        }
        if (late) {
            force(process)
            closeEndpoints(process)
            recordFailure(new IllegalStateException("Python launched after cancellation"))
            return
        }
        publish(Event.LAUNCH)
        checkActive(Event.STDIN)
        process.outputStream.write(password)
        closeOnce(Event.STDIN, process.outputStream)
        publish(Event.STDIN)
        if (!process.waitFor(remaining("exit"), NANOSECONDS)) {
            throw new TimeoutException("Waiting for Python exit")
        }
        exitCode = process.exitValue()
        publish(Event.EXIT)
    }

    private void drain(Event endpoint, InputStream stream, OutputStream sink) {
        byte[] chunk = new byte[8192]
        while (true) {
            checkActive(endpoint)
            int count = stream.read(chunk)
            checkActive(endpoint)
            if (count < 0) {
                break
            }
            sink.write(chunk, 0, count)
        }
        closeOnce(endpoint, stream)
        publish(endpoint)
    }

    private synchronized void checkActive(Event operation) {
        remaining(operation.name())
        if (state != State.ACTIVE || firstFailure != null) {
            throw new IllegalStateException("Cancelled Python " + operation.name())
        }
    }

    private synchronized void publish(Event event) {
        checkActive(event)
        events.add(event)
    }

    private void closeOnce(Event endpoint, Closeable stream) {
        synchronized (this) {
            if (!unclaimed.remove(endpoint)) {
                return
            }
        }
        stream.close()
        synchronized (this) {
            closed.add(endpoint)
        }
    }

    private synchronized void recordFailure(Throwable failure) {
        if (firstFailure == null) {
            firstFailure = failure
        } else if (!firstFailure.is(failure)) {
            firstFailure.addSuppressed(failure)
        }
    }

    private void remember(Throwable failure) {
        if (failure instanceof InterruptedException) {
            interrupted = true
        }
        recordFailure(failure)
    }

    private void force(Process process) {
        try {
            ProcessHandle handle = process.toHandle()
            if (handle.alive && !handle.destroyForcibly() && handle.alive) {
                recordFailure(new IllegalStateException("Python force request refused"))
            }
        } catch (Throwable failure) {
            recordFailure(failure)
        }
    }

    private void closeEndpoints(Process process) {
        closeAsync(Worker.CLOSE_STDIN, Event.STDIN, process.outputStream)
        closeAsync(Worker.CLOSE_STDOUT, Event.STDOUT, process.inputStream)
        closeAsync(Worker.CLOSE_STDERR, Event.STDERR, process.errorStream)
    }

    private void closeAsync(Worker role, Event endpoint, Closeable stream) {
        synchronized (this) {
            if (!unclaimed.contains(endpoint)) {
                return
            }
        }
        try {
            register(role) {
                try {
                    closeOnce(endpoint, stream)
                } catch (Throwable failure) {
                    recordFailure(failure)
                }
            }
        } catch (Throwable failure) {
            recordFailure(failure)
        }
    }

    private void cancel() {
        Process process
        List<Thread> running
        synchronized (this) {
            if (state != State.ACTIVE) {
                return
            }
            recordFailure(new IllegalStateException("Pending Python operations " + pending))
            state = State.CANCELLING
            process = child
            running = snapshot()
        }
        if (process != null) {
            force(process)
        }
        for (Thread worker : running) {
            try {
                worker.interrupt()
            } catch (Throwable failure) {
                recordFailure(failure)
            }
        }
        if (process != null) {
            closeEndpoints(process)
        }
        // A late launcher can register close workers until it terminates.
        Thread launcher
        synchronized (this) {
            launcher = workers.get(Worker.LAUNCHER)
        }
        if (launcher != null) {
            reapWorker(launcher)
        }
        synchronized (this) {
            process = child
        }
        if (process != null && left() > 0) {
            try {
                if (!process.waitFor(remaining("cleanup exit"), NANOSECONDS)) {
                    throw new TimeoutException("Waiting for Python cleanup exit")
                }
                remaining("cleanup exit")
            } catch (Throwable failure) {
                remember(failure)
            }
        }
        for (Thread worker : snapshot()) {
            if (!worker.is(launcher)) {
                reapWorker(worker)
            }
        }
        reportLeaks()
    }

    private void reapWorker(Thread worker) {
        if (left() > 0) {
            try {
                joinWorker(worker)
            } catch (Throwable failure) {
                remember(failure)
            }
        }
    }

    private void reportLeaks() {
        List<String> outstanding = []
        Process process
        List<Thread> retained
        synchronized (this) {
            process = child
            retained = snapshot()
            if (process == null && workers.get(Worker.LAUNCHER)?.alive) {
                outstanding.add("launch")
            }
            if (process != null) {
                for (Event endpoint : [Event.STDIN, Event.STDOUT, Event.STDERR]) {
                    if (!closed.contains(endpoint)) {
                        outstanding.add(endpoint.name())
                    }
                }
            }
        }
        if (process != null && process.alive) {
            outstanding.add("child")
        }
        for (Thread worker : retained) {
            if (worker.state != Thread.State.TERMINATED) {
                outstanding.add(worker.name)
            }
        }
        synchronized (this) {
            state = outstanding.isEmpty() ? State.CLOSED : State.FAILED
        }
        if (!outstanding.isEmpty()) {
            recordFailure(new IllegalStateException("Unconfirmed Python resources " + outstanding))
        }
    }
}
