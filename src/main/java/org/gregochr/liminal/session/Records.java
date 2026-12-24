package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.HueGroup;
import org.gregochr.liminal.model.SavedSession;

import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;

/** Between a session's plan and what is saved of it. */
final class Records {

    /** A sleep's lights outlast its music by this long. */
    static final Duration DUSK_EXTRA = Duration.ofMinutes(10);

    private Records() {
    }

    static SavedSession of(SessionId id, SessionPlan plan, Instant startedAt, Instant deadline) {
        SavedSession.SavedSessionBuilder record = SavedSession.builder().sessionKey(id.key()).kind(id.kind().name())
            .ownerId(id.ownerId()).userId(plan.userId()).favourite(plan.favourite()).startedAt(startedAt)
            .deadline(deadline).rooms(String.join(",", plan.rooms()))
            .lights(String.join(",", plan.hueGroups().stream().map(HueGroup::path).toList())).played("");
        if (plan instanceof SleepPlan sleep) {
            return record.minutes(sleep.minutes()).curve(sleep.curve())
                .endsAt(startedAt.plus(Duration.ofMinutes(sleep.minutes()))).build();
        }
        WakePlan.Levels levels = ((WakePlan) plan).levels();
        return record.startLevel(levels.start()).targetLevel(levels.target()).rampMinutes(levels.rampMinutes())
            .endsAt(startedAt.plus(Duration.ofMinutes(levels.rampMinutes()))).build();
    }

    static SessionId id(SavedSession record) {
        return new SessionId(SessionKind.valueOf(record.getKind()), record.getOwnerId(),
            record.getStartedAt().getEpochSecond());
    }

    static SessionPlan plan(SavedSession record) {
        List<HueGroup> lights = list(record.getLights()).stream().map(HueGroup::parse).toList();
        if (SessionKind.SLEEP.name().equals(record.getKind())) {
            return new SleepPlan(record.getUserId(), list(record.getRooms()), record.getFavourite(), lights,
                record.getMinutes(), record.getCurve());
        }
        return new WakePlan(record.getUserId(), record.getOwnerId(), record.getStartedAt(), list(record.getRooms()),
            record.getFavourite(), lights,
            new WakePlan.Levels(record.getStartLevel(), record.getTargetLevel(), record.getRampMinutes()));
    }

    static List<String> list(String joined) {
        return joined == null || joined.isEmpty() ? List.of() : Arrays.asList(joined.split(","));
    }
}
