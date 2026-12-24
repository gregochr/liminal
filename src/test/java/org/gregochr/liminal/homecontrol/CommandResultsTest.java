package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.MissingNode;

import java.io.IOException;
import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpTimeoutException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.web.client.ResourceAccessException;

/** Every row of the result mapping of STEP-9G 3.1, and answers it does not list. */
class CommandResultsTest {

    private static final String ID = "00000000-0000-4000-8000-000000000042";

    private static CommandResults.Answer answer(int status, boolean applied, String body) throws IOException {
        JsonNode node = body == null ? MissingNode.getInstance() : new ObjectMapper().readTree(body);
        return new CommandResults.Answer(status, applied, node, null);
    }

    private static String outcome(String status) {
        return "{\"commandId\":\"" + ID + "\",\"status\":\"" + status + "\"}";
    }

    private static String problem(String slug, String reason) {
        String extra = reason == null ? "" : ",\"reason\":\"" + reason + "\"";
        return "{\"type\":\"urn:home-control:problem:" + slug + "\"" + extra + "}";
    }

    @ParameterizedTest
    @CsvSource({"COMMAND", "RAMP_START", "RAMP_DELETE"})
    void aSucceededOutcomeIsDone(CommandResults.Kind kind) throws IOException {
        assertThat(CommandResults.of(kind, answer(200, true, outcome("succeeded"))))
            .isEqualTo(new CommandResult.Done(ID));
    }

    @Test
    void aRampThatIsRunningAndWasWaitedForIsDone() throws IOException {
        assertThat(CommandResults.of(CommandResults.Kind.RAMP_START, answer(202, true, outcome("running"))))
            .isEqualTo(new CommandResult.Done(ID));
    }

    @ParameterizedTest
    @CsvSource({
        "RAMP_START, false, running",
        "RAMP_START, true, queued",
        "COMMAND, true, running",
        "RAMP_DELETE, true, running",
        "COMMAND, false, queued",
        "COMMAND, false, succeeded",
    })
    void anyOther202IsUnknownWithItsId(CommandResults.Kind kind, boolean applied, String status) throws IOException {
        assertThat(CommandResults.of(kind, answer(202, applied, outcome(status))))
            .isEqualTo(new CommandResult.Unknown("status-" + status, ID));
    }

    @ParameterizedTest
    @CsvSource({"cancelled", "superseded", "abandoned", "queued", "something-new"})
    void a200ThatDidNotSucceedIsUnknown(String status) throws IOException {
        assertThat(CommandResults.of(CommandResults.Kind.COMMAND, answer(200, true, outcome(status))))
            .isEqualTo(new CommandResult.Unknown("status-" + status, ID));
    }

    @ParameterizedTest
    @CsvSource({"200", "202"})
    void anAnswerNobodyCanReadIsUnknown(int status) throws IOException {
        assertThat(CommandResults.of(CommandResults.Kind.RAMP_START, answer(status, true, null)))
            .isEqualTo(new CommandResult.Unknown("unreadable", null));
    }

    @Test
    void aDeletedRampIsDone() throws IOException {
        String body = "{\"commandId\":\"" + ID + "\",\"status\":\"cancelled\",\"cancelReason\":\"deleted\"}";

        assertThat(CommandResults.of(CommandResults.Kind.RAMP_DELETE, answer(200, false, body)))
            .isEqualTo(new CommandResult.Done(ID));
    }

    @Test
    void aCancelledDeletedOutcomeIsNotDoneForAnyOtherCommand() throws IOException {
        String body = "{\"status\":\"cancelled\",\"cancelReason\":\"deleted\"}";

        assertThat(CommandResults.of(CommandResults.Kind.RAMP_START, answer(200, true, body)))
            .isInstanceOf(CommandResult.Unknown.class);
    }

    @Test
    void anOutcomeSayingCancelledDeletedIsNotDoneForAnOrdinaryCommand() throws IOException {
        String body = "{\"status\":\"cancelled\",\"cancelReason\":\"deleted\"}";

        assertThat(CommandResults.of(CommandResults.Kind.COMMAND, answer(200, true, body)))
            .isEqualTo(new CommandResult.Unknown("status-cancelled", null));
    }

    @Test
    void anAnswerWithNeitherAnIdNorALocationHasNoId() throws IOException {
        assertThat(CommandResults.of(CommandResults.Kind.COMMAND, answer(200, true, "{\"status\":\"succeeded\"}")))
            .isEqualTo(new CommandResult.Done(null));
    }

