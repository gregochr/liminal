package org.gregochr.liminal.service;

import io.github.resilience4j.circuitbreaker.CallNotPermittedException;
import jakarta.annotation.PreDestroy;
import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.sonos.SonosSubscriptionClient;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Runs the sleep fade: plays the user's chosen source and lowers the volume until it is quiet. */
@Service
@Slf4j
public class SleepService {

    private static final int DEFAULT_RAMP_MINUTES = 25;
    private static final int DEFAULT_START_VOLUME = 40;
    private static final int VOLUME_STEP = 2;

    private static final Map<String, String> CLASSIC_FM_STREAM_URLS = Map.of(
            "classicfm", "http://media-ice.musicradio.com/ClassicFMMP3",
            "classicfm-calm", "http://media-ice.musicradio.com/ClassicFMCalmMP3",
            "classicfm-movies", "http://media-ice.musicradio.com/ClassicFMMoviesMP3"
    );

    private static final int CONSECUTIVE_ERROR_ALERT_THRESHOLD = 5;
    private static final int VERIFICATION_INTERVAL_STEPS = 5;
    private static final int MAX_RETRY_ATTEMPTS = 3;
    private static final double RETRY_BUDGET_RATIO = 0.75;

    private final PlaybackConfigRepository configRepository;
    private final UserRepository userRepository;
    private final SonosPlaybackService sonosPlaybackService;
    private final SpotifyPlaybackService spotifyPlaybackService;
    private final SseEmitterService sseEmitterService;
    private final SonosEventService sonosEventService;
    private final SonosSubscriptionClient sonosSubscriptionClient;
    private final NotificationService notificationService;
    private final HueService hueService;
    private final DuskLightFadeScheduler duskLightFadeScheduler;

    private final Map<Long, SleepSession> activeSleepSessions = new ConcurrentHashMap<>();

    /**
     * One sleep run, with an explicit cancellation flag.
     *
     * <p>Cancellation used to be signalled by removing the map entry, and the ramp thread
     * re-inserted that entry unconditionally as it progressed. A Stop issued while the opening
     * network calls were still in flight was therefore undone: the key came back, the loop's
     * {@code containsKey} check passed, and the ramp ran to completion — after which the
     * verification poll would notice playback had stopped and restart it. The user pressed
     * Stop and the music came back.
     *
     * <p>The flag fixes that by construction. Once set it is never unset, so no later write
     * from the ramp thread can resurrect a cancelled session; the ramp only ever updates
     * {@code state} on a session it already holds, and never re-creates the map entry.
     */
    private static final class SleepSession {
        private final java.util.concurrent.atomic.AtomicBoolean cancelled =
                new java.util.concurrent.atomic.AtomicBoolean(false);
        private volatile SleepRampState state;

        SleepSession(SleepRampState initial) {
            this.state = initial;
        }

        boolean isCancelled() {
            return cancelled.get();
        }

        void cancel() {
            cancelled.set(true);
        }
    }
    private final ExecutorService executor = Executors.newCachedThreadPool();

    /** Creates the service with the stores and clients a sleep fade uses. */
    public SleepService(PlaybackConfigRepository configRepository,
                        UserRepository userRepository,
                        SonosPlaybackService sonosPlaybackService,
                        SpotifyPlaybackService spotifyPlaybackService,
                        SseEmitterService sseEmitterService,
                        SonosEventService sonosEventService,
                        SonosSubscriptionClient sonosSubscriptionClient,
                        NotificationService notificationService,
                        HueService hueService,
                        DuskLightFadeScheduler duskLightFadeScheduler) {
        this.configRepository = configRepository;
        this.userRepository = userRepository;
        this.sonosPlaybackService = sonosPlaybackService;
        this.spotifyPlaybackService = spotifyPlaybackService;
        this.sseEmitterService = sseEmitterService;
        this.sonosEventService = sonosEventService;
        this.sonosSubscriptionClient = sonosSubscriptionClient;
        this.notificationService = notificationService;
        this.hueService = hueService;
        this.duskLightFadeScheduler = duskLightFadeScheduler;
    }

