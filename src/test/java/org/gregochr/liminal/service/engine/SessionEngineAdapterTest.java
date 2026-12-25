package org.gregochr.liminal.service.engine;

import static org.mockito.Mockito.times;
import org.gregochr.liminal.homecontrol.HueGroup;
import org.gregochr.liminal.service.ConflictException;
import org.gregochr.liminal.session.Fired;
import org.gregochr.liminal.session.SessionEngine;
import org.gregochr.liminal.session.SessionId;
import org.gregochr.liminal.session.SessionKind;
import org.gregochr.liminal.session.SessionView;
import org.gregochr.liminal.session.Shown;
import org.gregochr.liminal.session.SleepPlan;
import org.gregochr.liminal.session.StopOutcome;
import org.gregochr.liminal.session.WakeRuns;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class SessionEngineAdapterTest {

    private static final Instant DUE = Instant.parse("2026-12-24T07:00:00Z");

    @Mock private SessionEngine engine;
    @Mock private WakeRuns wakes;
    @Mock private EngineNews news;

    private SessionEngineAdapter adapter;

    @BeforeEach
    void make() {
        adapter = new SessionEngineAdapter(engine, wakes, news);
    }

    @ParameterizedTest
    @CsvSource({"SAVED, SAVED", "CANCELLED, CANCELLED", "UNSAVED, GIVEN_UP", "GIVEN_UP, GIVEN_UP"})
    void aFiringComesToWhatTheEngineSaysOnceItSaysIt(Fired fired, FiringResult result) {
        CompletableFuture<Fired> settling = new CompletableFuture<>();
        when(wakes.fire(7, 3, DUE)).thenReturn(settling);

        CompletableFuture<FiringResult> firing = adapter.fire(7, 3, DUE);
        assertThat(firing).isNotDone();
        verify(news).changed(3);

        settling.complete(fired);

        assertThat(firing).isCompletedWithValue(result);
        // Told when it fired, and again once it is settled.
        verify(news, times(2)).changed(3);
        if (fired == Fired.GIVEN_UP) {
            verify(news).wakeFailed(3, 7, "Your alarm could not be played.");
        } else {
            verify(news, never()).wakeFailed(3, 7, "Your alarm could not be played.");
        }
    }

    @Test
    void aWakeIsStoppedThroughItsFiringsAndTheScreensTold() {
        CompletableFuture<StopOutcome> stopped = CompletableFuture.completedFuture(StopOutcome.STOPPING);
        when(wakes.stop(3, 7)).thenReturn(stopped);

        assertThat(adapter.stopWake(3, 7)).isSameAs(stopped);
        verify(news).changed(3);
    }

    @Test
    void aSleepIsAskedForAsOrdered() {
        SleepPlan plan = new SleepPlan(3, List.of("lounge"), "radio", List.of(HueGroup.parse("zones/up")), 20,
            "linear");
        when(engine.startSleep(plan)).thenReturn(Optional.of(new SessionId(SessionKind.SLEEP, 3, 1)));

        adapter.startSleep(new SleepOrder(3, List.of("lounge"), "radio", List.of("zones/up"), 20, "linear"));

        verify(engine).startSleep(plan);
    }

    @Test
    void aSleepTheEngineRefusesIsAConflict() {
        SleepPlan plan = new SleepPlan(3, List.of(), null, List.of(), 20, "linear");
        when(engine.startSleep(plan)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> adapter.startSleep(new SleepOrder(3, List.of(), null, List.of(), 20, "linear")))
            .isInstanceOf(ConflictException.class).hasMessage("A sleep is already running.");
    }

    @Test
    void stoppingASleepAndKnowingWhetherItIsLoadedAreTheEngines() {
        CompletableFuture<StopOutcome> stopped = new CompletableFuture<>();
        when(engine.stopSleep(3)).thenReturn(stopped);
        when(engine.loaded()).thenReturn(true);

        assertThat(adapter.stopSleep(3)).isSameAs(stopped);
        verify(news).changed(3);
        assertThat(adapter.loaded()).isTrue();
    }

    @Test
    void theSessionsAreTheFiringsStillBeingReadThenWhatTheEngineShows() {
        when(wakes.waking(3)).thenReturn(List.of(new WakeRuns.Waking(9, DUE)));
        SessionView sleep = new SessionView(new SessionId(SessionKind.SLEEP, 3, 100), 3, 12, DUE, DUE.plusSeconds(60),
            0);
        SessionView wake = new SessionView(new SessionId(SessionKind.WAKE, 7, 200), 3, null, null, null, 0);
        when(engine.shown(3)).thenReturn(List.of(new Shown(sleep, Shown.Progress.STOPPING, null),
            new Shown(wake, Shown.Progress.ENDED, 40)));

        assertThat(adapter.sessions(3)).containsExactly(
            new EngineSession(9L, DUE, SessionPhase.STARTING, null, null, null, null),
            new EngineSession(null, Instant.ofEpochSecond(100), SessionPhase.STOPPING, 12, null, DUE,
                DUE.plusSeconds(60)),
            new EngineSession(7L, Instant.ofEpochSecond(200), SessionPhase.ENDED, null, 40, null, null));
    }

    @Test
    void itResumesTheEngineAndShutsDownTheFiringsBeforeIt() {
        adapter.resume();
        verify(engine).resume();
        verifyNoInteractions(wakes);

        adapter.shutdown();

        InOrder order = inOrder(wakes, engine);
        order.verify(wakes).close();
        order.verify(engine).shutdown();
    }

    @Test
    void anEngineThatHasNotReadWhatWasSavedIsNotLoaded() {
        when(engine.loaded()).thenReturn(false);

        assertThat(adapter.loaded()).isFalse();
    }

    @Test
    void whatAStopGaveUpOnIsTheEnginesToSay() {
        when(engine.unstopped(3)).thenReturn(java.util.List.of("sonos:lounge"));

        assertThat(adapter.unstopped(3)).containsExactly("sonos:lounge");
    }
}
