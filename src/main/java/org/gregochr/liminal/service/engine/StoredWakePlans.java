package org.gregochr.liminal.service.engine;

import org.gregochr.liminal.homecontrol.HueGroup;
import org.gregochr.liminal.model.Alarm;
import org.gregochr.liminal.repository.AlarmRepository;
import org.gregochr.liminal.service.settings.SettingsService;
import org.gregochr.liminal.service.settings.SettingsView;
import org.gregochr.liminal.session.WakePlan;
import org.gregochr.liminal.session.WakePlans;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** A wake's settings, from the alarm and its owner's saved choices. */
public class StoredWakePlans implements WakePlans {

    private static final String NO_MUSIC =
        "There is no music for your alarm: choose a room and a wake-up favourite in Settings.";

    private final AlarmRepository alarms;
    private final SettingsService settings;
    private final EngineNews news;

    /** Makes it. */
    public StoredWakePlans(AlarmRepository alarms, SettingsService settings, EngineNews news) {
        this.alarms = alarms;
        this.settings = settings;
        this.news = news;
    }

    @Override
    public Optional<WakePlan> wake(long alarmId, Instant firedAt) {
        return alarms.findById(alarmId).flatMap(alarm -> plan(alarm, firedAt));
    }

    private Optional<WakePlan> plan(Alarm alarm, Instant firedAt) {
        long userId = alarm.getUser().getId();
        SettingsView chosen = settings.get(userId);
        boolean music = chosen.sonosEnabled() && !chosen.sonosRooms().isEmpty() && chosen.wakeFavourite() != null;
        List<HueGroup> lights = chosen.hueEnabled()
            ? chosen.hueGroups().stream().map(group -> HueGroup.parse(group.resource())).toList() : List.of();
        if (!music && lights.isEmpty()) {
            return Optional.empty();
        }
        // The lights still rise, so the user has to be told that nothing will sound.
        String lacking = chosen.sonosEnabled() && !music ? NO_MUSIC : null;
        return Optional.of(new WakePlan(userId, alarm.getId(), firedAt,
            music ? chosen.sonosRooms().stream().map(SettingsView.Room::key).toList() : List.of(),
            music ? chosen.wakeFavourite().key() : null, lights, new WakePlan.Levels(alarm.getStartVolume(),
                alarm.getTargetVolume(), alarm.getRampDurationMinutes()), lacking));
    }

    @Override
    public void startingWithout(WakePlan plan) {
        news.wakeFailed(plan.userId(), plan.alarmId(), plan.lacking());
    }
}