    /** Starts the user's sleep fade, replacing one already running. */
    public void startSleep(Long userId) {
        // putIfAbsent below is the real guard; this is only for the early, cheap rejection.
        if (activeSleepSessions.containsKey(userId)) {
            throw new IllegalStateException("Sleep session already active");
        }

        PlaybackConfig config = configRepository.findByUserId(userId)
                .orElseThrow(() -> new IllegalArgumentException("No PlaybackConfig found for user " + userId));

        String username = userRepository.findById(userId)
                .map(User::getUsername)
                .orElse("user-" + userId);

        int rampMinutes = config.getSleepRampMinutes() != null ? config.getSleepRampMinutes() : DEFAULT_RAMP_MINUTES;

        List<String> deviceIds = resolveDeviceIds(config);
        String deviceLabel = resolveDeviceLabel(config);
        log.info("Sleep initiated — user={}, service={}, devices=[{}], rampMinutes={}, observers={}",
                username, config.getSleepServiceType(), deviceLabel,
                rampMinutes, sseEmitterService.getEmitterCount(userId));

        // Mark active with placeholder state — real volume set once playback starts.
        // putIfAbsent, not put: two rapid taps both passed the containsKey check above and
        // spawned competing ramp threads.
        SleepSession session = new SleepSession(new SleepRampState(0, 0, 1, rampMinutes));
        if (activeSleepSessions.putIfAbsent(userId, session) != null) {
            throw new IllegalStateException("Sleep session already active");
        }

        sseEmitterService.sendToUser(userId, "sleep:started",
                Map.of("rampMinutes", rampMinutes));

        executor.submit(() -> runSleepRamp(userId, username, config));
    }

    /** Stops the user's sleep fade. */
    public void stopSleep(Long userId) {
        SleepSession removed = activeSleepSessions.remove(userId);
        if (removed != null) {
            // Cancel before anything else. The ramp thread may be mid-flight in its opening
            // network calls; the flag is what stops it proceeding once they return.
            removed.cancel();
            SleepRampState last = removed.state;
            log.info("Sleep stop requested — user={}, wasAtVolume={}%, step={}/{}, observers={}",
                    userId, last.currentVolume(), last.step(), last.totalSteps(),
                    sseEmitterService.getEmitterCount(userId));
            sseEmitterService.sendToUser(userId, "sleep:stopped", Map.of("reason", "user"));
        }

        // Pause playback immediately
        PlaybackConfig config = configRepository.findByUserId(userId).orElse(null);
        if (config != null) {
            List<String> deviceIds = resolveDeviceIds(config);
            String stopDeviceLabel = resolveDeviceLabel(config);
            try {
                resolvePlaybackService(config.getSleepServiceType()).pause(deviceIds, config);
                log.info("Sleep playback paused — user={}, service={}, devices=[{}]",
                        userId, config.getSleepServiceType(), stopDeviceLabel);
            } catch (Exception e) {
                log.warn("Sleep pause failed — user={}, service={}, devices=[{}]: {}",
                        userId, config.getSleepServiceType(), stopDeviceLabel, e.getMessage());
            }

            if (config.isHueEnabled() && config.getHueRoomIds() != null && !config.getHueRoomIds().isEmpty()) {
                try {
                    duskLightFadeScheduler.cancelFade(userId);
                    hueService.setOn(config.getHueRoomIds(), false, config);
                    log.info("Sleep stopped — Dusk fade cancelled, Hue lights off — user={}", userId);
                } catch (Exception e) {
                    log.warn("Hue stop failed — user={}: {}", userId, e.getMessage());
                }
            }
        }
    }

    /** Tells whether the user has a sleep fade running. */
    public boolean isActive(Long userId) {
        return activeSleepSessions.containsKey(userId);
    }

