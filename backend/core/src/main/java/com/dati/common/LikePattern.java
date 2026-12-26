package com.dati.common;

/** Escapes LIKE wildcards for patterns that use {@code !} as the escape character. */
public final class LikePattern {

    private LikePattern() {
    }

    /** Escapes {@code !}, {@code %} and {@code _} so the value matches literally under {@code ESCAPE '!'}. */
    public static String escape(String value) {
        return value.replace("!", "!!")
                .replace("%", "!%")
                .replace("_", "!_");
    }
}
