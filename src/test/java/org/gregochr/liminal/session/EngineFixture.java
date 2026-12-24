package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.HomeControlHue;
import org.gregochr.liminal.homecontrol.HomeControlSonos;
import org.gregochr.liminal.homecontrol.HueGroup;
import org.gregochr.liminal.homecontrol.MutableClock;
import org.gregochr.liminal.model.WakeRun;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;

/** An engine over the two fake services, on virtual time, with everything it says written down. */
abstract class EngineFixture {

    static final long USER = 3;

    static final long ALARM = 7;

    static final Instant NOW = MutableClock.START;

    static final long EPOCH_SECOND = NOW.getEpochSecond();

    static final String LOUNGE = "rooms/lounge";

    static final String BED = "rooms/bed1";

    static final String LAMPS = "rooms/lamps";

    static final String SLEEP_KEY = "sleep-3-" + EPOCH_SECOND;

    static final String DUSK_KEY = "dusk-3-" + EPOCH_SECOND;

    static final String WAKE_KEY = "wake-7-" + EPOCH_SECOND;

    final Sim sim = new Sim();

    FakeSonos sonos;

    FakeHue hue;

    final List<String> alerts = new ArrayList<>();

    /** What each alert said, after whose it was. */
    final List<String> bodies = new ArrayList<>();

    final List<String> news = new ArrayList<>();

    final List<SessionView> progress = new ArrayList<>();

    final List<WakeRun.Phase> phases = new ArrayList<>();

    final Map<Long, SleepPlan> sleeps = new LinkedHashMap<>();

    final Map<Long, WakePlan> wakes = new LinkedHashMap<>();

    SessionPorts ports;

    SessionEngine engine;

    @BeforeEach
    void startEngine() throws IOException {
        sonos = new FakeSonos(sim, "lounge", "bed1", "study");
        hue = new FakeHue(sim, LAMPS, "zones/hall");
        ports = new SessionPorts(new HomeControlSonos(sonos.http.url()), new HomeControlHue(hue.http.url()),
            service -> service == ServiceKind.SONOS ? sonos.followed() : hue.followed(), sim.clock, sim, sim);
        engine = engine();
    }

    /** A new engine over the same services, as after a restart of liminal. */
    SessionEngine engine() {
        return new SessionEngine(ports, (userId, title, body) -> {
            alerts.add(title);
            bodies.add(userId + " " + body);
        }, new SessionObserver() {
            @Override
            public void started(SessionView view) {
                news.add("started " + view.id().kind());
            }

            @Override
            public void progress(SessionView view) {
                progress.add(view);
            }

            @Override
            public void failed(SessionView view, String reason) {
                news.add("failed " + reason);
            }

            @Override
            public void ended(SessionView view) {
                news.add("ended " + view.id().kind());
            }
        }, new SessionPlans() {
            @Override
            public Optional<SleepPlan> sleep(long userId) {
                return Optional.ofNullable(sleeps.get(userId));
            }

            @Override
            public Optional<WakePlan> wake(long alarmId, Instant firedAt) {
                return Optional.ofNullable(wakes.get(alarmId));
            }
        });
    }

    @AfterEach
    void stopServices() {
        engine.shutdown();
        sim.run(Duration.ofHours(24));
        sonos.close();
        hue.close();
        assertThat(sim.failures()).isEmpty();
    }

    static SleepPlan sleep(List<String> rooms, List<String> groups) {
        return new SleepPlan(USER, rooms, "radio_one", groups.stream().map(HueGroup::parse).toList(), 30,
            "logarithmic");
    }

    static SleepPlan sleep() {
        return sleep(List.of("lounge", "bed1"), List.of(LAMPS));
    }

    static WakePlan wake(List<String> rooms, List<String> groups, int start, int target, int minutes) {
        return new WakePlan(USER, ALARM, NOW, rooms, "radio_one", groups.stream().map(HueGroup::parse).toList(),
            new WakePlan.Levels(start, target, minutes));
    }

    static WakePlan wake() {
        return wake(List.of("lounge", "bed1"), List.of(LAMPS), 10, 40, 20);
    }

    void startWake(WakePlan plan) {
        wakes.put(plan.alarmId(), plan);
        engine.startWake(plan, NOW.plus(Duration.ofMinutes(10)), phases::add);
    }

    void startSleep(SleepPlan plan) {
        sleeps.put(plan.userId(), plan);
        engine.startSleep(plan);
    }

    void seconds(long seconds) {
        sim.run(Duration.ofSeconds(seconds));
    }

    void minutes(long minutes) {
        sim.run(Duration.ofMinutes(minutes));
    }

    /** What has been applied to the speakers that starts like this. */
    List<String> applied(String start) {
        return sonos.done.stream().filter(entry -> entry.startsWith(start)).toList();
    }
}
