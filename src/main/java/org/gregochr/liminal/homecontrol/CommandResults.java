package org.gregochr.liminal.homecontrol;

import com.fasterxml.jackson.databind.JsonNode;

import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;
import java.util.Set;
import java.util.regex.Pattern;

/** The mapping of a service's answer to a command onto a {@link CommandResult} (STEP-9G 3.1). */
final class CommandResults {

    /** Which command was sent: a ramp's answers differ from the rest. */
    enum Kind {
        /** Any command that is over when it is carried out. */
        COMMAND,
        /** The start of a ramp, which is done once it is installed. */
        RAMP_START,
        /** The deletion of a ramp, which answers at once. */
        RAMP_DELETE
    }

    /**
     * An answer as it came back.
     *
     * @param status the HTTP status
     * @param preferenceApplied whether the answer says {@code Preference-Applied}, which only an outcome does
     * @param body the parsed body, a missing node if there was none or it could not be read
     * @param location the {@code Location} header, or null
     */
    record Answer(int status, boolean preferenceApplied, JsonNode body, String location) {
    }

    private static final Pattern UUID_PATTERN =
        Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final String COMMANDS = "/v1/commands/";
    private static final Set<String> REFUSED_REASONS = Set.of("unplayable", "no-playable-uri", "fixed-volume");

    private CommandResults() {
    }

    /**
     * Maps an answer.
     *
     * @param kind what was sent
     * @param answer what came back
     * @return the result
     */
    static CommandResult of(Kind kind, Answer answer) {
        String id = commandId(answer);
        if (answer.status() == 200 || answer.status() == 202) {
            return accepted(kind, answer, id);
        }
        if (kind == Kind.RAMP_DELETE && rampAlreadyGone(answer)) {
            return new CommandResult.Done(id);
        }
        return problem(answer, id);
    }

    private static boolean rampAlreadyGone(Answer answer) {
        String reason = text(answer.body(), "reason");
        return answer.status() == 404 && "no-ramp".equals(reason)
            || answer.status() == 409 && "ramp-ending".equals(reason);
    }

    private static CommandResult problem(Answer answer, String id) {
        int status = answer.status();
        String slug = slug(answer.body());
        String reason = text(answer.body(), "reason");
        String cause = cause(status, slug, reason);
        if (notApplied(answer, slug)) {
            return new CommandResult.NotApplied(cause);
        }
        if (status == 400 || status == 404 || reason != null && REFUSED_REASONS.contains(reason)) {
            return new CommandResult.Refused(cause, id);
        }
        // A problem with Preference-Applied is the outcome of a command that was waited for, so it is over. One
        // abandoned at shutdown is the exception: nobody saw how far it got.
        boolean ended = status >= 400 && answer.preferenceApplied() && !"shutting-down".equals(slug);
        return new CommandResult.Unknown(cause, id, ended);
    }

    private static String cause(int status, String slug, String reason) {
        if (reason != null) {
            return reason;
        }
        return slug != null ? slug : "status-" + status;
    }

    private static boolean notApplied(Answer answer, String slug) {
        // A 503 without Preference-Applied turned the command away at the door.
        if (answer.status() == 503 && !answer.preferenceApplied() || "rate-limited".equals(slug)) {
            return true;
        }
        return answer.status() == 409 && "stale".equals(slug) || answer.status() == 429 && "queue-full".equals(slug);
    }

    private static CommandResult accepted(Kind kind, Answer answer, String id) {
        String state = text(answer.body(), "status");
        boolean done = answer.status() == 200 ? finished(kind, answer, state) : installed(kind, answer, state);
        if (done) {
            return new CommandResult.Done(id);
        }
        return new CommandResult.Unknown(state == null ? "unreadable" : "status-" + state, id);
    }

    /** Whether a 200's outcome did what was asked. A deleted ramp's own outcome says it was cancelled. */
    private static boolean finished(Kind kind, Answer answer, String state) {
        if ("succeeded".equals(state)) {
            return true;
        }
        return kind == Kind.RAMP_DELETE && "cancelled".equals(state)
            && "deleted".equals(text(answer.body(), "cancelReason"));
    }

    /** Whether a 202 says the ramp is installed and running. */
    private static boolean installed(Kind kind, Answer answer, String state) {
        return kind == Kind.RAMP_START && answer.preferenceApplied() && "running".equals(state);
    }

    /**
     * Maps a failure to get any answer at all. Only a connection that was never made, refused or timed out, certainly
     * sent nothing.
     *
     * @param failure what was thrown
     * @return the result
     */
    static CommandResult ofFailure(Throwable failure) {
        Throwable cause = failure;
        while (cause != null) {
            if (cause instanceof ConnectException || cause instanceof HttpConnectTimeoutException) {
                return new CommandResult.NotApplied("connection-refused");
            }
            cause = cause.getCause();
        }
        return new CommandResult.Unknown("no-answer", null);
    }

    /**
     * Whether text is shaped like a command id, so it is safe to put in a path.
     *
     * @param id the text, or null
     * @return true if it is a lowercase UUID
     */
    static boolean isCommandId(String id) {
        return id != null && UUID_PATTERN.matcher(id).matches();
    }

    private static String commandId(Answer answer) {
        String id = text(answer.body(), "commandId");
        if (isCommandId(id)) {
            return id;
        }
        String location = answer.location();
        if (location == null || !location.startsWith(COMMANDS)) {
            return null;
        }
        String fromLocation = location.substring(COMMANDS.length());
        return isCommandId(fromLocation) ? fromLocation : null;
    }

    private static String slug(JsonNode body) {
        String type = text(body, "type");
        return type == null ? null : type.substring(type.lastIndexOf(':') + 1);
    }

    private static String text(JsonNode body, String name) {
        JsonNode value = body.path(name);
        return value.isTextual() ? value.textValue() : null;
    }
}
