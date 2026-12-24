package org.gregochr.liminal.service.sleep;

import org.gregochr.liminal.service.ConflictException;
import org.gregochr.liminal.service.UnavailableException;
import org.gregochr.liminal.service.engine.Engine;
import org.gregochr.liminal.service.engine.SleepOrder;
import org.gregochr.liminal.service.settings.SettingsService;
import org.gregochr.liminal.service.settings.SettingsView;
import org.gregochr.liminal.session.StopOutcome;
import org.springframework.stereotype.Service;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/** Starts and stops a user's sleep. */
@Service
public class SleepService {

    private final SettingsService settings;
    private final Engine engine;
    /** Held only for memory work, so that a stop never waits for a start that is reading the settings. */
    private final Object handover = new Object();
    private final Map<Long, Integer> stops = new ConcurrentHashMap<>();

    /** Makes it. */
    public SleepService(SettingsService settings, Engine engine) {
        this.settings = settings;
        this.engine = engine;
    }

    /** Starts a sleep, unless one is running or something it needs has not been chosen. */
    public synchronized void start(long userId) {
        if (!engine.loaded()) {
            throw new UnavailableException("liminal is still starting up. Try again in a moment.");
        }
        Integer before = stops.get(userId);
        SettingsView chosen = settings.get(userId);
        if (engine.sessions(userId).stream()
                .anyMatch(session -> session.alarmId() == null && session.phase().live())) {
            throw new ConflictException("A sleep is already running.");
        }
        check(chosen);
        synchronized (handover) {
            if (!Objects.equals(before, stops.get(userId))) {
                throw new ConflictException("The sleep was stopped before it started.");
            }
            engine.startSleep(order(userId, chosen));
        }
    }

    private static void check(SettingsView chosen) {
        if (!chosen.sonosEnabled() && !chosen.hueEnabled()) {
            throw new ConflictException("Neither Sonos nor the Hue lights are switched on in Settings.");
        }
        if (chosen.sonosEnabled() && (chosen.sonosRooms().isEmpty() || chosen.sleepFavourite() == null)) {
            throw new ConflictException("Choose a room and a sleep favourite in Settings.");
        }
        if (chosen.hueEnabled() && chosen.hueGroups().isEmpty()) {
            throw new ConflictException("Choose a Hue room or zone in Settings.");
        }
    }

    private static SleepOrder order(long userId, SettingsView chosen) {
        boolean music = chosen.sonosEnabled();
        return new SleepOrder(userId,
            music ? chosen.sonosRooms().stream().map(SettingsView.Room::key).toList() : List.of(),
            music ? chosen.sleepFavourite().key() : null,
            chosen.hueEnabled() ? chosen.hueGroups().stream().map(SettingsView.Group::resource).toList() : List.of(),
            chosen.sleepMinutes(), chosen.sleepCurve());
    }

    /** Stops the user's sleep. */
    public CompletableFuture<StopOutcome> stop(long userId) {
        synchronized (handover) {
            stops.merge(userId, 1, Integer::sum);
            return engine.stopSleep(userId);
        }
    }
}
