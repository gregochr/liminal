package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.HomeControlHue;
import org.gregochr.liminal.homecontrol.HomeControlSonos;
import org.gregochr.liminal.service.engine.Engine;
import org.gregochr.liminal.service.engine.EngineSession;
import org.gregochr.liminal.service.engine.SessionPhase;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The whole app with the real engine and a real Quartz job store, over HTTP, against the two strict fake services.
 * The engine runs on virtual time, which the app's clock is; only Quartz and the web server are on real threads.
 */
@Timeout(value = 3, unit = TimeUnit.MINUTES)
abstract class EndToEndBase {

    static final String LOUNGE = "lounge";
    static final String BED = "bed1";
    static final String LAMPS = "rooms/lamps";
    static final String STOPPING = "STOPPING";

    final Sim sim = new Sim();
    final BlockingQueue<String> spawned = new LinkedBlockingQueue<>();
    FakeSonos sonos;
    FakeHue hue;
    EndToEndApp app;
    EndToEndClient client;
    EndToEndHome home;

    @BeforeEach
    void startServices() throws IOException {
        sim.clock.advance(Duration.between(sim.clock.instant(), Instant.now()));
        Instant began = sim.clock.instant();
        sonos = new FakeSonos(sim, LOUNGE, BED, "study");
        hue = new FakeHue(sim, LAMPS, "zones/hall");
        SessionPorts ports = new SessionPorts(new HomeControlSonos(sonos.http.url()),
            new HomeControlHue(hue.http.url()),
            service -> service == ServiceKind.SONOS ? sonos.followed() : hue.followed(), sim.clock,
            () -> Duration.between(began, sim.clock.instant()).toNanos(), sim, (name, work) -> {
                sim.spawn(name, work);
                spawned.add(name);
            });
        app = new EndToEndApp(sim.clock, ports, sonos.http.url(), hue.http.url());
        client = new EndToEndClient(app);
        home = new EndToEndHome(app, client, sim.clock);
        app.start();
        client.register();
    }

    @AfterEach
    void stopEverything() throws IOException {
        app.databaseDown(false);
        client.closeStreams();
        app.close();
        sim.run(Duration.ofHours(24));
        sonos.close();
        hue.close();
        assertThat(sim.failures()).isEmpty();
    }

    void restart() {
        app.close();
        sim.run(Duration.ofSeconds(5));
        spawned.clear();
        app.start();
    }

    /** Sends a stop of something running, lets the engine make its calls, and answers what was said. */
    String stop(String path) throws IOException, InterruptedException, ExecutionException, TimeoutException {
        spawned.clear();
        CompletableFuture<HttpResponse<String>> answer = client.post(path);
        awaitSpawn(" stop ");
        seconds(20);
        HttpResponse<String> response = answer.get(EndToEndClient.SECONDS, TimeUnit.SECONDS);
        assertThat(response.statusCode()).as(response.body()).isEqualTo(200);
        return FakeApi.JSON.readTree(response.body()).get("outcome").asString();
    }

    static String alarmPath(long alarmId, String action) {
        return "/api/alarms/" + alarmId + "/" + action;
    }

    void awaitSpawn(String part) throws InterruptedException {
        String name = "";
        while (!name.contains(part)) {
            name = spawned.poll(EndToEndClient.SECONDS, TimeUnit.SECONDS);
            assertThat(name).as("a thread " + part).isNotNull();
        }
    }

    /** Waits for Quartz to have handed a firing to the engine. */
    void awaitFiring() throws InterruptedException {
        awaitSpawn("fire ");
    }

    void seconds(long seconds) {
        sim.run(Duration.ofSeconds(seconds));
    }

    void ring(long alarmId) throws Exception {
        home.trigger(alarmId);
        awaitFiring();
        seconds(10);
    }

    List<EngineSession> sessions() {
        return app.bean(Engine.class).sessions(client.userId());
    }

    List<SessionPhase> phases() {
        return sessions().stream().map(EngineSession::phase).toList();
    }

    boolean playing(String room) {
        return "PLAYING".equals(sonos.room(room).playback);
    }

    long plays() {
        return sonos.sent.stream().filter(line -> line.contains("/favourites/")).count();
    }

    void online(boolean online, String... rooms) {
        for (String room : rooms) {
            sonos.room(room).online = online;
        }
    }

    void assertSilent() {
        assertThat(playing(LOUNGE)).isFalse();
        assertThat(playing(BED)).isFalse();
        assertThat(sonos.ramps).isEmpty();
        assertThat(hue.ramps).isEmpty();
    }
}
