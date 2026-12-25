package com.dati.mcp.audit;

import com.dati.common.JsonUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.RecoverableDataAccessException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * JSON Lines files holding log records that could not be written to the database.
 * Each stream keeps at most one pending file ({@code <stream>.jsonl}), one file being replayed
 * ({@code <stream>.replaying}) and one rejected file ({@code <stream>.rejected.jsonl}) for records the
 * database refused even when written alone.
 */
@Slf4j
@Component
public class LogSpool {

    public static final String INVOCATION = "invocation";
    public static final String AUDIT = "audit";

    private static final String PENDING_SUFFIX = ".jsonl";
    private static final String REPLAYING_SUFFIX = ".replaying";
    private static final String REJECTED_SUFFIX = ".rejected.jsonl";

    private static final Duration DEFAULT_REPLAY_RETRY_INTERVAL = Duration.ofMinutes(1);

    private final Path directory;
    private final Duration replayRetryInterval;
    private final Map<String, Instant> replayBlockedUntil = new HashMap<>();

    @Autowired
    public LogSpool(@Value("${dati.mcp.log-spool-dir:db/log-spool}") String directory) {
        this(directory, DEFAULT_REPLAY_RETRY_INTERVAL);
    }

    LogSpool(String directory, Duration replayRetryInterval) {
        this.directory = Path.of(directory);
        this.replayRetryInterval = replayRetryInterval;
    }

    /**
     * Whether an error means the database itself is unreachable rather than a row the database refused.
     * Covers transaction failures ({@link TransactionException}), resource failures
     * ({@link DataAccessResourceFailureException}), recoverable driver failures
     * ({@link RecoverableDataAccessException}, such as MySQL {@code CommunicationsException} with SQLState 08S01),
     * and transient failures ({@link TransientDataAccessException}, including query timeouts and lock conflicts).
     * Row refusals such as oversized values, missing required values and duplicate keys translate to
     * {@code DataIntegrityViolationException} subclasses and are not classified here. When every row of a batch
     * fails in per-row retry with an unrecognised error, callers treat the whole batch as unwritten and spool it
     * instead of writing a rejected file, because the failure is not attributable to individual rows.
     */
    public static boolean databaseUnavailable(Throwable error) {
        return error instanceof TransactionException
            || error instanceof DataAccessResourceFailureException
            || error instanceof RecoverableDataAccessException
            || error instanceof TransientDataAccessException;
    }

