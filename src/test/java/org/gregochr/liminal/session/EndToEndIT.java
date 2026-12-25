package org.gregochr.liminal.session;

import com.fasterxml.jackson.databind.JsonNode;
import org.gregochr.liminal.LiminalApplication;
import org.gregochr.liminal.homecontrol.HomeControlHue;
import org.gregochr.liminal.homecontrol.HomeControlSonos;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.model.AlarmType;
import org.gregochr.liminal.model.Choice;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.alarm.AlarmSchedule;
import org.gregochr.liminal.service.alarm.AlarmService;
import org.gregochr.liminal.service.engine.Engine;
import org.gregochr.liminal.service.engine.EngineNews;
import org.gregochr.liminal.service.engine.EngineSession;
import org.gregochr.liminal.service.engine.SessionPhase;
import org.gregochr.liminal.service.live.LiveEvents;
import org.gregochr.liminal.service.push.NotificationService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mockito;
import org.quartz.JobKey;
import org.quartz.Scheduler;
import org.quartz.SchedulerException;
import org.quartz.TriggerKey;
import org.quartz.impl.matchers.GroupMatcher;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.support.GenericApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Clock;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;

/**
 * The whole app with the real engine and a real Quartz job store, over HTTP, against the two strict fake services.
 * The engine runs on virtual time, which the app's clock is; only Quartz and the web server are on real threads.
 */
@Timeout(value = 3, unit = TimeUnit.MINUTES)
class EndToEndIT {

    private static final long SECONDS = 20;

    private final Sim sim = new Sim();
    private final BlockingQueue<String> spawned = new LinkedBlockingQueue<>();
    private final HttpClient http = HttpClient.newHttpClient();
    private final String database = "e" + UUID.randomUUID().toString().replace("-", "");
    private final List<EventStream> streams = new ArrayList<>();
    private volatile boolean databaseDown;
    private FakeSonos sonos;
    private FakeHue hue;
    private SessionPorts ports;
    private ConfigurableApplicationContext app;
    private String token;

    @BeforeEach
    void startServices() throws IOException {
        sim.clock.advance(Duration.between(sim.clock.instant(), Instant.now()));
        Instant began = sim.clock.instant();
        sonos = new FakeSonos(sim, "lounge", "bed1", "study");
        hue = new FakeHue(sim, "rooms/lamps", "zones/hall");
        ports = new SessionPorts(new HomeControlSonos(sonos.http.url()), new HomeControlHue(hue.http.url()),
            service -> service == ServiceKind.SONOS ? sonos.followed() : hue.followed(), sim.clock,
            () -> Duration.between(began, sim.clock.instant()).toNanos(), sim, (name, work) -> {
                sim.spawn(name, work);
                spawned.add(name);
            });
        app = start();
        token = register();
    }

    @AfterEach
    void stopEverything() throws IOException {
        databaseDown = false;
        for (EventStream stream : streams) {
            stream.close();
        }
        app.close();
        sim.run(Duration.ofHours(24));
        sonos.close();
        hue.close();
        assertThat(sim.failures()).isEmpty();
    }

    // --- the app

    private ConfigurableApplicationContext start() {
        return new SpringApplicationBuilder(LiminalApplication.class)
            .profiles("test")
            .initializers(this::standIn)
            .run("--server.port=0", "--liminal.timezone=UTC", "--spring.jpa.hibernate.ddl-auto=update",
                "--spring.datasource.url=jdbc:h2:mem:" + database + ";DB_CLOSE_DELAY=-1",
                "--spring.quartz.scheduler-name=" + database,
                "--home-control.sonos-url=" + sonos.http.url(), "--home-control.hue-url=" + hue.http.url());
    }

    private void standIn(ConfigurableApplicationContext context) {
        GenericApplicationContext beans = (GenericApplicationContext) context;
        beans.registerBean("virtualClock", Clock.class, () -> sim.clock, bean -> bean.setPrimary(true));
        beans.registerBean("virtualPorts", SessionPorts.class, () -> ports, bean -> bean.setPrimary(true));
        beans.registerBean("breakableDatabase", BeanPostProcessor.class, this::breakable);
        beans.registerBean("spiedPushes", SpyPushes.class, SpyPushes::new);
        beans.registerBean("realTimeStreams", BeanPostProcessor.class, EndToEndIT::timedForReal);
    }

