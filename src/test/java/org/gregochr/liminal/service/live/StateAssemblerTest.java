package org.gregochr.liminal.service.live;

import org.gregochr.liminal.service.settings.CatalogueService;
import org.gregochr.liminal.service.push.NotificationService;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.service.engine.SessionPhase;
import org.gregochr.liminal.service.settings.SettingsView;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class StateAssemblerTest extends StateAssemblerFixture {

    @Test
    void buildsTheWholePictureWithOnlyTheNewestSessionOfEachKindAndAlarm() {
        engine.sessions.put(1L, List.of(session(9L, EARLY, SessionPhase.ENDED, 1),
            session(null, LATE, SessionPhase.RUNNING, 2), session(null, EARLY, SessionPhase.ENDED, 3),
            session(9L, LATE, SessionPhase.STARTING, 4), session(5L, EARLY, SessionPhase.STOPPING, 5)));
        when(alarms.findByUserId(1L)).thenReturn(List.of(Alarm.builder().id(9L).build(),
            Alarm.builder().id(5L).build()));
        when(schedule.snoozedUntil(5)).thenReturn(Optional.of(LATE));
        when(schedule.snoozedUntil(9)).thenReturn(Optional.empty());
        when(alarms.findByUserIdAndEnabledTrue(1L)).thenReturn(List.of(Alarm.builder().id(9L).build()));
        SettingsView view = new SettingsView(true, List.of(), null, null, 35, "linear", false, List.of());
        when(settings.get(1)).thenReturn(view);
        List<LiveState.Banner> said = List.of(new LiveState.Banner(BannerKind.NO_ALERTS, null));
        when(banners.of(1, view, true)).thenReturn(said);

        LiveState state = assembler.build(1);

        assertThat(state.sleep()).isEqualTo(new LiveState.Sleep(SessionPhase.RUNNING, 2, null, LATE, null));
        assertThat(state.wakes()).containsExactly(
            new LiveState.Wake(5, SessionPhase.STOPPING, 5, 40, EARLY, null),
            new LiveState.Wake(9, SessionPhase.STARTING, 4, 40, LATE, null));
        assertThat(state.snoozes()).containsExactly(new LiveState.Snooze(5, LATE));
        assertThat(state.banners()).isEqualTo(said);
    }

    @Test
    void aSnoozeThatHasRungIsNotShownThoughTheScheduleStillHoldsIt() {
        snoozed(1, 5);
        snoozed(2, 6);
        engine.sessions.put(1L, List.of(session(5L, LATE, SessionPhase.STARTING, 4),
            session(null, LATE, SessionPhase.RUNNING, 4)));
        // Another alarm's wake, and this one's from before it was snoozed.
        engine.sessions.put(2L, List.of(session(9L, LATE, SessionPhase.RUNNING, 4),
            session(6L, EARLY, SessionPhase.ENDED, 4)));

        assertThat(assembler.build(1).snoozes()).isEmpty();
        assertThat(assembler.build(2).snoozes()).containsExactly(new LiveState.Snooze(6, LATE));
    }

    @Test
    void aStopThatGaveUpIsShownThoughTheDatabaseIsDownAndGoesAsSoonAsItIsNoLongerSo() {
        Banners real = new Banners(mock(Followers.class), mock(CatalogueService.class),
            mock(NotificationService.class));
        StateAssembler down = new StateAssembler(engine, alarms, schedule, settings, real, Runnable::run);
        engine.unstopped.put(1L, List.of("sonos:atrium"));
        when(alarms.findByUserIdAndEnabledTrue(1L)).thenReturn(List.of(alarm(9))).thenThrow(down());
        when(settings.get(1)).thenReturn(new SettingsView(false, List.of(), null, null, 35, "linear", false,
            List.of()));
        down.build(1);
        LiveState.Banner setUp = new LiveState.Banner(BannerKind.NOT_SET_UP, null);
        LiveState.Banner alerts = new LiveState.Banner(BannerKind.NO_ALERTS, null);

        LiveState failing = down.build(1);

        assertThat(failing.banners()).containsExactly(
            new LiveState.Banner(BannerKind.STOP_FAILED, "the atrium speaker"), setUp, alerts);
        engine.unstopped.clear();
        assertThat(down.build(1).banners()).containsExactly(setUp, alerts);
    }

    @Test
    void withNoAlarmOnTheSetUpIsNotAskedAfter() {
        when(alarms.findByUserId(1L)).thenReturn(List.of());
        when(alarms.findByUserIdAndEnabledTrue(1L)).thenReturn(List.of());
        SettingsView view = new SettingsView(true, List.of(), null, null, 35, "linear", false, List.of());
        when(settings.get(1)).thenReturn(view);
        List<LiveState.Banner> said = List.of(new LiveState.Banner(BannerKind.SONOS_UNREACHABLE, null));
        when(banners.of(1, view, false)).thenReturn(said);

        assertThat(assembler.build(1).banners()).isEqualTo(said);
    }

    @Test
    void alarmsThatCannotBeReadDoNotKeepFreshBannersFromBeingSent() {
        when(alarms.findByUserId(1L)).thenThrow(down());
        when(alarms.findByUserIdAndEnabledTrue(1L)).thenReturn(List.of(alarm(9)));
        SettingsView view = new SettingsView(true, List.of(), null, null, 35, "linear", false, List.of());
        when(settings.get(1)).thenReturn(view);
        List<LiveState.Banner> said = List.of(new LiveState.Banner(BannerKind.NO_ALERTS, null));
        when(banners.of(1, view, true)).thenReturn(said);

        assertThat(assembler.build(1).banners()).isEqualTo(said);
    }
}
