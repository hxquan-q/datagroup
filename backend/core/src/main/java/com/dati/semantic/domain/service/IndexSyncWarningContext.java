package com.dati.semantic.domain.service;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Thread-scoped collector for post-commit semantic index sync warning codes observed within a single request or
 * proposal decision. Keeps raw backend exception messages in server logs/DB while exposing a stable warning code
 * so callers can present localized recovery guidance without rolling back committed DB writes.
 */
public final class IndexSyncWarningContext {

    public static final String INDEX_SYNC_FAILED = "INDEX_SYNC_FAILED";

    private static final ThreadLocal<Set<String>> WARNINGS = new ThreadLocal<>();

    private IndexSyncWarningContext() {}

    public static Scope begin() {
        Set<String> previous = WARNINGS.get();
        Set<String> current = new LinkedHashSet<>();
        WARNINGS.set(current);
        return new Scope(previous, current);
    }

    public static void record(String warningCode) {
        Set<String> current = WARNINGS.get();
        if (current != null && warningCode != null && !warningCode.isBlank()) {
            current.add(warningCode);
        }
    }

    public static final class Scope implements AutoCloseable {
        private final Set<String> previous;
        private final Set<String> current;

        private Scope(Set<String> previous, Set<String> current) {
            this.previous = previous;
            this.current = current;
        }

        public String summary() {
            if (current.isEmpty()) {
                return null;
            }
            return String.join(",", current);
        }

        @Override
        public void close() {
            if (previous == null) {
                WARNINGS.remove();
            } else {
                WARNINGS.set(previous);
            }
        }
    }
}
