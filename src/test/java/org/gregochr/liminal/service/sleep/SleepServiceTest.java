package org.gregochr.liminal.service.sleep;

import org.gregochr.liminal.service.ConflictException;
import org.gregochr.liminal.service.UnavailableException;
import org.gregochr.liminal.service.engine.SessionPhase;
import org.gregochr.liminal.service.engine.SleepOrder;
import org.gregochr.liminal.service.settings.SettingsService;
import org.gregochr.liminal.service.settings.SettingsView;
import org.gregochr.liminal.session.StopOutcome;
import org.gregochr.liminal.support.FakeEngine;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class SleepServiceTest {

    private final SettingsService settings = mock(SettingsService.class);
    private final FakeEngine engine = new FakeEngine();
    private final SleepService service = new SleepService(settings, engine);

    private static final List<SettingsView.Room> ROOMS = List.of(new SettingsView.Room("atrium", "Atrium"));
    private static final List<SettingsView.Group> GROUPS =
        List.of(new SettingsView.Group("rooms/atrium", "Atrium"));
    private static final SettingsView.Favourite RAIN = new SettingsView.Favourite("rainfall", "Rainfall FM");

    private void chosen(boolean sonos, List<SettingsView.Room> rooms, SettingsView.Favourite sleep, boolean hue,
            List<SettingsView.Group> groups) {
        when(settings.get(1)).thenReturn(new SettingsView(sonos, rooms, null, sleep, 25, "linear", hue, groups));
    }

    @Test
    void startsWithWhatIsChosen() {
        chosen(true, ROOMS, RAIN, true, GROUPS);

        service.start(1);

        assertThat(engine.sleeps).containsExactly(new SleepOrder(1, List.of("atrium"), "rainfall",
            List.of("rooms/atrium"), 25, "linear"));
    }

    @Test
    void leavesOutWhatIsSwitchedOff() {
        chosen(false, ROOMS, RAIN, true, GROUPS);
        service.start(1);
        chosen(true, ROOMS, RAIN, false, GROUPS);
        engine.sessions.put(1L, List.of(FakeEngine.sleep(SessionPhase.ENDED),
            FakeEngine.wake(2, SessionPhase.RUNNING)));
        service.start(1);

        assertThat(engine.sleeps).containsExactly(
            new SleepOrder(1, List.of(), null, List.of("rooms/atrium"), 25, "linear"),
            new SleepOrder(1, List.of("atrium"), "rainfall", List.of(), 25, "linear"));
    }

    @Test
    void refusesWhileOneIsRunning() {
        chosen(true, ROOMS, RAIN, true, GROUPS);
        engine.sessions.put(1L, List.of(FakeEngine.sleep(SessionPhase.STARTING)));

        assertThatThrownBy(() -> service.start(1)).isInstanceOf(ConflictException.class)
            .hasMessageContaining("already running");
        assertThat(engine.sleeps).isEmpty();
    }

    @Test
    void refusesWhenNothingIsOnOrAChoiceIsMissing() {
        chosen(false, ROOMS, RAIN, false, GROUPS);
        assertThatThrownBy(() -> service.start(1)).hasMessageContaining("Neither");
        chosen(true, List.of(), RAIN, false, GROUPS);
        assertThatThrownBy(() -> service.start(1)).hasMessageContaining("room and a sleep favourite");
        chosen(true, ROOMS, null, false, GROUPS);
        assertThatThrownBy(() -> service.start(1)).hasMessageContaining("room and a sleep favourite");
        chosen(false, ROOMS, RAIN, true, List.of());
        assertThatThrownBy(() -> service.start(1)).hasMessageContaining("Hue room or zone");
        assertThat(engine.sleeps).isEmpty();
    }

    @Test
    void stopsTheUsersSleep() {
        assertThat(service.stop(1).join()).isEqualTo(StopOutcome.QUIET);
        assertThat(engine.calls).containsExactly("stopSleep 1");
    }

    @Test
    void stopIsNotKeptWaitingByAStartReadingTheSettingsAndTheStoppedSleepDoesNotStart()
            throws InterruptedException, ExecutionException, TimeoutException {
        CountDownLatch reading = new CountDownLatch(1);
        CountDownLatch read = new CountDownLatch(1);
        SettingsView view = new SettingsView(true, ROOMS, null, RAIN, 25, "linear", false, List.of());
        when(settings.get(1)).thenAnswer(call -> {
            reading.countDown();
            assertThat(read.await(5, TimeUnit.SECONDS)).isTrue();
            return view;
        });
        CompletableFuture<Void> starting = CompletableFuture.runAsync(() -> service.start(1),
            task -> Thread.ofPlatform().daemon().start(task));
        assertThat(reading.await(5, TimeUnit.SECONDS)).isTrue();

        CompletableFuture.supplyAsync(() -> service.stop(1), task -> Thread.ofPlatform().daemon().start(task))
            .get(5, TimeUnit.SECONDS);
        read.countDown();

        assertThatThrownBy(() -> starting.get(5, TimeUnit.SECONDS)).hasRootCauseInstanceOf(ConflictException.class);
        assertThat(engine.sleeps).isEmpty();
        service.start(1);
        assertThat(engine.sleeps).hasSize(1);
    }

    @Test
    void cannotStartWhileStillStartingUp() {
        engine.loaded = false;

        assertThatThrownBy(() -> service.start(1)).isInstanceOf(UnavailableException.class);
    }

    @Test
    void soundAloneOrLightsAloneCanBeStartedWithoutTheOthersChoices() {
        chosen(true, ROOMS, RAIN, false, List.of());
        service.start(1);
        chosen(false, List.of(), null, true, GROUPS);
        service.start(1);

        assertThat(engine.sleeps).hasSize(2);
    }
}
