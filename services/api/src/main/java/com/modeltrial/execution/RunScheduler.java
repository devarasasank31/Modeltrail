package com.modeltrial.execution;

import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.beans.factory.InitializingBean;
import org.springframework.stereotype.Component;

import com.modeltrial.config.ExecutionProperties;

/**
 * Bounded, cancellable thread pool that runs model executions.
 *
 * <p>Concurrency is capped so a burst of launches cannot spawn an unbounded
 * number of child processes. Queued runs keep {@code QUEUED} status until a slot
 * frees up, which is what the live view displays.</p>
 */
@Component
public class RunScheduler implements InitializingBean, DisposableBean {

    private static final Logger log = LoggerFactory.getLogger(RunScheduler.class);

    private final ExecutionProperties properties;
    private ExecutorService executor;
    private ScheduledExecutorService monitor;

    /** Futures of in-flight runs, keyed by run id, so cancel can interrupt them. */
    private final java.util.concurrent.ConcurrentHashMap<Long, Future<?>> inFlight =
            new java.util.concurrent.ConcurrentHashMap<>();

    /** Timeout watchdogs, keyed by run id. */
    private final java.util.concurrent.ConcurrentHashMap<Long, ScheduledFuture<?>> watchdogs =
            new java.util.concurrent.ConcurrentHashMap<>();

    public RunScheduler(ExecutionProperties properties) {
        this.properties = properties;
    }

    @Override
    public void afterPropertiesSet() {
        int threads = Math.max(1, properties.maxConcurrentRuns());
        AtomicInteger counter = new AtomicInteger();
        executor = Executors.newFixedThreadPool(threads, runnable -> {
            Thread thread = new Thread(runnable,
                    "modeltrial-run-" + counter.incrementAndGet());
            thread.setDaemon(true);
            return thread;
        });
        monitor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "modeltrial-watchdog");
            thread.setDaemon(true);
            return thread;
        });
        log.info("run scheduler started with {} concurrent slot(s)", threads);
    }

    /**
     * Submits a run. The caller has already set the status to {@code QUEUED}.
     *
     * @param runId     run to execute
     * @param timeoutMs wall-clock budget before the watchdog force-fails the run
     * @return true when accepted; false when the pool is shutting down
     */
    public boolean submit(Long runId, long timeoutMs, Callable<Void> body) {
        try {
            Future<?> future = executor.submit(() -> {
                try {
                    body.call();
                } catch (Exception e) {
                    log.error("run {} threw from its body", runId, e);
                } finally {
                    inFlight.remove(runId);
                    cancelWatchdog(runId);
                }
            });
            inFlight.put(runId, future);

            // Belt-and-braces: even if the provider ignores its own timeout, the
            // watchdog marks the run so it cannot hang forever.
            long delay = Math.max(1_000, timeoutMs + 30_000);
            ScheduledFuture<?> watchdog = monitor.schedule(() -> {
                Future<?> pending = inFlight.remove(runId);
                if (pending != null) {
                    log.warn("run {} exceeded its hard budget; interrupting", runId);
                    pending.cancel(true);
                }
            }, delay, TimeUnit.MILLISECONDS);
            watchdogs.put(runId, watchdog);
            return true;
        } catch (RejectedExecutionException e) {
            log.warn("run {} rejected because the scheduler is shutting down", runId);
            return false;
        }
    }

    /** Requests cancellation of a specific run's execution. */
    public void cancel(Long runId) {
        Future<?> future = inFlight.get(runId);
        if (future != null) {
            future.cancel(true);
        }
        cancelWatchdog(runId);
    }

    private void cancelWatchdog(Long runId) {
        ScheduledFuture<?> watchdog = watchdogs.remove(runId);
        if (watchdog != null) {
            watchdog.cancel(false);
        }
    }

    public boolean isExecuting(Long runId) {
        Future<?> future = inFlight.get(runId);
        return future != null && !future.isDone();
    }

    public int activeCount() {
        return inFlight.size();
    }

    @Override
    public void destroy() {
        if (executor != null) {
            executor.shutdownNow();
        }
        if (monitor != null) {
            monitor.shutdownNow();
        }
    }
}
