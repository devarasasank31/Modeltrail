package com.modeltrial.execution;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.modeltrial.api.ApiException;
import com.modeltrial.domain.LogStreamType;
import com.modeltrial.domain.ModelRun;
import com.modeltrial.domain.RunLog;
import com.modeltrial.repository.RunLogRepository;

/**
 * Persists run logs one line at a time and fans them out to live subscribers.
 *
 * <p>Persisting per line (rather than one blob) lets the API page and search logs
 * instead of loading them without limit, and keeps the big payloads out of the
 * dashboard's query paths. A per-run line budget bounds growth.</p>
 */
@Service
public class RunLogService {

    private static final Logger log = LoggerFactory.getLogger(RunLogService.class);

    /** One log line pushed to SSE subscribers. */
    public record LogEvent(Long runId, long seq, String stream, String message,
                           Instant timestamp) {}

    private final RunLogRepository runLogRepository;
    private final int maxLogLines;

    /** runId → live listeners. */
    private final Map<Long, List<java.util.function.Consumer<LogEvent>>> listeners =
            new ConcurrentHashMap<>();

    /** runId → sequence counter, seeded from the database on first write. */
    private final Map<Long, Long> sequences = new ConcurrentHashMap<>();

    /** runId → lines written, to enforce the budget. */
    private final Map<Long, Integer> written = new ConcurrentHashMap<>();

    public RunLogService(RunLogRepository runLogRepository,
                         com.modeltrial.config.ExecutionProperties properties) {
        this.runLogRepository = runLogRepository;
        this.maxLogLines = properties.maxLogLines();
    }

    /**
     * Appends one line for a run, persists it and notifies subscribers.
     *
     * <p>Lines beyond the configured budget are dropped and replaced by a single
     * notice, so a pathological process cannot exhaust the database.</p>
     */
    @Transactional
    public void append(ModelRun run, LogStreamType stream, String message) {
        if (run == null || run.getId() == null) {
            return;
        }
        String line = sanitize(message);
        if (line.isEmpty()) {
            return;
        }

        long runId = run.getId();
        int count = written.computeIfAbsent(runId, id -> {
            long existing = runLogRepository.maxSeqForRun(id);
            sequences.put(id, existing);
            return (int) Math.min(existing, Integer.MAX_VALUE);
        });

        if (count >= maxLogLines) {
            // Only emit the truncation notice once.
            if (count == maxLogLines) {
                written.put(runId, count + 1);
                persistAndPublish(run, streamOf(stream), runId,
                        "[ModelTrial] Log limit reached; further output for this run is "
                                + "dropped (limit " + maxLogLines + " lines).");
            }
            return;
        }

        written.put(runId, count + 1);
        persistAndPublish(run, streamOf(stream), runId, line);
    }

    private void persistAndPublish(ModelRun run, LogStreamType stream, long runId, String line) {
        long seq = sequences.merge(runId, 1L, Long::sum);

        RunLog entity = new RunLog();
        entity.setRun(run);
        entity.setStreamType(stream);
        entity.setMessage(line);
        entity.setSeq(seq);
        entity.setTimestamp(Instant.now());
        try {
            runLogRepository.save(entity);
        } catch (RuntimeException e) {
            // Never let a logging failure abort a run.
            log.debug("could not persist log line for run {}: {}", runId, e.getMessage());
            return;
        }

        LogEvent event = new LogEvent(runId, seq, stream.name(), line, entity.getTimestamp());
        publish(runId, event);
    }

    private static LogStreamType streamOf(LogStreamType requested) {
        return requested == null ? LogStreamType.SYSTEM : requested;
    }

    private void publish(long runId, LogEvent event) {
        List<java.util.function.Consumer<LogEvent>> subscribers = listeners.get(runId);
        if (subscribers == null) {
            return;
        }
        for (java.util.function.Consumer<LogEvent> subscriber : subscribers) {
            try {
                subscriber.accept(event);
            } catch (RuntimeException e) {
                log.debug("log subscriber failed for run {}: {}", runId, e.getMessage());
            }
        }
    }

    /** Registers a live listener; returns an unsubscribe handle. */
    public Runnable subscribe(Long runId, java.util.function.Consumer<LogEvent> listener) {
        listeners.computeIfAbsent(runId, id -> new CopyOnWriteArrayList<>()).add(listener);
        return () -> {
            var list = listeners.get(runId);
            if (list != null) {
                list.remove(listener);
            }
        };
    }

    /** Paged log query with optional stream and text filters. */
    @Transactional(readOnly = true)
    public Page<RunLog> page(Long runId, LogStreamType stream, String search,
                             int page, int size) {
        String needle = search == null || search.isBlank() ? null : search.trim();
        return runLogRepository.search(runId, stream, needle,
                PageRequest.of(Math.max(0, page), Math.min(Math.max(1, size), 500)));
    }

    /** Log lines newer than {@code afterSeq}, used by SSE catch-up. */
    @Transactional(readOnly = true)
    public List<RunLog> after(Long runId, LogStreamType stream, String search,
                              long afterSeq, int limit) {
        String needle = search == null || search.isBlank() ? null : search.trim();
        return runLogRepository.findAfter(runId, stream, needle, afterSeq,
                PageRequest.of(0, Math.min(Math.max(1, limit), 1000)));
    }

    public long count(Long runId) {
        return runLogRepository.countByRunId(runId);
    }

    /** Clears in-memory bookkeeping for a run (called after terminal cleanup). */
    public void forget(Long runId) {
        listeners.remove(runId);
        sequences.remove(runId);
        written.remove(runId);
    }

    /** Strips control characters that could corrupt a terminal or an SSE frame. */
    static String sanitize(String message) {
        if (message == null) {
            return "";
        }
        StringBuilder builder = new StringBuilder(message.length());
        for (int i = 0; i < message.length(); i++) {
            char c = message.charAt(i);
            if (c == '\r' || c == '\t') {
                continue;
            }
            if (c < 0x20 && c != '\n') {
                continue;
            }
            if (c == '\uFFFD') {
                continue;
            }
            builder.append(c);
        }
        return builder.toString().stripTrailing();
    }
}
