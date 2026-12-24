package org.gregochr.liminal.service.live;

import org.gregochr.liminal.homecontrol.HueCatalogue;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.gregochr.liminal.homecontrol.SonosCatalogue;
import org.gregochr.liminal.service.ServiceName;
import org.gregochr.liminal.service.push.NotificationService;
import org.gregochr.liminal.service.settings.CatalogueService;
import org.gregochr.liminal.service.settings.SettingsView;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/** What is wrong with a user's set-up, from the followers' states and the last catalogues read. */
@Component
public class Banners {

    private final Followers followers;
    private final CatalogueService catalogues;
    private final NotificationService notifications;

    /** Makes it. */
    public Banners(Followers followers, CatalogueService catalogues, NotificationService notifications) {
        this.followers = followers;
        this.catalogues = catalogues;
        this.notifications = notifications;
    }

    /**
     * The banners for a user.
     *
     * @param userId the user
     * @param settings the user's settings
     * @param alarmIsOn whether any alarm of theirs is switched on
     */
    public List<LiveState.Banner> of(long userId, SettingsView settings, boolean alarmIsOn) {
        Set<LiveState.Banner> banners = new LinkedHashSet<>();
        if (settings.sonosEnabled()) {
            sonos(settings, banners);
        }
        if (settings.hueEnabled()) {
            hue(settings, banners);
        }
        if (alarmIsOn) {
            if (!setUp(settings)) {
                banners.add(banner(BannerKind.NOT_SET_UP, null));
            }
            if (!notifications.canAlert(userId)) {
                banners.add(banner(BannerKind.NO_ALERTS, null));
            }
        }
        return new ArrayList<>(banners);
    }

    private static boolean setUp(SettingsView settings) {
        boolean music = !settings.sonosEnabled()
            || !settings.sonosRooms().isEmpty() && settings.wakeFavourite() != null;
        boolean lights = !settings.hueEnabled() || !settings.hueGroups().isEmpty();
        return (settings.sonosEnabled() || settings.hueEnabled()) && music && lights;
    }

    private static LiveState.Banner banner(BannerKind kind, String name) {
        return new LiveState.Banner(kind, name);
    }

    private void sonos(SettingsView settings, Set<LiveState.Banner> banners) {
        if (followers.unreachable(ServiceName.SONOS)) {
            banners.add(banner(BannerKind.SONOS_UNREACHABLE, null));
        }
        SonosCatalogue catalogue = catalogues.lastSonos().orElse(null);
        settings.sonosRooms().forEach(room -> {
            if (catalogue != null && catalogue.rooms().stream().noneMatch(known -> known.key().equals(room.key()))) {
                banners.add(banner(BannerKind.ROOM_MISSING, room.name()));
            } else if (offline(room.key())) {
                banners.add(banner(BannerKind.ROOM_OFFLINE, room.name()));
            }
        });
        if (catalogue != null) {
            Set<String> offered = catalogue.favourites().stream().filter(CatalogueService::offered)
                .map(SonosCatalogue.Favourite::key).collect(Collectors.toSet());
            Stream.of(settings.wakeFavourite(), settings.sleepFavourite()).filter(Objects::nonNull)
                .filter(favourite -> !offered.contains(favourite.key()))
                .forEach(favourite -> banners.add(banner(BannerKind.FAVOURITE_MISSING, favourite.name())));
        }
    }

    private boolean offline(String room) {
        return followers.view(ServiceName.SONOS).resource("rooms/" + room).map(ResourceState::reported)
            .map(reported -> reported.gone() || Boolean.FALSE.equals(reported.online()))
            .orElse(false);
    }

    private void hue(SettingsView settings, Set<LiveState.Banner> banners) {
        if (followers.unreachable(ServiceName.HUE)) {
            banners.add(banner(BannerKind.HUE_UNREACHABLE, null));
        }
        catalogues.lastHue().ifPresent(catalogue -> {
            Set<String> known = resources(catalogue);
            settings.hueGroups().stream().filter(group -> !known.contains(group.resource()))
                .forEach(group -> banners.add(banner(BannerKind.LIGHT_MISSING, group.name())));
        });
    }

    private static Set<String> resources(HueCatalogue catalogue) {
        return Stream.concat(
            catalogue.rooms().stream().map(room -> "rooms/" + room.key()),
            catalogue.zones().stream().map(zone -> "zones/" + zone.key())).collect(Collectors.toSet());
    }
}
