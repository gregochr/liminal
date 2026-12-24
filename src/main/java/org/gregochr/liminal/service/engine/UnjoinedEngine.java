package org.gregochr.liminal.service.engine;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.service.UnavailableException;
import org.gregochr.liminal.service.push.NotificationService;
import org.gregochr.liminal.session.StopOutcome;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Stands where the session engine will be joined in. It plays nothing, and says so loudly: an alarm is pushed as
 * failed rather than lost in silence. It is replaced by the adapter over the engine before this is merged.
 */
@Component
@Slf4j
public class UnjoinedEngine implements Engine {

    private final NotificationService notifications;

    /** Makes it. */
    public UnjoinedEngine(NotificationService notifications) {
        this.notifications = notifications;
    }

    @Override
    public boolean loaded() {
        return true;
    }

    @Override
    public CompletableFuture<FiringResult> fire(long alarmId, long userId, Instant due) {
        log.error("The session engine is not joined in: alarm {} did not ring", alarmId);
        notifications.alert(userId, "Alarm failed", "liminal cannot play alarms in this build.");
        return CompletableFuture.completedFuture(FiringResult.GIVEN_UP);
    }

    @Override
    public CompletableFuture<StopOutcome> stopWake(long userId, long alarmId) {
        return CompletableFuture.completedFuture(StopOutcome.NO_SESSION);
    }

    @Override
    public void startSleep(SleepOrder order) {
        throw new UnavailableException("Sleep is not available in this build.");
    }

    @Override
    public CompletableFuture<StopOutcome> stopSleep(long userId) {
        return CompletableFuture.completedFuture(StopOutcome.NO_SESSION);
    }

    @Override
    public List<EngineSession> sessions(long userId) {
        return List.of();
    }

    @Override
    public void resume() {
        log.error("The session engine is not joined in: nothing is taken up");
    }

    @Override
    public void shutdown() {
        log.debug("The session engine is not joined in: nothing to shut down");
    }
}
