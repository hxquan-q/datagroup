package com.dati.semantic.server.controller;

import com.dati.auth.authentication.User;
import com.dati.base.RequestContext;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import jakarta.annotation.PreDestroy;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.FutureTask;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Consumer;

@Component
public class AssistantTurnStream {
    private record Key(String userId, String conversationId) {}

    private final Map<Key, Runnable> sessions = new ConcurrentHashMap<>();
    private final ScheduledExecutorService timer =
        Executors.newScheduledThreadPool(2, Thread.ofVirtual().factory());

    public SseEmitter open(User user, String conversationId, Duration budget,
                          BiFunction<Consumer<String>, Consumer<String>, ?> turn,
                          Runnable unsuccessful) {
        var key = new Key(user.getId(), conversationId);
        long timeout = budget.toMillis();
        var emitter = new SseEmitter(timeout + 5_000);
        var worker = new FutureTask<Void>(() -> {
            RequestContext.setUser(user);
            try {
                send(emitter, "ready", Map.of());
                Object reply = turn.apply(text -> send(emitter, "delta", Map.of("text", text)),
                    tool -> send(emitter, "status", Map.of("tool", tool)));
                if (!Thread.currentThread().isInterrupted()) send(emitter, "done", reply);
            } catch (CancellationException ignored) {
            } catch (DatiException e) {
                send(emitter, "failed", Map.of("message", e.getMessage()));
            } catch (RuntimeException e) {
                send(emitter, "failed", Map.of("message", ErrorCode.SM_ASSISTANT_LLM_FAILED.getTemplate()));
            } finally {
                RequestContext.clear();
                Thread.interrupted();
                unsuccessful.run();
                emitter.complete();
            }
            return null;
        });
        Runnable stop = () -> {
            worker.cancel(true);
            unsuccessful.run();
            emitter.complete();
        };
        sessions.put(key, stop);
        ScheduledFuture<?> heartbeat = timer.scheduleWithFixedDelay(() -> {
            try {
                emitter.send(SseEmitter.event().comment("keepalive"));
            } catch (IOException | IllegalStateException e) {
                stop.run();
            }
        }, 2, 2, TimeUnit.SECONDS);
        ScheduledFuture<?> deadline = timer.schedule(stop, timeout, TimeUnit.MILLISECONDS);
        Runnable cancel = () -> {
            heartbeat.cancel(false);
            deadline.cancel(false);
            if (sessions.remove(key, stop) && !worker.isDone()) worker.cancel(true);
        };
        emitter.onCompletion(cancel);
        emitter.onError(ignored -> cancel.run());
        emitter.onTimeout(cancel);
        Thread.startVirtualThread(worker);
        return emitter;
    }

    public void cancel(String userId, String conversationId) {
        Runnable stop = sessions.get(new Key(userId, conversationId));
        if (stop != null) stop.run();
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
