package org.gregochr.liminal.service.engine;

import org.gregochr.liminal.homecontrol.FollowedState;
import org.gregochr.liminal.homecontrol.HomeControlHue;
import org.gregochr.liminal.homecontrol.HomeControlSonos;
import org.gregochr.liminal.properties.SchedulingProperties;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.SavedSessionRepository;
import org.gregochr.liminal.service.ServiceName;
import org.gregochr.liminal.service.live.Followers;
import org.gregochr.liminal.service.push.NotificationService;
import org.gregochr.liminal.service.settings.SettingsService;
import org.gregochr.liminal.session.Alerts;
import org.gregochr.liminal.session.JpaSessionStore;
import org.gregochr.liminal.session.ServiceKind;
import org.gregochr.liminal.session.SessionEngine;
import org.gregochr.liminal.session.SessionPorts;
import org.gregochr.liminal.session.SessionStore;
import org.gregochr.liminal.session.WakePlans;
import org.gregochr.liminal.session.WakeRuns;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class EngineWiringTest {

    @Mock private HomeControlSonos sonos;
    @Mock private HomeControlHue hue;
    @Mock private Followers followers;
    @Mock private NotificationService notifications;
    @Mock private AlarmRepository alarms;
    @Mock private SettingsService settings;
    @Mock private EngineNews news;

    private final EngineWiring config = new EngineWiring();

    @Test
    void theEngineRunsOnTheAppsClockAndHearsEachServicesOwnFollower() {
        Instant now = Instant.parse("2026-12-24T07:00:00Z");
        Clock clock = Clock.fixed(now, ZoneOffset.UTC);
        FollowedState sonosHeard = new FollowedState("a", Map.of());
        FollowedState hueHeard = new FollowedState("b", Map.of());
        when(followers.view(ServiceName.SONOS)).thenReturn(sonosHeard);
        when(followers.view(ServiceName.HUE)).thenReturn(hueHeard);

        SessionPorts ports = config.sessionPorts(sonos, hue, followers, clock);

        assertThat(ports.clock()).isSameAs(clock);
        assertThat(ports.followed().apply(ServiceKind.SONOS)).isSameAs(sonosHeard);
        assertThat(ports.followed().apply(ServiceKind.HUE)).isSameAs(hueHeard);
    }

    @Test
    void theEnginesAlertsArePushed() {
        Alerts alerts = config.alerts(notifications);

        alerts.alert(3, "Title", "Body");

        verify(notifications).alert(3, "Title", "Body");
    }

    @Test
    void theWakePlansAreReadFromTheStoredAlarms() {
        when(alarms.findById(7L)).thenReturn(Optional.empty());

        WakePlans plans = config.wakePlans(alarms, settings, notifications, news);

        assertThat(plans.wake(7, Instant.parse("2026-12-24T07:00:00Z"))).isEmpty();
    }

    @Test
    void makesTheStoreTheEngineItsWakesAndTheAppsViewOfThem() {
        Clock clock = Clock.fixed(Instant.parse("2026-12-24T07:00:00Z"), ZoneOffset.UTC);
        SessionPorts ports = config.sessionPorts(sonos, hue, followers, clock);
        Alerts alerts = config.alerts(notifications);
        SchedulingProperties scheduling = new SchedulingProperties();

        SessionStore store = config.sessionStore(mock(SavedSessionRepository.class), alarms,
            mock(PlatformTransactionManager.class), scheduling);
        SessionEngine engine = config.sessionEngine(ports, alerts, news, store);
        WakeRuns wakes = config.wakeRuns(engine, ports, alerts, store,
            config.wakePlans(alarms, settings, notifications, news));

        assertThat(store).isInstanceOf(JpaSessionStore.class);
        assertThat(engine.loaded()).isFalse();
        assertThat(wakes.waking(3)).isEmpty();
        assertThat(config.engine(engine, wakes, news).sessions(3)).isEmpty();
    }
}