    /** Returns the user's sleep fade state, or null if none is running. */
    public SleepRampState getSleepState(Long userId) {
        SleepSession session = activeSleepSessions.get(userId);
        return session != null ? session.state : null;
    }

    /** Stops every running sleep fade when the application shuts down. */
    @PreDestroy
    public void shutdown() {
        for (Long userId : activeSleepSessions.keySet()) {
            log.info("Shutting down — pausing sleep playback for user {}", userId);
            PlaybackConfig config = configRepository.findByUserId(userId).orElse(null);
            if (config != null) {
                try {
                    resolvePlaybackService(config.getSleepServiceType()).pause(resolveDeviceIds(config), config);
                } catch (Exception e) {
                    log.warn("Failed to pause on shutdown for user {}: {}", userId, e.getMessage());
                }
            }
        }
        activeSleepSessions.clear();
        executor.shutdownNow();
    }

    void runSleepRamp(Long userId, String username, PlaybackConfig config) {
        SleepSession session = activeSleepSessions.get(userId);
        if (session == null) {
            log.info("Sleep ramp abandoned before it began — user={} (stopped already)", userId);
            return;
        }

        // Declared outside the try so the finally can always clean up the Sonos subscription,
        // whichever way this method exits.
        String groupId = null;
        boolean isSonos = "CLASSIC_FM".equalsIgnoreCase(config.getSleepServiceType());

        try {
            PlaybackService playbackService = resolvePlaybackService(config.getSleepServiceType());
            PlaybackSource source = resolveSource(config);
            List<String> deviceIds = resolveDeviceIds(config);
            String deviceLabel = resolveDeviceLabel(config);

            int rampMinutes = config.getSleepRampMinutes() != null
                    ? config.getSleepRampMinutes() : DEFAULT_RAMP_MINUTES;

            // Only start playback if not already playing — avoid audible restart. This is the
            // direction that fails safe: UNKNOWN (the check errored) starts playback rather than
            // skipping it. A sleeper left in silence by a failed check is the worse outcome here,
            // and startPlayback is itself breaker-guarded, so it fails loudly if Sonos is down.
            if (checkPlayback(playbackService, deviceIds, config, username) == PlaybackState.PLAYING) {
                log.info("Sleep — speaker already playing, skipping startPlayback — user={}, devices=[{}]",
                        username, deviceLabel);
            } else {
                playbackService.startPlayback(source, deviceIds, config);
            }

            // Subscribe to Sonos callbacks for this group (if Sonos)
            if (isSonos) {
                groupId = sonosPlaybackService.getLastGroupId(config);
                if (groupId != null) {
                    sonosSubscriptionClient.subscribeAll(groupId, config.getSonosRefreshToken());
                    sonosEventService.registerRamp(groupId,
                            new SonosEventService.ActiveRampContext(
                                    userId, username, null, config.getSleepServiceType(),
                                    source, deviceIds, true, config));
                }
            }

            // Read current speaker volume — ramp down from there
            int startVolume = readStartVolume(playbackService, deviceIds, config, username);
            if (startVolume <= 0) {
                startVolume = DEFAULT_START_VOLUME;
                log.warn("Could not read speaker volume — using default {}%", startVolume);
            }
            log.info("Sleep started — user={}, service={}, source={}, devices=[{}], volume={}%, fade={}min",
                    username, config.getSleepServiceType(), describeSource(source), deviceLabel, startVolume,
                    rampMinutes);

            // Build ramp schedule from fade curve
            FadeCurve curve = resolveFadeCurve(config.getSleepFadeCurve());
            List<RampStep> rampSchedule = buildRampSchedule(curve, startVolume, rampMinutes);
            int steps = rampSchedule.size();

            // Update state and notify UI with real volume
            // Update the session we already hold. Re-inserting into the map here is what
            // used to undo a Stop issued during the opening network calls above.
            session.state = new SleepRampState(startVolume, 0, steps, rampMinutes);
            if (session.isCancelled()) {
                log.info("Sleep stopped during startup — user={}, abandoning ramp before it starts", username);
                return;
            }
            sseEmitterService.sendToUser(userId, "sleep:progress",
                    Map.of("volume", startVolume, "step", 0, "totalSteps", steps));

            log.info("Sleep ramp plan — user={}, from={}%, steps={}, curve={}, fade={}min",
                    username, startVolume, steps, curve.name(), rampMinutes);

            // Kick off Dusk light fade — fires independently via Quartz, never blocks music ramp
            if (config.isHueEnabled() && config.getHueRoomIds() != null && !config.getHueRoomIds().isEmpty()) {
                try {
                    // Convert speaker volume (0-100%) to Hue brightness (1-254)
                    int startBri = Math.max(1, Math.round(startVolume * 254.0f / 100));
                    duskLightFadeScheduler.startFade(userId, config, startBri, rampMinutes);
                } catch (Exception e) {
                    log.warn("Dusk fade schedule failed — user={}: {}", username, e.getMessage());
                }
            }

            int consecutiveErrors = 0;
            boolean struggling = false;

            for (int i = 0; i < steps; i++) {
                RampStep step = rampSchedule.get(i);
                sleep(step.delayMs());

                if (session.isCancelled()) {
                    log.info("Sleep stopped by user — user={}, was at step {}/{}", username, i + 1, steps);
                    return;
                }

                // Periodic playback verification (defence in depth)
                if (isSonos && groupId != null && (i + 1) % VERIFICATION_INTERVAL_STEPS == 0) {
                    verifyPlayback(userId, username, groupId, playbackService, source, deviceIds, config);
                }

                // Stale callback detection
                if (isSonos && groupId != null && sonosEventService.isCallbackStale(groupId)) {
                    log.warn("No Sonos callbacks received — user={}, group={}, 5min silence, re-subscribing",
                            username, sonosPlaybackService.describeGroup(groupId));
                    boolean resubscribed = sonosSubscriptionClient.subscribe(
                            groupId, "playback", config.getSonosRefreshToken());
                    if (!resubscribed) {
                        log.warn("Sonos callback channel dead — user={}, group={}, "
                                        + "falling back to periodic verification only",
                                username, sonosPlaybackService.describeGroup(groupId));
                        sseEmitterService.sendToUser(userId, "callbacks:degraded",
                                Map.of("reason", "stale"));
                    }
                }

                int targetVolume = step.volume();
                int prevVolume = i == 0 ? startVolume : rampSchedule.get(i - 1).volume();

                // Per-step retry with bounded backoff
                boolean stepSuccess = executeWithBoundedRetry(
                        () -> playbackService.setVolume(deviceIds, targetVolume, config),
                        step.delayMs(), username, prevVolume, targetVolume, i + 1, steps);

                if (stepSuccess) {
                    if (consecutiveErrors > 0) {
                        log.info("Sleep ramp recovered — user={}, volume={}%, after {} consecutive errors",
                                username, targetVolume, consecutiveErrors);
                    }
                    if (struggling) {
                        sseEmitterService.sendToUser(userId, "ramp:recovered", Map.of());
                        struggling = false;
                    }
                    consecutiveErrors = 0;

                    session.state = new SleepRampState(targetVolume, i + 1, steps, rampMinutes);
                    sseEmitterService.sendToUser(userId, "sleep:progress",
                            Map.of("volume", targetVolume, "step", i + 1, "totalSteps", steps));
                } else {
                    consecutiveErrors++;
                    log.warn("Sleep ramp step exhausted retries — user={}, volume={}%→{}%, skipping step",
                            username, startVolume - VOLUME_STEP * (i - 1), targetVolume);

                    if (consecutiveErrors == CONSECUTIVE_ERROR_ALERT_THRESHOLD && !struggling) {
                        struggling = true;
                        log.warn("Sleep ramp struggling — user={}, {} consecutive failures, push notification sent",
                                username, consecutiveErrors);
                        notificationService.sendToUser(userId, "Sleep Ramp Struggling",
                                "Volume changes are failing repeatedly — check speaker connectivity");
                        sseEmitterService.sendToUser(userId, "ramp:struggling",
                                Map.of("consecutiveErrors", consecutiveErrors, "notificationSent", true));
                    }
                }
            }

            // Ramp complete — stop playback
            try {
                playbackService.pause(deviceIds, config);
            } catch (Exception e) {
                log.warn("Sleep pause at ramp end failed — user={}: {}", username, e.getMessage());
            }

            // Dusk fade jobs handle Hue lights independently — cancel any remaining in case they are still queued
            if (config.isHueEnabled() && config.getHueRoomIds() != null && !config.getHueRoomIds().isEmpty()) {
                duskLightFadeScheduler.cancelFade(userId);
            }

            log.info("Sleep complete — user={}, playback stopped after {}min fade", username, rampMinutes);

            sseEmitterService.sendToUser(userId, "sleep:stopped", Map.of("reason", "complete"));

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            log.info("Sleep interrupted — user={}", username);
        // Throwable for the same reason as AlarmJob's wake handler: a linkage Error is not an
        // Exception, so this handler would not have run when the vendored Sonos client met
        // Spring Framework 7 — the ramp would die without ever emitting sleep:failed, and the
        // finally block below would still tear the session down, leaving the UI showing a fade
        // that is not running.
        } catch (Throwable t) {
            log.error("Sleep failed — user={}: {}", username, t.getMessage(), t);
            sseEmitterService.sendToUser(userId, "sleep:failed",
                    Map.of("error", String.valueOf(t.getMessage())));
        } finally {
            // Every exit path, not just normal completion. This used to sit at the end of the
            // happy path only, so a user-stop returned early and left the ramp context
            // registered with SonosEventService — after which a stale "paused" callback for
            // that group could restart playback the user had just stopped.
            if (isSonos && groupId != null) {
                try {
                    sonosEventService.deregisterRamp(groupId);
                    sonosSubscriptionClient.unsubscribeAll(groupId, config.getSonosRefreshToken());
                } catch (Exception e) {
                    log.warn("Sonos ramp cleanup failed — user={}, group={}: {}",
                            userId, groupId, e.getMessage());
                }
            }
            activeSleepSessions.remove(userId);
        }
    }

