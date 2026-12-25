package com.dati.mcp.audit;

import com.dati.common.JsonUtils;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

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

    private final Path directory;

    public LogSpool(@Value("${dati.mcp.log-spool-dir:db/log-spool}") String directory) {
        this.directory = Path.of(directory);
    }

    /** Whether an error means the database itself is unreachable, as opposed to a row the database refused. */
    public static boolean databaseUnavailable(Throwable error) {
        return error instanceof TransactionException
            || error instanceof DataAccessResourceFailureException
            || error instanceof TransientDataAccessException;
    }

    /** Appends rows to the stream's pending file. */
    public void append(String stream, List<?> rows) {
        if (rows.isEmpty()) {
            return;
        }
        List<String> lines = serialize(rows);
        synchronized (this) {
            appendLines(pending(stream), lines);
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
     * it, stays in the replaying file for the next attempt. Returns true when no pending records remain.
     */
    public <T> boolean replay(String stream, Class<T> type, int batchSize, BatchWriter<T> writer) {
        Path pending = pending(stream);
        Path replaying = replaying(stream);
        synchronized (this) {
            if (!Files.exists(replaying)) {
                if (!Files.exists(pending)) {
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
                    retain(replaying, rows, lines, end);
                    return false;
                }
                if (unwritten != null && !unwritten.isEmpty()) {
                    log.warn("Database unavailable while replaying {} spooled {} records; {} remain spooled",
                        rows.size(), stream, unwritten.size());
                    retain(replaying, unwritten, lines, end);
                    return false;
                }
            }
            index = end;
        }
        deleteReplaying(replaying);
        return true;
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
        try {
            Files.createDirectories(directory);
            Files.writeString(file, String.join("\n", lines) + "\n", StandardCharsets.UTF_8,
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE);
        } catch (IOException e) {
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
