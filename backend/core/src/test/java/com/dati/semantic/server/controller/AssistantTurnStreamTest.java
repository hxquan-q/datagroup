package com.dati.semantic.server.controller;

import com.dati.auth.authentication.User;
import org.junit.jupiter.api.Test;
import org.springframework.context.i18n.LocaleContextHolder;

import java.time.Duration;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class AssistantTurnStreamTest {

    @Test
    void aTurnBuildsItsMessagesInTheCallersLanguage() throws Exception {
        var streams = new AssistantTurnStream();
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
            streams.close();
        }
    }
}