    @Test
    void aRampCancelledForAnotherReasonIsUnknownToADelete() throws IOException {
        String body = "{\"status\":\"cancelled\",\"cancelReason\":\"paused\"}";

        assertThat(CommandResults.of(CommandResults.Kind.RAMP_DELETE, answer(200, false, body)))
            .isEqualTo(new CommandResult.Unknown("status-cancelled", null));
    }

    @Test
    void onlyACancelledRampCountsAsDeletedWhateverTheReasonSays() throws IOException {
        String body = "{\"status\":\"superseded\",\"cancelReason\":\"deleted\"}";

        assertThat(CommandResults.of(CommandResults.Kind.RAMP_DELETE, answer(200, false, body)))
            .isEqualTo(new CommandResult.Unknown("status-superseded", null));
    }

    @Test
    void aMemberThatIsNotTextReadsAsAbsent() throws IOException {
        assertThat(CommandResults.of(CommandResults.Kind.COMMAND,
            answer(500, false, "{\"type\":5,\"reason\":7,\"commandId\":[\"x\"]}")))
            .isEqualTo(new CommandResult.Unknown("status-500", null));
    }

    @ParameterizedTest
    @CsvSource({"404, not-found, no-ramp", "409, conflict, ramp-ending"})
    void aRampThatIsGoneOrEndingCountsAsDeleted(int status, String slug, String reason) throws IOException {
        assertThat(CommandResults.of(CommandResults.Kind.RAMP_DELETE, answer(status, false, problem(slug, reason))))
            .isEqualTo(new CommandResult.Done(null));
    }

