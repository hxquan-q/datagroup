package com.dati.auth.domain.service;

import com.dati.base.exception.DatiException;
import com.dati.base.exception.ErrorCode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@DisplayName("PasswordPolicy tests")
class PasswordPolicyTest {

    @ParameterizedTest
    @ValueSource(strings = {"12345678", "密码密码密码密码", "密码密码密码密码密码密码密码密码"})
    @DisplayName("Passwords with at least 8 characters and at most 72 UTF-8 bytes are accepted")
    void acceptsValidPasswords(String password) {
        assertThat(PasswordPolicy.isValid(password)).isTrue();
        assertThatCode(() -> PasswordPolicy.requireValid(password)).doesNotThrowAnyException();
    }

    @Test
    @DisplayName("The 72-byte boundary is accepted while one more byte is rejected")
    void acceptsExactly72Utf8Bytes() {
        String ascii72 = "a".repeat(72);
        String ascii73 = "a".repeat(73);

        assertThat(PasswordPolicy.isValid(ascii72)).isTrue();
        assertThat(PasswordPolicy.isValid(ascii73)).isFalse();
        assertThatThrownBy(() -> PasswordPolicy.requireValid(ascii73))
                .isInstanceOf(DatiException.class)
                .extracting(e -> ((DatiException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_PARAMETER);
    }

    @Test
    @DisplayName("An empty or short password is rejected")
    void rejectsShortPassword() {
        for (String password : new String[]{null, "", "1234567", "七位密码七位"}) {
            assertThat(PasswordPolicy.isValid(password)).isFalse();
            assertThatThrownBy(() -> PasswordPolicy.requireValid(password))
                    .isInstanceOf(DatiException.class)
                    .extracting(e -> ((DatiException) e).getCode())
                    .isEqualTo(ErrorCode.INVALID_PARAMETER);
        }
    }

    @Test
    @DisplayName("A password longer than 72 UTF-8 bytes is rejected even when it has 8 characters")
    void rejectsTooManyUtf8Bytes() {
        String chinese25 = "密".repeat(25);
        assertThat(PasswordPolicy.isValid(chinese25)).isFalse();
        assertThatThrownBy(() -> PasswordPolicy.requireValid(chinese25))
                .isInstanceOf(DatiException.class)
                .extracting(e -> ((DatiException) e).getCode())
                .isEqualTo(ErrorCode.INVALID_PARAMETER);
    }

    @Test
    @DisplayName("Character count uses code points rather than UTF-16 units")
    void countsCodePoints() {
        String fourEmoji = "😀😀😀😀";
        String eightEmoji = "😀".repeat(8);

        assertThat(PasswordPolicy.isValid(fourEmoji)).isFalse();
        assertThat(PasswordPolicy.isValid(eightEmoji)).isTrue();
    }
}
