package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.RampRequest;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * What is kept of a fade on one room or light, so that a restart can post it as it stood and can tell whether
 * somebody has acted since.
 *
 * @param level the volume or brightness last seen; {@link #OFF} for a light that was off, or null if none was seen
 * @param ramp the ramp as it was last seen, or null
 */
record Note(Integer level, RampRequest ramp) {

    static final int OFF = -1;

    static final Note NONE = new Note(null, null);

    Note level(Integer seen) {
        return new Note(seen, ramp);
    }

    Note ramp(RampRequest seen) {
        return new Note(level, seen);
    }

    /** One line for each room or light; no name, curve or key holds a semicolon. */
    static String write(Map<String, Note> notes) {
        return notes.entrySet().stream().map(entry -> entry.getKey() + ';' + entry.getValue().line())
            .collect(Collectors.joining("\n"));
    }

    static Map<String, Note> read(String text) {
        Map<String, Note> notes = new LinkedHashMap<>();
        if (text != null && !text.isEmpty()) {
            text.lines().forEach(line -> {
                String[] parts = line.split(";", -1);
                notes.put(parts[0], parse(parts));
            });
        }
        return notes;
    }

    private String line() {
        String seen = text(level);
        if (ramp == null) {
            return seen;
        }
        return String.join(";", seen, ramp.rampKey(), ramp.curve(), text(ramp.from()), text(ramp.to()),
            text(ramp.mirekFrom()), text(ramp.mirekTo()), text(ramp.durationMs()), text(ramp.startAt()),
            text(ramp.thenOff()));
    }

    private static String text(Object value) {
        return value == null ? "" : value.toString();
    }

    private static Note parse(String[] parts) {
        Integer level = value(parts[1], Integer::valueOf);
        if (parts.length == 2) {
            return new Note(level, null);
        }
        return new Note(level, new RampRequest(parts[2], parts[3], value(parts[4], BigDecimal::new),
            value(parts[5], BigDecimal::new), value(parts[6], Integer::valueOf), value(parts[7], Integer::valueOf),
            Long.parseLong(parts[8]), value(parts[9], Instant::parse), Boolean.parseBoolean(parts[10])));
    }

    private static <T> T value(String text, Function<String, T> read) {
        return text.isEmpty() ? null : read.apply(text);
    }
}
