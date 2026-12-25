package org.gregochr.liminal.service.settings;

import lombok.extern.slf4j.Slf4j;
import org.gregochr.liminal.homecontrol.HomeControlHue;
import org.gregochr.liminal.homecontrol.HomeControlSonos;
import org.gregochr.liminal.homecontrol.HueCatalogue;
import org.gregochr.liminal.homecontrol.SonosCatalogue;
import org.gregochr.liminal.service.ServiceName;
import org.springframework.stereotype.Service;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * The services' catalogues: read for the screens and for saving settings, and the last one read kept for the banners.
 * A catalogue that is due to be read again is read on a thread of its own, until a read succeeds.
 */
@Service
@Slf4j
public class CatalogueService {

    private static final String RADIO = "radio";

    private final Cached<SonosCatalogue> sonos;
    private final Cached<HueCatalogue> hue;
    private final Executor executor;

    /** Makes it. */
    public CatalogueService(HomeControlSonos sonosClient, HomeControlHue hueClient, Executor backgroundExecutor) {
        this.sonos = new Cached<>(sonosClient::catalogue);
        this.hue = new Cached<>(hueClient::catalogue);
        this.executor = backgroundExecutor;
    }

    /** One service's catalogue and whether it is due to be read. */
    private static final class Cached<T> {

        private final java.util.function.Supplier<Optional<T>> read;
        private final AtomicReference<T> last = new AtomicReference<>();
        private final AtomicBoolean stale = new AtomicBoolean(true);
        private final AtomicBoolean reading = new AtomicBoolean();
        private final AtomicLong started = new AtomicLong();
        private long stored;

        Cached(java.util.function.Supplier<Optional<T>> read) {
            this.read = read;
        }

        Optional<T> readNow() {
            long number = started.incrementAndGet();
            Optional<T> answer = read.get();
            answer.ifPresent(value -> store(number, value));
            return answer;
        }

        /** Keeps an answer unless a read that started later has already answered. */
        private synchronized void store(long number, T value) {
            if (number > stored) {
                stored = number;
                last.set(value);
            }
        }

        void refreshIfStale(Executor executor) {
            if (stale.get() && reading.compareAndSet(false, true)) {
                executor.execute(this::refresh);
            }
        }

        private void refresh() {
            try {
                // Cleared first, so that news arriving during the read makes it due again.
                stale.set(false);
                if (readNow().isEmpty()) {
                    stale.set(true);
                }
            } catch (RuntimeException e) {
                stale.set(true);
                log.warn("A catalogue could not be read: {}", e.getClass().getSimpleName());
            } finally {
                reading.set(false);
            }
        }
    }

    /** Reads sonos-service's catalogue now. */
    public Optional<SonosCatalogue> readSonos() {
        return sonos.readNow();
    }

    /** Reads hue-service's catalogue now. */
    public Optional<HueCatalogue> readHue() {
        return hue.readNow();
    }

    /** The last catalogue read from sonos-service, if any. */
    public Optional<SonosCatalogue> lastSonos() {
        return Optional.ofNullable(sonos.last.get());
    }

    /** The last catalogue read from hue-service, if any. */
    public Optional<HueCatalogue> lastHue() {
        return Optional.ofNullable(hue.last.get());
    }

    /** A service says its catalogue may have changed: it is read again. */
    public void changed(ServiceName service) {
        cached(service).stale.set(true);
        cached(service).refreshIfStale(executor);
    }

    /** Reads whatever is still due. */
    public void refreshStale() {
        sonos.refreshIfStale(executor);
        hue.refreshIfStale(executor);
    }

    private Cached<?> cached(ServiceName service) {
        return service == ServiceName.SONOS ? sonos : hue;
    }

    /** The catalogues as the screens want them, read now and side by side, so that two waits do not add up. */
    public CatalogueView view() {
        CompletableFuture<Optional<HueCatalogue>> hueRead = CompletableFuture.supplyAsync(this::readHue, executor);
        return new CatalogueView(
            readSonos().map(CatalogueService::sonosView)
                .orElseGet(() -> new CatalogueView.Sonos(false, List.of(), List.of())),
            hueRead.join().map(CatalogueService::hueView)
                .orElseGet(() -> new CatalogueView.Hue(false, List.of(), List.of())));
    }

    private static CatalogueView.Sonos sonosView(SonosCatalogue catalogue) {
        return new CatalogueView.Sonos(true,
            catalogue.rooms().stream()
                .map(room -> new CatalogueView.Room(room.key(), room.name(), room.volumeCap(), room.pinned()))
                .toList(),
            catalogue.favourites().stream().filter(CatalogueService::offered)
                .map(favourite -> new CatalogueView.Favourite(favourite.key(), favourite.name(), favourite.pinned()))
                .toList());
    }

    /** Only radio that can be played is offered, because a playlist can end before the wake does. */
    public static boolean offered(SonosCatalogue.Favourite favourite) {
        return favourite.playable() && RADIO.equals(favourite.type());
    }

    private static CatalogueView.Hue hueView(HueCatalogue catalogue) {
        return new CatalogueView.Hue(true,
            catalogue.rooms().stream()
                .map(room -> new CatalogueView.HueRoom("rooms/" + room.key(), room.name(), room.pinned()))
                .toList(),
            catalogue.zones().stream()
                .map(zone -> new CatalogueView.Zone("zones/" + zone.key(), zone.name(), zone.pinned(),
                    catalogue.rooms().stream().filter(room -> overlap(zone, room))
                        .map(room -> "rooms/" + room.key()).toList()))
                .toList());
    }

    /** Whether a zone and a room share a light, so that choosing both would fade it twice. */
    static boolean overlap(HueCatalogue.Group zone, HueCatalogue.Group room) {
        return !Collections.disjoint(zone.lights(), room.lights());
    }
}