    /**
     * Retries a step action up to MAX_RETRY_ATTEMPTS times with exponential backoff,
     * bounded to RETRY_BUDGET_RATIO of the step interval so retries never bleed into the next step.
     */
    boolean executeWithBoundedRetry(Runnable action, long intervalMs, String username,
                                     int fromVolume, int toVolume, int step, int totalSteps) {
        long budgetMs = (long) (intervalMs * RETRY_BUDGET_RATIO);

        for (int attempt = 0; attempt < MAX_RETRY_ATTEMPTS; attempt++) {
            try {
                action.run();
                if (attempt > 0) {
                    log.info("Sleep ramp step recovered — user={}, volume={}%, attempt {}/{}",
                            username, toVolume, attempt + 1, MAX_RETRY_ATTEMPTS);
                }
                return true;
            } catch (CallNotPermittedException e) {
                // Circuit breaker open — no point retrying, fail immediately
                log.warn("Sleep ramp step skipped — CB open — user={}, volume={}%→{}%, step {}/{}",
                        username, fromVolume, toVolume, step, totalSteps);
                return false;
            } catch (Exception e) {
                long delay = (long) Math.pow(2, attempt) * 1000; // 1s, 2s, 4s
                delay = Math.min(delay, budgetMs);
                budgetMs -= delay;

                if (budgetMs <= 0 || attempt == MAX_RETRY_ATTEMPTS - 1) {
                    log.warn("Sleep ramp step failed — user={}, volume={}%→{}%, attempt {}/{}, no budget remaining",
                            username, fromVolume, toVolume, attempt + 1, MAX_RETRY_ATTEMPTS);
                    return false;
                }

                log.warn("Sleep ramp step failed — user={}, volume={}%→{}%, attempt {}/{}, retrying in {}ms: {}",
                        username, fromVolume, toVolume, attempt + 1, MAX_RETRY_ATTEMPTS, delay, e.getMessage());

                try {
                    sleep(delay);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            }
        }
        return false;
    }

    private void verifyPlayback(Long userId, String username, String groupId,
                                 PlaybackService playbackService, PlaybackSource source,
                                 List<String> deviceIds, PlaybackConfig config) {
        try {
            switch (checkPlayback(playbackService, deviceIds, config, username)) {
                case PLAYING -> log.info("Playback verification ok — user={}, group={}",
                        username, sonosPlaybackService.describeGroup(groupId));
                case NOT_PLAYING -> {
                    log.warn("Playback verification failed — user={}, group={}, not playing, attempting restart",
                            username, sonosPlaybackService.describeGroup(groupId));
                    sseEmitterService.sendToUser(userId, "playback:dropped",
                            Map.of("groupId", groupId, "detectedBy", "verification"));
                    playbackService.startPlayback(source, deviceIds, config);
                    log.info("Playback restarted after verification failure — user={}, group={}",
                            username, sonosPlaybackService.describeGroup(groupId));
                    sseEmitterService.sendToUser(userId, "playback:recovered",
                            Map.of("groupId", groupId));
                }
                // Deliberately inert. We could not ask, so we do not know the music stopped, and
                // restarting it from the top at the ramp's current volume in a dark bedroom is
                // far worse than waiting one more interval for the next check. If Sonos really
                // is down, the ramp's own volume steps fail and raise the alert.
                case UNKNOWN -> log.warn("Playback verification inconclusive — user={}, group={}, could not read "
                        + "playback state, leaving playback alone",
                        username, sonosPlaybackService.describeGroup(groupId));
            }
        } catch (Exception e) {
            log.warn("Playback verification error — user={}, group={}: {}",
                    username, sonosPlaybackService.describeGroup(groupId), e.getMessage());
        }
    }

    /**
     * Asks the speaker whether it is playing, mapping a failed check to
     * {@link PlaybackState#UNKNOWN} instead of letting it pose as an answer.
     *
     * <p>{@code isPlaying} throws when it cannot ask, so this is where "the call failed" is
     * kept apart from "the speaker is not playing". An open circuit breaker
     * ({@link CallNotPermittedException}) is UNKNOWN too — nothing was asked.
     */
    PlaybackState checkPlayback(PlaybackService playbackService, List<String> deviceIds,
                                PlaybackConfig config, String username) {
        try {
            return playbackService.isPlaying(deviceIds, config) ? PlaybackState.PLAYING : PlaybackState.NOT_PLAYING;
        } catch (CallNotPermittedException e) {
            log.warn("Playback state unknown — circuit breaker open — user={}", username);
            return PlaybackState.UNKNOWN;
        } catch (Exception e) {
            log.warn("Playback state unknown — check failed — user={}: {}", username, e.getMessage());
            return PlaybackState.UNKNOWN;
        }
    }

    /**
     * Reads the speaker volume to ramp down from. A failed read yields 0, which the caller
     * already treats as "unknown" and replaces with the default — the same outcome the
     * library's swallowed {@code getVolume} used to produce, now reached on purpose.
     */
    private int readStartVolume(PlaybackService playbackService, List<String> deviceIds,
                                PlaybackConfig config, String username) {
        try {
            return playbackService.getVolume(deviceIds, config);
        } catch (Exception e) {
            log.warn("Speaker volume read failed — user={}: {}", username, e.getMessage());
            return 0;
        }
    }

    record RampStep(int volume, long delayMs) {}

    FadeCurve resolveFadeCurve(String curveType) {
        if (curveType != null) {
            try {
                return FadeCurve.valueOf(curveType.toUpperCase());
            } catch (IllegalArgumentException e) {
                log.warn("Unknown fade curve '{}' — defaulting to LOGARITHMIC", curveType);
            }
        }
        return FadeCurve.LOGARITHMIC;
    }

    /**
     * Build a schedule of (volume, delay) steps for the ramp.
     *
     * LINEAR: 2% steps, uniform time intervals.
     * LOGARITHMIC: 1% steps, variable time intervals derived from the curve.
     *   Intervals are shorter at the start (steep curve) and longer at the end.
     */
    List<RampStep> buildRampSchedule(FadeCurve curve, int startVolume, int rampMinutes) {
        long totalMs = (long) rampMinutes * 60_000;
        List<RampStep> schedule = new ArrayList<>();

        if (startVolume <= 0) {
            return schedule;
        }

        int stepSize = curve == FadeCurve.LINEAR ? VOLUME_STEP : 1;

        // Build target volumes: startVolume-stepSize, startVolume-2*stepSize, ..., 0
        List<Integer> targetVolumes = new ArrayList<>();
        for (int v = startVolume - stepSize; v > 0; v -= stepSize) {
            targetVolumes.add(v);
        }
        targetVolumes.add(0); // always end at 0

        if (curve == FadeCurve.LINEAR) {
            // Uniform intervals
            long intervalMs = totalMs / targetVolumes.size();
            for (int v : targetVolumes) {
                schedule.add(new RampStep(v, intervalMs));
            }
        } else {
            // Variable intervals derived from curve
            double prevProgress = 0.0;
            for (int v : targetVolumes) {
                double progress = curve.progressForVolume(startVolume, v);
                // Clamp to 1.0 — the curve may not reach exactly 0
                progress = Math.min(progress, 1.0);
                long stepTimeMs = Math.round((progress - prevProgress) * totalMs);
                stepTimeMs = Math.max(stepTimeMs, 500); // minimum 0.5s between steps
                schedule.add(new RampStep(v, stepTimeMs));
                prevProgress = progress;
            }
        }

        return schedule;
    }

    private String describeSource(PlaybackSource source) {
        if (source instanceof PlaybackSource.Stream s) {
            return s.url();
        }
        if (source instanceof PlaybackSource.Playlist p) {
            return "playlist:" + p.id();
        }
        return source.toString();
    }

    // Package-private for testing
    void markActive(Long userId) {
        activeSleepSessions.put(userId,
                new SleepSession(new SleepRampState(DEFAULT_START_VOLUME, 0, 1, DEFAULT_RAMP_MINUTES)));
    }

    void sleep(long millis) throws InterruptedException {
        Thread.sleep(millis);
    }

    PlaybackService resolvePlaybackService(String serviceType) {
        if ("SPOTIFY".equalsIgnoreCase(serviceType)) {
            return spotifyPlaybackService;
        }
        return sonosPlaybackService;
    }

    PlaybackSource resolveSource(PlaybackConfig config) {
        if ("SPOTIFY".equalsIgnoreCase(config.getSleepServiceType())) {
            return new PlaybackSource.Playlist(config.getSleepPlaylistId());
        }
        String streamId = config.getSleepStreamId();
        if (streamId == null) {
            throw new IllegalStateException("No sleep stream configured — select one in Settings");
        }
        String url = CLASSIC_FM_STREAM_URLS.getOrDefault(streamId, streamId);
        return new PlaybackSource.Stream(url);
    }

    List<String> resolveDeviceIds(PlaybackConfig config) {
        if ("SPOTIFY".equalsIgnoreCase(config.getSleepServiceType())) {
            return config.getSpotifyDeviceId() != null
                    ? List.of(config.getSpotifyDeviceId())
                    : List.of();
        }
        return config.getSonosDeviceIds() != null
                ? config.getSonosDeviceIds()
                : List.of();
    }

    String resolveDeviceLabel(PlaybackConfig config) {
        List<String> names = config.getSonosDeviceNames();
        if (names != null && !names.isEmpty()) {
            return String.join(", ", names);
        }
        List<String> ids = resolveDeviceIds(config);
        return String.join(", ", ids);
    }
}
