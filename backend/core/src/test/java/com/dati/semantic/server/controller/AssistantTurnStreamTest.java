package com.dati.semantic.server.controller;

import com.dati.auth.authentication.User;
import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

@Timeout(30)
class AssistantTurnStreamTest {
    /** Short enough that only the stream's fixed grace period passes before the deadline. */
    private static final Duration SHORT = Duration.ofMillis(50);

    private final AssistantTurnStream streams = new AssistantTurnStream();
    private final AtomicInteger unsuccessful = new AtomicInteger();
    private final CountDownLatch started = new CountDownLatch(1);
    private final CountDownLatch release = new CountDownLatch(1);

    @AfterEach
    void close() {
        release.countDown();
        streams.close();
    }

    @RestController
    private static final class Endpoint {
        private final java.util.function.Supplier<SseEmitter> stream;

        Endpoint(java.util.function.Supplier<SseEmitter> stream) {
            this.stream = stream;
        }

        @GetMapping("/stream")
        SseEmitter open() {
            return stream.get();
        }
    }

    private String body(Duration budget, Locale locale, Function<AssistantTurnStream.Events, ?> turn, Runnable whileOpen)
        throws Exception {
        MockMvc mvc = MockMvcBuilders.standaloneSetup(new Endpoint(() ->
            streams.open(mock(User.class), "attempt", budget, turn, unsuccessful::incrementAndGet))).build();
        var result = mvc.perform(get("/stream").locale(locale)).andReturn();
        whileOpen.run();
        return mvc.perform(asyncDispatch(result)).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    /** Blocks without reacting to interruption, like a driver call that does not return. */
    private void hang() {
        started.countDown();
        boolean interrupted = false;
        while (true) {
            try {
                release.await();
                break;
            } catch (InterruptedException e) {
                interrupted = true;
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static int terminalEvents(String body) {
        return body.split("event:(done|failed)", -1).length - 1;
    }

    @Test
    void aTurnBuildsItsMessagesInTheCallersLanguage() throws Exception {
        var seen = new CompletableFuture<Locale>();
        LocaleContextHolder.setLocale(Locale.SIMPLIFIED_CHINESE);
        try {
            streams.open(mock(User.class), "attempt", Duration.ofSeconds(5), events -> {
                seen.complete(LocaleContextHolder.getLocale());
                return Map.of();
            }, () -> {});

            assertThat(seen.get(5, TimeUnit.SECONDS)).isEqualTo(Locale.SIMPLIFIED_CHINESE);
        } finally {
            LocaleContextHolder.resetLocaleContext();
        }
    }

    @Test
    void theDeadlineSendsOneFailedEventInTheCallersLanguage() throws Exception {
        String body = body(SHORT, Locale.SIMPLIFIED_CHINESE, events -> {
            hang();
            return Map.of("late", true);
        }, () -> {});
        assertThat(body).contains("event:failed", "\"status\":504", "\"code\":\"SM062\"", "时限");
        assertThat(terminalEvents(body)).isOne();
        assertThat(unsuccessful).hasValue(1);
    }

    @Test
    void aTurnThatFailsWhenTheDeadlineInterruptsItAddsNoSecondEvent() throws Exception {
        String body = body(SHORT, Locale.ENGLISH, events -> {
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException e) {
                throw new DatiException(ErrorCode.SM_ASSISTANT_LLM_FAILED);
            }
            return null;
        }, () -> {});
        assertThat(body).contains("\"code\":\"SM062\"", "time limit").doesNotContain("SM011");
        assertThat(terminalEvents(body)).isOne();
    }

    @Test
    void aTurnEndingAroundTheDeadlineSendsExactlyOneTerminalEvent() throws Exception {
        for (int offset = -2; offset <= 2; offset++) {
            long finish = 3_050 + offset;
            String body = body(SHORT, Locale.ENGLISH, events -> {
                long end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(finish);
                while (System.nanoTime() < end) {
                    Thread.onSpinWait();
                }
                return Map.of("ok", true);
            }, () -> {});
            assertThat(terminalEvents(body)).as(body).isOne();
        }
    }

    @Test
    void cancellingSendsNoTerminalEvent() throws Exception {
        String body = body(Duration.ofSeconds(10), Locale.ENGLISH, events -> {
            hang();
            return Map.of();
        }, () -> {
            try {
                started.await();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            streams.cancel("attempt");
        });
        assertThat(body).contains("event:ready");
        assertThat(terminalEvents(body)).isZero();
        assertThat(unsuccessful).hasValue(1);
    }

    @Test
    void finishingAndFailingKeepTheirEvents() throws Exception {
        assertThat(body(Duration.ofSeconds(10), Locale.ENGLISH, events -> Map.of("ok", true), () -> {}))
            .contains("event:done").doesNotContain("event:failed");
        assertThat(unsuccessful).hasValue(0);
        assertThat(body(Duration.ofSeconds(10), Locale.ENGLISH, events -> {
            throw new DatiException(ErrorCode.SM_ASSISTANT_CONFLICT);
        }, () -> {})).contains("event:failed", "\"code\":\"SM014\"", "\"status\":409");
        assertThat(unsuccessful).hasValue(1);
    }
}
