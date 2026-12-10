package com.dati.semantic.server.controller;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import com.dati.base.exception.ErrorResponse;
import com.dati.semantic.domain.model.AssistantTrace.ToolEvent;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
import java.util.function.Consumer;

@Slf4j
@Component
public class AssistantTurnStream {
    record Events(Consumer<String> delta, Consumer<String> reasoning, Consumer<ToolEvent> tool) {}

    /** Time after the turn budget for the turn to save its reply before the stream is stopped. */
    private static final long FINISH_GRACE_MS = 3_000;

    private final Map<String, Runnable> attempts = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timer =
        Executors.newScheduledThreadPool(2, Thread.ofVirtual().factory());

    public SseEmitter open(User user, String attemptId, Duration budget,
                          Function<Events, ?> turn,
                          Runnable unsuccessful) {
        long timeout = budget.toMillis();
        var emitter = new SseEmitter(timeout + 5_000);
        var settled = new AtomicBoolean();
        Runnable release = () -> {
            if (settled.compareAndSet(false, true)) {
                unsuccessful.run();
            }
        };
        // The turn runs on its own thread with the caller's user and language, so messages it builds
        // (publish checks, validation errors) read in the caller's language.
        Locale locale = LocaleContextHolder.getLocale();
        var worker = new FutureTask<Void>(() -> {
            RequestContext.setUser(user);
            LocaleContextHolder.setLocale(locale);
            try {
                send(emitter, "ready", Map.of("attempt_id", attemptId));
                var events = new Events(text -> send(emitter, "delta", Map.of("text", text)),
                    text -> send(emitter, "reasoning", Map.of("text", text)),
                    tool -> send(emitter, "tool", tool));
                Object reply = turn.apply(events);
                settled.set(true);
                if (!Thread.currentThread().isInterrupted()) {
                    send(emitter, "done", reply);
                }
            } catch (CancellationException ignored) {
            } catch (DatiException e) {
                sendFailure(emitter, e.getCode(), e.getArgs());
            } catch (RuntimeException e) {
                log.error("Assistant turn {} failed", attemptId, e);
                sendFailure(emitter, ErrorCode.SM_ASSISTANT_LLM_FAILED);
            } finally {
                RequestContext.clear();
                LocaleContextHolder.resetLocaleContext();
                Thread.interrupted();
                try {
                    release.run();
                } finally {
                    emitter.complete();
                }
            }
            return null;
        });
        Runnable stop = () -> {
            if (!settled.get()) {
                worker.cancel(true);
                try {
                    release.run();
                } finally {
                    emitter.complete();
                }
            }
        };
        attempts.put(attemptId, stop);
        ScheduledFuture<?> heartbeat = timer.scheduleWithFixedDelay(() -> {
            try {
                emitter.send(SseEmitter.event().comment("keepalive"));
            } catch (IOException | IllegalStateException e) {
                stop.run();
            }
        }, 2, 2, TimeUnit.SECONDS);
        ScheduledFuture<?> deadline = timer.schedule(() -> {
            if (!settled.get()) {
                log.warn("Assistant turn {} did not finish within {} ms and was stopped", attemptId, timeout);
            }
            stop.run();
        }, timeout + FINISH_GRACE_MS, TimeUnit.MILLISECONDS);
        Runnable cancel = () -> {
            heartbeat.cancel(false);
            deadline.cancel(false);
            attempts.remove(attemptId, stop);
            stop.run();
        };
        emitter.onCompletion(cancel);
        emitter.onError(ignored -> cancel.run());
        emitter.onTimeout(cancel);
        Thread.startVirtualThread(worker);
        return emitter;
    }

    public void cancel(String attemptId) {
        Runnable stop = attempts.get(attemptId);
        if (stop != null) {
            stop.run();
        }
    }

    private void sendFailure(SseEmitter emitter, ErrorCode code, Object... args) {
        var error = ErrorResponse.of(code, args);
        send(emitter, "failed", Map.of("message", error.getMessage(), "code", error.getCode(), "status", code.getStatus()));
    }

    private void send(SseEmitter emitter, String name, Object payload) {
        try {
            emitter.send(SseEmitter.event().name(name).data(payload, MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException e) {
            throw new CancellationException("Assistant stream closed");
        }
    }

    @PreDestroy
    void close() {
        timer.shutdownNow();
    }
}