    /**
     * Has the event streams time their sends by the real clock. A browser that takes twenty seconds over one is given
     * up, and these sends are real ones: by the virtual clock, which leaps minutes at a time, one that is merely on
     * its way looks stuck and the test's stream is dropped.
     */
    private static BeanPostProcessor timedForReal() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessBeforeInitialization(Object bean, String name) {
                if (bean instanceof LiveEvents) {
                    ReflectionTestUtils.setField(bean, "clock", Clock.systemUTC());
                }
                return bean;
            }
        };
    }

    /** Wraps the notification service in a spy, so that what is pushed can be asked for. */
    private static final class SpyPushes implements BeanPostProcessor {
        @Override
        public Object postProcessAfterInitialization(Object bean, String name) {
            return bean instanceof NotificationService ? Mockito.spy(bean) : bean;
        }
    }

    /** A data source that gives no connection while the database is said to be down. */
    private BeanPostProcessor breakable() {
        return new BeanPostProcessor() {
            @Override
            public Object postProcessAfterInitialization(Object bean, String name) {
                if (!(bean instanceof DataSource source)) {
                    return bean;
                }
                return Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] {DataSource.class},
                    (proxy, method, arguments) -> {
                        if (databaseDown && "getConnection".equals(method.getName())) {
                            throw new SQLException("The database is down");
                        }
                        try {
                            return method.invoke(source, arguments);
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                    });
            }
        };
    }

    private void restart() {
        app.close();
        sim.run(Duration.ofSeconds(5));
        spawned.clear();
        app = start();
    }

    private <T> T bean(Class<T> type) {
        return app.getBean(type);
    }

    // --- HTTP

    private HttpRequest.Builder request(String path) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port() + path))
            .header("Content-Type", "application/json");
        if (token != null) {
            builder.header("Authorization", "Bearer " + token);
        }
        return builder;
    }

    private int port() {
        return app.getEnvironment().getRequiredProperty("local.server.port", Integer.class);
    }

    private CompletableFuture<HttpResponse<String>> send(String method, String path) {
        return http.sendAsync(request(path).method(method, HttpRequest.BodyPublishers.noBody()).build(),
            HttpResponse.BodyHandlers.ofString());
    }

    private JsonNode call(String method, String path, String body, int status) {
        try {
            HttpResponse<String> response = http.send(request(path).method(method, body == null
                    ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(response.body()).isEqualTo(status);
            return FakeApi.JSON.readTree(response.body());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            throw new AssertionError(e);
        }
    }

    private String register() {
        String name = "u" + UUID.randomUUID().toString().substring(0, 8);
        token = null;
        return call("POST", "/api/auth/register",
            "{\"username\":\"" + name + "\",\"displayName\":\"A\",\"password\":\"a-long-password\"}", 201)
            .get("token").asText();
    }

    private long userId() {
        return call("GET", "/api/users/me", null, 200).get("id").asLong();
    }

    /** Sends a stop of something running, lets the engine make its calls, and answers what was said. */
    private String stop(String path) throws Exception {
        spawned.clear();
        CompletableFuture<HttpResponse<String>> answer = send("POST", path);
        awaitSpawn(" stop ");
        seconds(20);
        HttpResponse<String> response = answer.get(SECONDS, TimeUnit.SECONDS);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return FakeApi.JSON.readTree(response.body()).get("outcome").asText();
    }

    /** The event stream, read as a browser would. */
    private final class EventStream implements AutoCloseable {

        private final BlockingQueue<String[]> events = new LinkedBlockingQueue<>();
        private final InputStream body;

        private EventStream() throws Exception {
            String ticket = call("POST", "/api/events/ticket", null, 200).get("ticket").asText();
            HttpResponse<InputStream> response = http.send(
                HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port() + "/api/events?ticket=" + ticket))
                    .build(), HttpResponse.BodyHandlers.ofInputStream());
            assertThat(response.statusCode()).isEqualTo(200);
            body = response.body();
            Thread.ofVirtual().start(this::read);
        }

        private void read() {
            try (BufferedReader lines = new BufferedReader(new InputStreamReader(body, StandardCharsets.UTF_8))) {
                String name = null;
                for (String line = lines.readLine(); line != null; line = lines.readLine()) {
                    if (line.startsWith("event:")) {
                        name = line.substring(6).trim();
                    } else if (line.startsWith("data:")) {
                        events.add(new String[] {name, line.substring(5)});
                    }
                }
            } catch (IOException e) {
                events.add(new String[] {"closed", "{}"});
            }
        }

        JsonNode await(String name, Predicate<JsonNode> wanted) throws Exception {
            while (true) {
                String[] event = events.poll(SECONDS, TimeUnit.SECONDS);
                assertThat(event).as("an event " + name).isNotNull();
                JsonNode data = FakeApi.JSON.readTree(event[1]);
                if (name.equals(event[0]) && wanted.test(data)) {
                    return data;
                }
            }
        }

        @Override
        public void close() throws IOException {
            body.close();
        }
    }

    private EventStream listen() throws Exception {
        EventStream stream = new EventStream();
        streams.add(stream);
        return stream;
    }

    // --- settings and alarms

    private void settings(long userId, String... rooms) {
        bean(TransactionTemplate.class).executeWithoutResult(status -> {
            PlaybackConfig config = bean(PlaybackConfigRepository.class).findByUserId(userId).orElseGet(() ->
                PlaybackConfig.builder().user(bean(UserRepository.class).getReferenceById(userId)).build());
            config.getSonosRooms().clear();
            config.getSonosRooms().addAll(List.of(rooms).stream().map(key -> new Choice(key, key)).toList());
            config.setWakeFavourite(new Choice("radio_one", "Radio One"));
            config.setSleepFavourite(new Choice("radio_one", "Radio One"));
            config.setSleepMinutes(30);
            config.setHueEnabled(true);
            config.getHueGroups().clear();
            config.getHueGroups().add(new Choice("rooms/lamps", "Lamps"));
            bean(PlaybackConfigRepository.class).save(config);
        });
    }

    private long signedUpWithRooms() {
        long userId = userId();
        settings(userId, "lounge", "bed1");
        return userId;
    }

    private static Alarm alarm(AlarmType type, LocalDateTime at) {
        return Alarm.builder().alarmType(type)
            .date(type == AlarmType.ONE_OFF ? at.toLocalDate() : null)
            .days(type == AlarmType.ONE_OFF ? null : List.of(DayOfWeek.values()))
            .wakeTime(at.toLocalTime()).startVolume(10).targetVolume(40).rampDurationMinutes(20).enabled(true)
            .build();
    }

    private LocalDateTime minute() {
        return LocalDateTime.ofInstant(sim.clock.instant(), ZoneOffset.UTC).truncatedTo(ChronoUnit.MINUTES);
    }

    /** A repeating alarm twelve hours off, which a test fires by hand. */
    private long daily() {
        return bean(AlarmService.class).create(userId(), alarm(AlarmType.RECURRING, minute().plusHours(12))).getId();
    }

    /** A one-off that is already due, so that Quartz fires it from its trigger at once. */
    private long dueOneOff(long userId) {
        Alarm wanted = alarm(AlarmType.ONE_OFF, minute().minusMinutes(1));
        wanted.setUser(bean(UserRepository.class).getReferenceById(userId));
        bean(TransactionTemplate.class).executeWithoutResult(status ->
            bean(AlarmSchedule.class).set(bean(AlarmRepository.class).save(wanted)));
        return wanted.getId();
    }

    private void trigger(long alarmId) throws SchedulerException {
        bean(Scheduler.class).triggerJob(JobKey.jobKey("alarm-" + alarmId, "alarms"));
    }

    // --- the engine

    private void awaitSpawn(String part) throws InterruptedException {
        String name = "";
        while (!name.contains(part)) {
            name = spawned.poll(SECONDS, TimeUnit.SECONDS);
            assertThat(name).as("a thread " + part).isNotNull();
        }
    }

    /** Waits for Quartz to have handed a firing to the engine. */
    private void awaitFiring() throws InterruptedException {
        awaitSpawn("fire ");
    }

    private void seconds(long seconds) {
        sim.run(Duration.ofSeconds(seconds));
    }

    private void ring(long alarmId) throws Exception {
        trigger(alarmId);
        awaitFiring();
        seconds(10);
    }

    private List<EngineSession> sessions() {
        return bean(Engine.class).sessions(userId());
    }

    private List<SessionPhase> phases() {
        return sessions().stream().map(EngineSession::phase).toList();
    }

    private boolean playing(String room) {
        return "PLAYING".equals(sonos.room(room).playback);
    }

    private long plays() {
        return sonos.sent.stream().filter(line -> line.contains("/favourites/")).count();
    }

    private void assertSilent() {
        assertThat(playing("lounge")).isFalse();
        assertThat(playing("bed1")).isFalse();
        assertThat(sonos.ramps).isEmpty();
        assertThat(hue.ramps).isEmpty();
    }

    private void sql(String statement) {
        try (Connection connection = bean(DataSource.class).getConnection();
                PreparedStatement prepared = connection.prepareStatement(statement)) {
            prepared.executeUpdate();
        } catch (SQLException e) {
            throw new IllegalStateException(e);
        }
    }

    // --- the scenarios

    @Test
    void anAlarmFallsDuePlaysAndRaisesTheLightsAndStopSilencesIt() throws Exception {
        long userId = signedUpWithRooms();
        EventStream events = listen();
        long alarm = dueOneOff(userId);
        awaitFiring();
        seconds(30);

        assertThat(playing("lounge")).isTrue();
        assertThat(playing("bed1")).isTrue();
        assertThat(hue.ramps).containsKey("rooms/lamps");
        JsonNode state = events.await("state", data -> "RUNNING".equals(data.at("/wakes/0/phase").asText()));
        assertThat(state.at("/wakes/0/alarmId").asLong()).isEqualTo(alarm);
        assertThat(state.at("/wakes/0/targetVolume").asInt()).isEqualTo(40);

        assertThat(stop("/api/alarms/" + alarm + "/stop")).isEqualTo("STOPPING");

        assertSilent();
        events.await("state", data -> data.get("wakes").isEmpty());
    }

    @Test
    void aOneOffIsSwitchedOffOnceItHasRung() throws Exception {
        long userId = signedUpWithRooms();
        long alarm = dueOneOff(userId);
        awaitFiring();
        seconds(30);

        assertThat(bean(AlarmRepository.class).findById(alarm).orElseThrow().getEnabled()).isFalse();
        assertThat(playing("lounge")).isTrue();
    }

    @Test
    void aSnoozedAlarmRingsAgainAndStopSilencesIt() throws Exception {
        signedUpWithRooms();
        long alarm = daily();
        ring(alarm);

        spawned.clear();
        CompletableFuture<HttpResponse<String>> snoozed = send("POST", "/api/alarms/" + alarm + "/snooze");
        assertThat(snoozed.get(SECONDS, TimeUnit.SECONDS).statusCode()).isEqualTo(200);
        seconds(20);
        assertSilent();

        // The snooze falls due: its trigger is brought forward to a time of its own.
        rescheduleSnooze(alarm, Instant.now().minusSeconds(30));
        awaitFiring();
        seconds(30);
        assertThat(playing("lounge")).isTrue();

        assertThat(stop("/api/alarms/" + alarm + "/stop")).isEqualTo("STOPPING");
        assertSilent();
    }

    private void rescheduleSnooze(long alarmId, Instant at) throws SchedulerException {
        Scheduler quartz = bean(Scheduler.class);
        TriggerKey key = quartz.getTriggerKeys(GroupMatcher.anyTriggerGroup()).stream()
            .filter(found -> found.getName().equals("snooze-" + alarmId)).findFirst().orElseThrow();
        quartz.rescheduleJob(key, quartz.getTrigger(key).getTriggerBuilder().startAt(Date.from(at)).build());
    }

    /** Where a session had got to when liminal was restarted. */
    private enum Phase {
        STARTING, RUNNING, STOPPING, ENDED
    }

    @ParameterizedTest
    @EnumSource(Phase.class)
    void aWakeSurvivesARestartAtEachPhase(Phase phase) throws Exception {
        signedUpWithRooms();
        long alarm = daily();
        if (phase == Phase.STARTING) {
            online(false, "lounge", "bed1");
        }
        ring(alarm);
        if (phase == Phase.STOPPING) {
            stopWhileTheRoomsCannotBeReached("/api/alarms/" + alarm + "/stop");
        } else if (phase == Phase.ENDED) {
            sim.run(Duration.ofMinutes(31));
        }
        assertThat(phases()).containsExactly(SessionPhase.valueOf(phase.name()));
        long played = plays();

        restart();

        assertThat(phases()).containsExactly(SessionPhase.valueOf(phase.name()));
        online(true, "lounge", "bed1");
        seconds(30);
        if (phase == Phase.STARTING) {
            assertThat(playing("lounge")).isTrue();
        } else {
            assertThat(plays()).isEqualTo(played);
        }
        if (phase != Phase.STOPPING) {
            assertThat(playing("lounge")).isTrue();
            assertThat(stop("/api/alarms/" + alarm + "/stop")).isEqualTo("STOPPING");
        }
        assertSilent();
    }

    private void online(boolean online, String... rooms) {
        for (String room : rooms) {
            sonos.room(room).online = online;
        }
    }

    /** Stops while the speakers have gone, so that the stop cannot land yet. */
    private void stopWhileTheRoomsCannotBeReached(String path) throws Exception {
        online(false, "lounge", "bed1");
        stop(path);
    }

    @ParameterizedTest
    @EnumSource(Phase.class)
    void aSleepSurvivesARestartAtEachPhase(Phase phase) throws Exception {
        signedUpWithRooms();
        if (phase == Phase.STARTING) {
            // A sleep's failed play is not tried again, so its play is held on the wire instead.
            sonos.slow("/favourites/radio_one", 60);
        }
        spawned.clear();
        call202("/api/sleep/start");
        seconds(5);
        if (phase == Phase.STOPPING) {
            stopWhileTheRoomsCannotBeReached("/api/sleep/stop");
        } else if (phase == Phase.ENDED) {
            sim.run(Duration.ofMinutes(45));
        }
        assertThat(phases()).containsExactly(SessionPhase.valueOf(phase.name()));
        if (phase == Phase.STARTING) {
            // sonos-service restarts too and forgets the play it held. The play sent again is held in its turn, so
            // that it cannot land before the screens are read.
            sonos.restart();
            sonos.slow("/favourites/radio_one", 60);
        }

        restart();

        assertThat(phases()).containsExactly(SessionPhase.valueOf(phase.name()));
        online(true, "lounge", "bed1");
        sim.run(Duration.ofSeconds(90));
        if (phase == Phase.STARTING || phase == Phase.RUNNING) {
            assertThat(playing("lounge")).isTrue();
            assertThat(stop("/api/sleep/stop")).isEqualTo("STOPPING");
        }
        assertSilent();
    }

    private void call202(String path) throws Exception {
        assertThat(send("POST", path).get(SECONDS, TimeUnit.SECONDS).statusCode()).isEqualTo(202);
    }

    @Test
    void homeControlDownWhenTheAlarmFallsDueIsPushedAndToldToTheScreens() throws Exception {
        long userId = signedUpWithRooms();
        NotificationService pushes = bean(NotificationService.class);
        EventStream events = listen();
        long alarm = daily();
        sonos.down = true;
        hue.down = true;

        trigger(alarm);
        awaitFiring();
        sim.run(Duration.ofMinutes(11));

        verify(pushes, Mockito.timeout(SECONDS * 1000)).alert(userId, "Wake-up still trying",
            "There is no wake-up music yet. liminal is still trying.");
        verify(pushes, Mockito.timeout(SECONDS * 1000)).alert(userId, "Wake-up failed",
            "liminal could not play your wake-up music.");
        JsonNode failed = events.await("wake:failed", data -> true);
        assertThat(failed.get("alarmId").asLong()).isEqualTo(alarm);
        assertThat(failed.get("reason").asText()).isEqualTo("liminal could not play your wake-up music.");
    }

    @Test
    void stopStillWorksWhileTheDatabaseIsDownAndTheAlarmRings() throws Exception {
        signedUpWithRooms();
        long alarm = daily();
        ring(alarm);
        databaseDown = true;

        assertThat(stop("/api/alarms/" + alarm + "/stop")).isEqualTo("STOPPING");

        assertSilent();
    }

    @Test
    void twoAlarmsAtTheSameMinuteRingAsOneWakeAndOneStopSilencesIt() throws Exception {
        long userId = signedUpWithRooms();
        long first = dueOneOff(userId);
        awaitFiring();
        long second = dueOneOff(userId);
        awaitFiring();
        seconds(30);

        assertThat(playing("lounge")).isTrue();
        List<EngineSession> live = sessions().stream().filter(session -> session.phase().live()).toList();
        assertThat(live).hasSize(1);
        assertThat(live.getFirst().alarmId()).isIn(first, second);

        assertThat(stop("/api/alarms/" + live.getFirst().alarmId() + "/stop")).isEqualTo("STOPPING");
        assertSilent();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void stopAndDisableAgainstAFiringJustBeginningLeaveSilence(boolean disable) throws Exception {
        signedUpWithRooms();
        long alarm = daily();
        trigger(alarm);
        awaitFiring();
        assertThat(phases()).containsExactly(SessionPhase.STARTING);

        if (disable) {
            call("PATCH", "/api/alarms/" + alarm + "/enabled", "{\"enabled\":false}", 200);
        } else {
            assertThat(call("POST", "/api/alarms/" + alarm + "/stop", null, 200).get("outcome").asText())
                .isEqualTo("STOPPING");
        }
        seconds(60);

        assertThat(plays()).isZero();
        assertThat(sessions()).isEmpty();
        assertSilent();
    }

    @Test
    void aNewWakeOfAnAlarmWhoseOldOneIsStillStoppingIsNotPausedByIt() throws Exception {
        signedUpWithRooms();
        long alarm = daily();
        ring(alarm);
        // Snoozed while the speakers cannot be reached: the old wake's stop is still going when it rings again.
        online(false, "lounge", "bed1");
        call("POST", "/api/alarms/" + alarm + "/snooze", null, 200);
        seconds(10);
        assertThat(phases()).containsExactly(SessionPhase.STOPPING);

        spawned.clear();
        rescheduleSnooze(alarm, Instant.now().minusSeconds(30));
        awaitFiring();
        online(true, "lounge", "bed1");
        seconds(90);

        assertThat(playing("lounge")).isTrue();
        assertThat(sessions()).extracting(EngineSession::phase).contains(SessionPhase.RUNNING);
    }

    @Test
    void aWakeThatHasEndedWithItsMusicPlayingCanStillBeStopped() throws Exception {
        signedUpWithRooms();
        EventStream events = listen();
        long alarm = daily();
        ring(alarm);
        sim.run(Duration.ofMinutes(31));
        events.await("state", data -> "ENDED".equals(data.at("/wakes/0/phase").asText()));
        assertThat(playing("lounge")).isTrue();

        assertThat(stop("/api/alarms/" + alarm + "/stop")).isEqualTo("STOPPING");

        assertThat(playing("lounge")).isFalse();
        events.await("state", data -> data.get("wakes").isEmpty());
    }

    @Test
    void aCrashBetweenAFiringAndItsSaveFiresItAgain() throws Exception {
        signedUpWithRooms();
        long alarm = daily();
        sql("ALTER TABLE sessions ADD CONSTRAINT no_new CHECK (1 = 0) NOCHECK");
        ring(alarm);
        assertThat(playing("lounge")).isTrue();
        // The crash: the app goes without the wake ever having been saved, and somebody has since paused it.
        app.close();
        seconds(5);
        online(true, "lounge", "bed1");
        sonos.room("lounge").playback = "STOPPED";
        sonos.room("bed1").playback = "STOPPED";
        spawned.clear();

        app = start();
        awaitFiring();
        seconds(30);

        assertThat(playing("lounge")).isTrue();
    }

    @Test
    void aBrowserThatNeverReadsHoldsNothingUp() throws Exception {
        long userId = signedUpWithRooms();
        long alarm = daily();
        String ticket = call("POST", "/api/events/ticket", null, 200).get("ticket").asText();
        try (Socket deaf = new Socket()) {
            deaf.setReceiveBufferSize(1024);
            deaf.connect(new InetSocketAddress("127.0.0.1", port()));
            deaf.getOutputStream().write(("GET /api/events?ticket=" + ticket
                + " HTTP/1.1\r\nHost: 127.0.0.1\r\nAccept: text/event-stream\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII));
            deaf.getOutputStream().flush();
            // Its answer has started, so it is one of the browsers: from here it reads nothing more.
            assertThat(deaf.getInputStream().read()).isEqualTo('H');
            String much = "x".repeat(65_536);
            for (int i = 0; i < 500; i++) {
                bean(EngineNews.class).sleepFailed(userId, much);
            }

            EventStream events = listen();
            ring(alarm);

            assertThat(playing("lounge")).isTrue();
            events.await("state", data -> "RUNNING".equals(data.at("/wakes/0/phase").asText()));
            assertThat(stop("/api/alarms/" + alarm + "/stop")).isEqualTo("STOPPING");
            assertSilent();
        }
    }
}
