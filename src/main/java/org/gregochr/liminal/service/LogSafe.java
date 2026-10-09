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
 * <p>This is deliberately reusable. There are a further eleven pre-existing
 * {@code log-injection} findings in the baseline (see {@code .github/codeql-baseline.json}),
 * across {@code AlarmService}, {@code PlaybackConfigService}, {@code SchedulerService},
 * {@code UserService}, {@code SonosCallbackController} and {@code SseAsyncErrorHandler}.
 * Routing those through here would retire them and let the baseline drop — worth doing, but
 * as its own change rather than buried in an unrelated one.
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
        if (raw == null) {
            return "null";
        }
        String s = String.valueOf(raw);
        StringBuilder out = new StringBuilder(Math.min(s.length(), MAX_LENGTH));
        for (int i = 0; i < s.length() && out.length() < MAX_LENGTH; i++) {
            char c = s.charAt(i);
            out.append(Character.isISOControl(c) ? '?' : c);
        }
        if (s.length() > MAX_LENGTH) {
            out.append("...[truncated]");
        }
        return out.toString();
    }
}