    /** Whether an error reports a duplicate key for a row that is already stored. */
    public static boolean duplicateKey(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current instanceof DuplicateKeyException) {
                return true;
            }
            if (current instanceof SQLException sql) {
                String state = sql.getSQLState();
                if ("23505".equals(state) || ("23000".equals(state) && sql.getErrorCode() == 1062)) {
                    return true;
                }
            }
        }
        return false;
    }

    /** Appends rows to the stream's pending file. */
    public void append(String stream, List<?> rows) {
        if (rows.isEmpty()) {
            return;
        }
        List<String> lines = serialize(rows);
        synchronized (this) {
            appendLines(pending(stream), lines);
            replayBlockedUntil.remove(stream);
        }
    }

    /** Clears a failed-replay wait after a write to the database succeeded, so pending records replay next. */
    public void clearReplayWait(String stream) {
        synchronized (this) {
            replayBlockedUntil.remove(stream);
        }
    }

    /** Appends rows the database refused to the stream's rejected file. */
    public void reject(String stream, List<?> rows) {
        if (rows.isEmpty()) {
            return;
        }
        List<String> lines = serialize(rows);
        synchronized (this) {
            appendLines(rejected(stream), lines);
        }
    }

    /**
     * Replays the stream's pending records through the writer in batches.
     * A batch the writer reports as unwritten because the database was unavailable, and everything after
     * it, stays in the replaying file for the next attempt. Returns true when this pass has processed the
     * records that were waiting; records appended while the pass runs stay pending for a later pass.
     * After a failed pass the stream skips further replays for the retry interval unless new records were
     * appended or a write to the database succeeded in the meantime.
     */
    public <T> boolean replay(String stream, Class<T> type, int batchSize, BatchWriter<T> writer) {
        synchronized (this) {
            Instant blockedUntil = replayBlockedUntil.get(stream);
            if (blockedUntil != null && Instant.now().isBefore(blockedUntil)) {
                return false;
            }
        }
        Path pending = pending(stream);
        Path replaying = replaying(stream);
        synchronized (this) {
            if (!Files.exists(replaying)) {
                if (!Files.exists(pending)) {
                    replayBlockedUntil.remove(stream);
                    return true;
                }
                try {
                    Files.move(pending, replaying, StandardCopyOption.ATOMIC_MOVE);
                } catch (IOException e) {
                    throw new UncheckedIOException("Could not start replaying " + pending, e);
                }
            }
        }
        List<String> lines;
        try {
            lines = Files.readAllLines(replaying, StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not read " + replaying, e);
        }
        int index = 0;
        while (index < lines.size()) {
            int end = Math.min(index + batchSize, lines.size());
            List<T> rows = new ArrayList<>();
            List<String> unreadable = new ArrayList<>();
            for (String line : lines.subList(index, end)) {
                if (line.isBlank()) {
                    continue;
                }
                try {
                    rows.add(JsonUtils.fromJson(line, type));
                } catch (RuntimeException e) {
                    unreadable.add(line);
                    log.error("Moving an unreadable {} record to the rejected file: {}", stream, e.getMessage());
                }
            }
            if (!unreadable.isEmpty()) {
                synchronized (this) {
                    appendLines(rejected(stream), unreadable);
                }
            }
            if (!rows.isEmpty()) {
                List<T> unwritten;
                try {
                    unwritten = writer.write(rows);
                } catch (RuntimeException e) {
                    log.warn("Could not replay {} spooled {} records: {}", rows.size(), stream, e.getMessage());
                    blockReplay(stream);
                    retain(replaying, rows, lines, end);
                    return false;
                }
                if (unwritten != null && !unwritten.isEmpty()) {
                    log.warn("Database unavailable while replaying {} spooled {} records; {} remain spooled",
                        rows.size(), stream, unwritten.size());
                    blockReplay(stream);
                    retain(replaying, unwritten, lines, end);
                    return false;
                }
            }
            index = end;
        }
        deleteReplaying(replaying);
        synchronized (this) {
            replayBlockedUntil.remove(stream);
        }
        return true;
    }

    private void blockReplay(String stream) {
        synchronized (this) {
            replayBlockedUntil.put(stream, Instant.now().plus(replayRetryInterval));
        }
    }

    /** Deletes the stream's rejected file when its last write is older than {@code cutoff}. */
    public int deleteRejectedBefore(String stream, Instant cutoff) {
        Path rejected = rejected(stream);
        synchronized (this) {
            if (!Files.exists(rejected)) {
                return 0;
            }
            try {
                if (Files.getLastModifiedTime(rejected).toInstant().isBefore(cutoff)) {
                    Files.delete(rejected);
                    return 1;
                }
            } catch (IOException e) {
                throw new UncheckedIOException("Could not inspect " + rejected, e);
            }
            return 0;
        }
    }

    private <T> void retain(Path replaying, List<T> remainingRows, List<String> lines, int restIndex) {
        List<String> remaining = new ArrayList<>(serialize(remainingRows));
        remaining.addAll(lines.subList(restIndex, lines.size()));
        synchronized (this) {
            writeReplacing(replaying, remaining);
        }
    }

    private void writeReplacing(Path file, List<String> lines) {
        if (lines.isEmpty()) {
            deleteReplaying(file);
            return;
        }
        Path temp = null;
        try {
            Files.createDirectories(directory);
            temp = Files.createTempFile(directory, file.getFileName() + "-", ".tmp");
            Files.writeString(temp, String.join("\n", lines) + "\n", StandardCharsets.UTF_8,
                StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException ignored) {
                }
            }
            throw new UncheckedIOException("Could not rewrite " + file, e);
        }
    }

    private void deleteReplaying(Path file) {
        try {
            Files.deleteIfExists(file);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not delete " + file, e);
        }
    }

    private void appendLines(Path file, List<String> lines) {
        try {
            Files.createDirectories(directory);
            Files.writeString(file, String.join("\n", lines) + "\n", StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.APPEND, StandardOpenOption.WRITE);
        } catch (IOException e) {
            throw new UncheckedIOException("Could not append to " + file, e);
        }
    }

    private static List<String> serialize(List<?> rows) {
        List<String> lines = new ArrayList<>(rows.size());
        for (Object row : rows) {
            lines.add(JsonUtils.toJson(row));
        }
        return lines;
    }

    private Path pending(String stream) {
        return directory.resolve(stream + PENDING_SUFFIX);
    }

    private Path replaying(String stream) {
        return directory.resolve(stream + REPLAYING_SUFFIX);
    }

    private Path rejected(String stream) {
        return directory.resolve(stream + REJECTED_SUFFIX);
    }

    /** Writes one batch of spooled rows; returns rows left unwritten because the database was unreachable. */
    @FunctionalInterface
    public interface BatchWriter<T> {
        List<T> write(List<T> rows);
    }
}
