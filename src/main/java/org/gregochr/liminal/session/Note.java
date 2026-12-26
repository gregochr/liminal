package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.Contained;
import org.gregochr.liminal.homecontrol.RampRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * What is kept of a fade on one room or light, so that nothing about it has to be guessed after a gap.
 *
 * @param level the volume or brightness the fade was last seen at; {@link #OFF} for a light that was off, or null
 * @param heard the volume the room was last heard at after its fade was over, which a person may have set, or null
 * @param ramp the ramp as it was last seen or posted, or null
 * @param commandId the command that posted it, or null if there is none whose outcome says anything
 * @param epoch the service's epoch then, or null
 */
record Note(Integer level, Integer heard, RampRequest ramp, String commandId, String epoch) {

    static final int OFF = -1;

    static final Note NONE = new Note(null, null, null, null, null);

    private static final Logger LOG = LoggerFactory.getLogger(Note.class);

    Note level(Integer seen) {
        return new Note(seen, heard, ramp, commandId, epoch);
    }

    Note heard(Integer volume) {
        return new Note(level, volume, ramp, commandId, epoch);
    }

    Note posted(RampRequest seen, String id, String current) {
        return new Note(level, heard, seen, id, current);
    }

    /**
     * With another room's fade, if that is newer than its own: without a command, which belongs to the other room.
     */
    Note carrying(RampRequest other) {
        // One with no start is not known to be newer than anything.
        boolean newer = ramp == null || ramp.startAt() == null
            || other.startAt() != null && ramp.startAt().isBefore(other.startAt());
        return newer ? new Note(level, heard, other, null, null) : this;
    }

    /** Without its command, once liminal has itself done what ends it: that says nothing about a person. */
    Note unposted() {
        return new Note(level, heard, ramp, null, null);
    }

    /** Whether the ramp's end has passed. */
    boolean ranOut(Instant now) {
        return ramp != null && ramp.startAt() != null && !now.isBefore(ramp.startAt().plusMillis(ramp.durationMs()));
    }

    /** The volume the ramp has reached by now, taken as a straight line, or null when it is not running. */
    Integer reached(Instant now) {
        if (ramp == null || ramp.from() == null || ramp.startAt() == null || ranOut(now)) {
            return null;
        }
        // A ramp with no length is only still to run before its start, where it is as it began.
        if (ramp.durationMs() <= 0) {
            return ramp.from().intValue();
        }
        long gone = Math.max(0, Duration.between(ramp.startAt(), now).toMillis());
        return ramp.from().add(ramp.to().subtract(ramp.from()).multiply(BigDecimal.valueOf(gone))
            .divide(BigDecimal.valueOf(ramp.durationMs()), 0, RoundingMode.HALF_UP)).intValue();
    }

    /** One line for each room or light; no name, curve, key or epoch holds a semicolon. */
    static String write(Map<String, Note> notes) {
        return notes.entrySet().stream().map(entry -> entry.getKey() + ';' + entry.getValue().line())
            .collect(Collectors.joining("\n"));
    }

    static Map<String, Note> read(String text) {
        Map<String, Note> notes = new LinkedHashMap<>();
        if (text != null && !text.isEmpty()) {
            // A line that cannot be read is passed over: the rest of the session is still there to be stopped.
            text.lines().forEach(line -> {
                String[] parts = line.split(";", -1);
                Note note = Contained.call(() -> parse(parts), LOG, "A saved fade could not be read");
                if (note != null) {
                    notes.put(parts[0], note);
                }
            });
        }
        return notes;
    }

    private String line() {
        String seen = String.join(";", text(level), text(heard), text(commandId), text(epoch));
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
        RampRequest ramp = parts.length == 5 ? null : new RampRequest(parts[5], parts[6],
            value(parts[7], BigDecimal::new), value(parts[8], BigDecimal::new), value(parts[9], Integer::valueOf),
            value(parts[10], Integer::valueOf), Long.parseLong(parts[11]), value(parts[12], Instant::parse),
            Boolean.parseBoolean(parts[13]));
        return new Note(value(parts[1], Integer::valueOf), value(parts[2], Integer::valueOf), ramp,
            value(parts[3], Function.identity()), value(parts[4], Function.identity()));
    }

    private static <T> T value(String text, Function<String, T> read) {
        return text.isEmpty() ? null : read.apply(text);
    }
}
