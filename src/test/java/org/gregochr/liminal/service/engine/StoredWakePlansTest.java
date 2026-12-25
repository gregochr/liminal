package org.gregochr.liminal.service.engine;

import org.gregochr.liminal.homecontrol.HueGroup;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.service.push.NotificationService;
import org.gregochr.liminal.service.settings.SettingsService;
import org.gregochr.liminal.service.settings.SettingsView;
import org.gregochr.liminal.session.WakePlan;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class StoredWakePlansTest {

    private static final Instant DUE = Instant.parse("2026-12-24T07:00:00Z");
    private static final String NO_MUSIC =
        "There is no music for your alarm: choose a room and a wake-up favourite in Settings.";

    @Mock private AlarmRepository alarms;
    @Mock private SettingsService settings;
    @Mock private NotificationService notifications;
    @Mock private EngineNews news;
    @InjectMocks private StoredWakePlans plans;

    private void alarm() {
        when(alarms.findById(7L)).thenReturn(Optional.of(Alarm.builder().id(7L)
            .user(User.builder().id(3L).build()).startVolume(10).targetVolume(40).rampDurationMinutes(20).build()));
    }

    private void chosen(boolean sonos, List<String> rooms, boolean favourite, boolean hue) {
        when(settings.get(3)).thenReturn(new SettingsView(sonos,
            rooms.stream().map(key -> new SettingsView.Room(key, key)).toList(),
            favourite ? new SettingsView.Favourite("radio", "Radio") : null, null, 30, "linear", hue,
            List.of(new SettingsView.Group("rooms/lamps", "Lamps"))));
    }

    @Test
    void theAlarmsLevelsAndTheOwnersChoicesMakeThePlan() {
        alarm();
        chosen(true, List.of("lounge", "bed"), true, true);

        assertThat(plans.wake(7, DUE)).contains(new WakePlan(3, 7, DUE, List.of("lounge", "bed"), "radio",
            List.of(HueGroup.parse("rooms/lamps")), new WakePlan.Levels(10, 40, 20)));
        verifyNoInteractions(notifications, news);
    }

    @Test
    void whatIsSwitchedOffIsLeftOutQuietly() {
        alarm();
        chosen(false, List.of("lounge"), true, true);

        assertThat(plans.wake(7, DUE)).contains(new WakePlan(3, 7, DUE, List.of(), null,
            List.of(HueGroup.parse("rooms/lamps")), new WakePlan.Levels(10, 40, 20)));
        verifyNoInteractions(notifications, news);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void sonosOnWithoutARoomOrAFavouriteStillRaisesTheLightsAndSaysThereIsNoMusic(boolean noRoom) {
        alarm();
        chosen(true, noRoom ? List.of() : List.of("lounge"), noRoom, true);

        assertThat(plans.wake(7, DUE)).hasValueSatisfying(plan -> {
            assertThat(plan.rooms()).isEmpty();
            assertThat(plan.hueGroups()).hasSize(1);
        });
        verify(notifications).alert(3, "No wake-up music", NO_MUSIC);
        verify(news).wakeFailed(3, 7, NO_MUSIC);
    }

    @Test
    void nothingToPlayAndNothingToLightIsNoPlanAndOnlyTheEngineSaysSo() {
        alarm();
        chosen(true, List.of(), true, false);

        assertThat(plans.wake(7, DUE)).isEmpty();
        verifyNoInteractions(notifications, news);
    }

    @Test
    void anAlarmThatIsGoneHasNoPlan() {
        when(alarms.findById(7L)).thenReturn(Optional.empty());

        assertThat(plans.wake(7, DUE)).isEmpty();
    }

    @Test
    void musicAloneOrLightsAloneIsAPlan() {
        alarm();
        chosen(true, List.of("lounge"), true, false);
        assertThat(plans.wake(7, DUE)).contains(new WakePlan(3, 7, DUE, List.of("lounge"), "radio", List.of(),
            new WakePlan.Levels(10, 40, 20)));

        chosen(false, List.of(), false, true);
        assertThat(plans.wake(7, DUE)).contains(new WakePlan(3, 7, DUE, List.of(), null,
            List.of(HueGroup.parse("rooms/lamps")), new WakePlan.Levels(10, 40, 20)));
    }
}