    @ParameterizedTest
    @CsvSource({
        "COMMAND, 404, not-found, no-ramp, Refused",
        "RAMP_DELETE, 409, conflict, no-ramp, Unknown",
        "RAMP_DELETE, 404, not-found, ramp-ending, Refused",
        "RAMP_DELETE, 404, unknown-resource, , Refused",
        "COMMAND, 409, conflict, ramp-ending, Unknown",
    })
    void onlyTheTwoExactAnswersCountAsDeleted(CommandResults.Kind kind, int status, String slug, String reason,
            String expected) throws IOException {
        CommandResult result = CommandResults.of(kind, answer(status, false, problem(slug, reason)));

        assertThat(result.getClass().getSimpleName()).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource({
        "503, false, device-offline, , device-offline",
        "503, false, api-disabled, , api-disabled",
        "503, false, shutting-down, , shutting-down",
        "503, false, , , status-503",
        "503, true, rate-limited, , rate-limited",
        "429, false, queue-full, , queue-full",
        "429, false, rate-limited, , rate-limited",
        "409, true, stale, , stale",
    })
    void whatCertainlyChangedNothingIsNotApplied(int status, boolean applied, String slug, String reason,
            String expected) throws IOException {
        String body = slug == null ? null : problem(slug, reason);

        assertThat(CommandResults.of(CommandResults.Kind.COMMAND, answer(status, applied, body)))
            .isEqualTo(new CommandResult.NotApplied(expected));
    }

    @ParameterizedTest
    @CsvSource({
        "400, invalid-request, , invalid-request",
        "404, unknown-resource, , unknown-resource",
        "404, not-found, , not-found",
        "409, conflict, unplayable, unplayable",
        "409, conflict, no-playable-uri, no-playable-uri",
        "409, conflict, fixed-volume, fixed-volume",
    })
    void whatTheServiceWillNotDoIsRefused(int status, String slug, String reason, String expected)
            throws IOException {
        assertThat(CommandResults.of(CommandResults.Kind.COMMAND, answer(status, true, problem(slug, reason))))
            .isEqualTo(new CommandResult.Refused(expected, null));
    }

    @ParameterizedTest
    @CsvSource({
        "503, true, shutting-down, ",
        "503, true, device-offline, ",
        "503, true, api-disabled, ",
        "429, false, too-many, ",
        "429, false, stale, ",
        "409, true, queue-full, ",
        "409, true, conflict, group-changed",
        "409, true, conflict, regroup-mismatch",
        "409, true, conflict, ramp-limit",
        "409, false, conflict, self-join",
        "500, true, internal, ",
        "502, true, device-error, ",
        "504, true, device-timeout, ",
        "403, false, forbidden-origin, ",
        "415, false, unsupported-media-type, ",
        "418, false, , ",
    })
    void anythingElseIsUnknown(int status, boolean applied, String slug, String reason) throws IOException {
        String body = slug == null ? null : problem(slug, reason);

        CommandResult result = CommandResults.of(CommandResults.Kind.COMMAND, answer(status, applied, body));

        assertThat(result).isInstanceOf(CommandResult.Unknown.class);
        assertThat(((CommandResult.Unknown) result).reason())
            .isEqualTo(reason != null ? reason : slug != null ? slug : "status-" + status);
    }

    @Test
    void theCommandIdComesFromTheLocationWhenTheBodyHasNone() throws IOException {
        CommandResults.Answer located = new CommandResults.Answer(202, false, MissingNode.getInstance(),
            "/v1/commands/" + ID);

        assertThat(CommandResults.of(CommandResults.Kind.COMMAND, located))
            .isEqualTo(new CommandResult.Unknown("unreadable", ID));
    }

    @ParameterizedTest
    @CsvSource({"/v1/commands/../state", "/v1/other/00000000-0000-4000-8000-000000000042",
        "/v1/comments/00000000-0000-4000-8000-000000000042"})
    void aLocationThatIsNotACommandGivesNoId(String location) {
        CommandResults.Answer located = new CommandResults.Answer(202, false, MissingNode.getInstance(), location);

        assertThat(CommandResults.of(CommandResults.Kind.COMMAND, located))
            .isEqualTo(new CommandResult.Unknown("unreadable", null));
    }

    @Test
    void aCommandIdThatIsNotAUuidIsNotKept() throws IOException {
        assertThat(CommandResults.of(CommandResults.Kind.COMMAND,
            answer(200, true, "{\"commandId\":\"../x\",\"status\":\"succeeded\"}")))
            .isEqualTo(new CommandResult.Done(null));
    }

    @Test
    void aRefusedConnectionIsNotAppliedHoweverDeepItIsWrapped() {
        Exception wrapped = new IllegalStateException(new IOException(new ConnectException("refused")));

        assertThat(CommandResults.ofFailure(wrapped))
            .isEqualTo(new CommandResult.NotApplied("connection-refused"));
    }

    @Test
    void aConnectionThatTimedOutBeforeItWasMadeSentNothing() {
        CommandResult notApplied = new CommandResult.NotApplied("connection-refused");
        HttpConnectTimeoutException timedOut = new HttpConnectTimeoutException("HTTP connect timed out");

        assertThat(CommandResults.ofFailure(timedOut)).isEqualTo(notApplied);
        assertThat(CommandResults.ofFailure(new IOException(timedOut))).isEqualTo(notApplied);
        assertThat(CommandResults.ofFailure(new ResourceAccessException("I/O error", new IOException(timedOut))))
            .isEqualTo(notApplied);
    }

    @Test
    void aRequestThatTimedOutAfterConnectingMayHaveBeenSent() {
        assertThat(CommandResults.ofFailure(new IOException(new HttpTimeoutException("request timed out"))))
            .isEqualTo(new CommandResult.Unknown("no-answer", null));
    }

    @ParameterizedTest
    @CsvSource({
        "503, true, device-offline, true",
        "504, true, device-timeout, true",
        "502, true, device-error, true",
        "500, true, internal, true",
        "409, true, conflict, true",
        "503, true, shutting-down, false",
        "500, false, internal, false",
        "302, true, internal, false",
        "399, true, internal, false",
    })
    void aFailedOutcomeThatWasWaitedForHasEnded(int status, boolean applied, String slug, boolean ended)
            throws IOException {
        assertThat(CommandResults.of(CommandResults.Kind.COMMAND, answer(status, applied, problem(slug, null))))
            .isEqualTo(new CommandResult.Unknown(slug, null, ended));
    }

    @Test
    void anOutcomeAnsweredWithSuccessStatusIsNotMarkedEnded() throws IOException {
        assertThat(CommandResults.of(CommandResults.Kind.COMMAND, answer(200, true, outcome("cancelled"))))
            .isEqualTo(new CommandResult.Unknown("status-cancelled", ID, false));
    }

    @Test
    void aTimeoutOrAnyOtherFailureIsUnknown() {
        assertThat(CommandResults.ofFailure(new IOException(new HttpTimeoutException("slow"))))
            .isEqualTo(new CommandResult.Unknown("no-answer", null));
        assertThat(CommandResults.ofFailure(new IllegalStateException("odd")))
            .isEqualTo(new CommandResult.Unknown("no-answer", null));
    }
}
