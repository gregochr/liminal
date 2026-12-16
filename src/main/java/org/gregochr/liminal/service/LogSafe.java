package org.gregochr.liminal.service;

/**
 * Makes caller-supplied values safe to put in a log line.
 *
 * <p>A log statement that interpolates request data lets whoever supplied it write into the
 * log: a newline plus a plausible-looking prefix forges an entry, and control characters can
 * corrupt whatever reads the file. CodeQL's {@code java/log-injection} flags it, and it is a
 * real issue rather than a style nit — these logs are the only record of what happened at
 * alarm time, so being able to forge them matters.
 *
 * <p>Every log statement that interpolates request-derived text goes through here, and the
 * CodeQL gate (zero findings) holds that line.
 */
public final class LogSafe {

    /** Long enough for any legitimate username, device id or namespace. */
    private static final int MAX_LENGTH = 120;

    private LogSafe() {
    }

    /**
     * Strips control characters and truncates.
     *
     * <p>Replaces rather than removes, so {@code "alice\nINFO: fake"} becomes visibly
     * mangled instead of silently becoming two plausible-looking fields.
     */
    public static String value(Object raw) {
        return value(raw, MAX_LENGTH);
    }

    /** As {@link #value(Object)} with a caller-chosen cap, for values that are legitimately longer. */
    public static String value(Object raw, int maxLength) {
        if (raw == null) {
            return "null";
        }
        String s = String.valueOf(raw);
        StringBuilder out = new StringBuilder(Math.min(s.length(), maxLength));
        for (int i = 0; i < s.length() && out.length() < maxLength; i++) {
            char c = s.charAt(i);
            out.append(Character.isISOControl(c) ? '?' : c);
        }
        if (s.length() > maxLength) {
            out.append("...[truncated]");
        }
        return out.toString();
    }
}
