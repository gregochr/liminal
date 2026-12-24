package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;

import java.io.IOException;
import java.time.Duration;
import java.util.Map;

import org.junit.jupiter.api.Test;

/** What a call makes of a service that answers badly, slowly or not at all. */
class HomeControlTransportTest extends SonosFixture {

    @Test
    void aBodyThatIsNotJsonDoesNotHideTheStatus() {
        service.answer("POST", "/v1/rooms/lounge/pause", 503, "<html>");

        assertThat(sonos.pause("lounge")).isEqualTo(new CommandResult.NotApplied("status-503"));
    }

    @Test
    void aConnectionRefusedIsNotApplied() throws IOException {
        HomeControlSonos away = new HomeControlSonos(FakeService.nothingListens());

        assertThat(away.pause("lounge")).isEqualTo(new CommandResult.NotApplied("connection-refused"));
        assertThat(away.state()).isEmpty();
        assertThat(away.catalogue()).isEmpty();
        assertThat(away.command(ID)).isEqualTo(new CommandLookup.Unavailable());
    }

    @Test
    void anEmptyAnswerIsUnreadable() {
        service.answer("POST", "/v1/rooms/lounge/pause", 200, "");

        assertThat(sonos.pause("lounge")).isEqualTo(new CommandResult.Unknown("unreadable", null));
    }

    @Test
    void aHangUpWithNoAnswerIsUnknown() {
        service.hangUp("POST", "/v1/rooms/lounge/pause");

        assertThat(sonos.pause("lounge")).isEqualTo(new CommandResult.Unknown("no-answer", null));
    }

    @Test
    void anAnswerThatNeverComesIsUnknownAfterTheTimeLimit() {
        service.silent("POST", "/v1/rooms/lounge/pause");
        HomeControlSonos impatient = new HomeControlSonos(service.url(), SHORT);

        CommandResult result = assertTimeoutPreemptively(Duration.ofSeconds(FakeService.PATIENCE_SECONDS),
            () -> impatient.pause("lounge"));

        assertThat(result).isEqualTo(new CommandResult.Unknown("no-answer", null));
    }

    @Test
    void theTimeLimitIsForTheWholeAnswerNotForEachReadOfIt() {
        service.drippingBody("POST", "/v1/rooms/lounge/pause", 202,
            Map.of("Location", "/v1/commands/00000000-0000-4000-8000-000000000042"));
        HomeControlSonos impatient = new HomeControlSonos(service.url(), SHORT);

        CommandResult result = assertTimeoutPreemptively(Duration.ofSeconds(FakeService.PATIENCE_SECONDS),
            () -> impatient.pause("lounge"));

        assertThat(result).isEqualTo(
            new CommandResult.Unknown("unreadable", "00000000-0000-4000-8000-000000000042"));
    }

    @Test
    void anAnswerToACommandIsReadOnlyUpToItsLimit() {
        String succeeded = "{\"status\":\"succeeded\"}";
        service.answer("POST", "/v1/rooms/lounge/pause", 200, padded(succeeded, WireReader.LARGEST_BODY));
        service.answer("POST", "/v1/rooms/lounge/unmute", 200,
            padded(succeeded, WireReader.LARGEST_BODY + 1));

        assertThat(sonos.pause("lounge")).isEqualTo(new CommandResult.Done(null));
        assertThat(sonos.unmute("lounge")).isEqualTo(new CommandResult.Unknown("unreadable", null));
    }

    @Test
    void aStateTooLargeToHoldIsNotRead() {
        service.answer("GET", "/v1/state", 200, padded("{\"resources\":{}}", WireReader.LARGEST_BODY + 1));

        assertThat(sonos.state()).isEmpty();
    }

    @Test
    void theUsualTimeLimitsAreTwoAndTwelveSeconds() {
        assertThat(Timeouts.DEFAULT).isEqualTo(new Timeouts(Duration.ofSeconds(2), Duration.ofSeconds(12)));
    }
}
