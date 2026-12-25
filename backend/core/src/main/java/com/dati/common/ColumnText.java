package com.dati.common;

/**
 * Fits text to a database column: removes characters a column cannot store and truncates to the column width
 * without splitting a code point.
 */
public final class ColumnText {

    private ColumnText() {
    }

    /** Removes NUL characters and unpaired surrogates, then keeps at most {@code limit} UTF-16 units. */
    public static String fit(String value, int limit) {
        return fit(value, limit, false);
    }

    /** Like {@link #fit(String, int)} and also removes ISO control characters. */
    public static String fitWithoutControls(String value, int limit) {
        return fit(value, limit, true);
    }

    private static String fit(String value, int limit, boolean stripControls) {
        if (value == null) {
            return null;
        }
        if (limit <= 0) {
            return "";
        }
        var normalized = new StringBuilder(Math.min(value.length(), limit));
        for (int offset = 0; offset < value.length() && normalized.length() < limit;) {
            int codePoint = value.codePointAt(offset);
            int chars = Character.charCount(codePoint);
            offset += chars;
            if (codePoint == 0 || (stripControls && Character.isISOControl(codePoint))
                || (codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE)) {
                continue;
            }
            if (normalized.length() + chars > limit) {
                break;
            }
            normalized.appendCodePoint(codePoint);
        }
        return normalized.toString();
    }
}
