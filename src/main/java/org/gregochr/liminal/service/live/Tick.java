package org.gregochr.liminal.service.live;

import org.gregochr.liminal.service.settings.CatalogueService;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Looks, every few seconds, for what changes without anybody saying so: a service out of reach, a catalogue still to
 * be read, a snooze that has rung. A browser is sent the picture again only if it differs.
 */
@Component
public class Tick {

    private final Followers followers;
    private final CatalogueService catalogues;
    private final LiveEvents live;

    /** Makes it. */
    public Tick(Followers followers, CatalogueService catalogues, LiveEvents live) {
        this.followers = followers;
        this.catalogues = catalogues;
        this.live = live;
    }

    /** One look. */
    @Scheduled(fixedDelay = 5_000)
    public void run() {
        followers.watch();
        catalogues.refreshStale();
        live.changedAll();
    }
}
