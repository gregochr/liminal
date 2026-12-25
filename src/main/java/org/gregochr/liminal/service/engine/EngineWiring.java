package org.gregochr.liminal.service.engine;

import org.gregochr.liminal.homecontrol.HomeControlHue;
import org.gregochr.liminal.homecontrol.HomeControlSonos;
import org.gregochr.liminal.homecontrol.Pause;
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
import org.gregochr.liminal.session.Spawner;
import org.gregochr.liminal.session.WakePlans;
import org.gregochr.liminal.session.WakeRuns;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.transaction.PlatformTransactionManager;

import java.time.Clock;

/**
 * Joins the session engine to the app. The screens' news is taken lazily: what sends it reads the engine's sessions.
 */
@Configuration
public class EngineWiring {

    /** What the engine reaches the world through: the app's clock, and real waiting and threads. */
    @Bean
    public SessionPorts sessionPorts(HomeControlSonos sonos, HomeControlHue hue, Followers followers, Clock clock) {
        return new SessionPorts(sonos, hue,
            service -> followers.view(service == ServiceKind.SONOS ? ServiceName.SONOS : ServiceName.HUE),
            clock, System::nanoTime, Pause.realTime(), Spawner.virtualThreads());
    }

    /** Where sessions are kept. */
    @Bean
    public SessionStore sessionStore(SavedSessionRepository sessions, AlarmRepository alarms,
            PlatformTransactionManager manager, SchedulingProperties scheduling) {
        return new JpaSessionStore(sessions, alarms, manager, scheduling.getTimezone());
    }

    /** What tells the user. */
    @Bean
    public Alerts alerts(NotificationService notifications) {
        return notifications::alert;
    }

    /** The engine. It is shut down in order by the app's start-up and not by the context. */
    @Bean(destroyMethod = "")
    public SessionEngine sessionEngine(SessionPorts ports, Alerts alerts, @Lazy EngineNews news, SessionStore store) {
        return new SessionEngine(ports, alerts, new EngineScreens(news), store);
    }

    /** A wake's settings, from the alarm and its owner's saved choices. */
    @Bean
    public StoredWakePlans wakePlans(AlarmRepository alarms, SettingsService settings,
            NotificationService notifications, @Lazy EngineNews news) {
        return new StoredWakePlans(alarms, settings, notifications, news);
    }

    /** A wake from its firing. */
    @Bean(destroyMethod = "")
    public WakeRuns wakeRuns(SessionEngine engine, SessionPorts ports, Alerts alerts, SessionStore store,
            WakePlans plans) {
        return new WakeRuns(engine, ports, alerts, store, plans);
    }

    /** The app's view of the engine. */
    @Bean
    public SessionEngineAdapter engine(SessionEngine sessionEngine, WakeRuns wakeRuns, @Lazy EngineNews news) {
        return new SessionEngineAdapter(sessionEngine, wakeRuns, news);
    }
}
