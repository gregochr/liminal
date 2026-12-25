package org.gregochr.liminal.service.live;

import org.gregochr.liminal.homecontrol.FollowedState;
import org.gregochr.liminal.homecontrol.Reported;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.gregochr.liminal.service.ServiceName;
import org.gregochr.liminal.service.push.NotificationService;
import org.gregochr.liminal.service.settings.CatalogueService;
import org.gregochr.liminal.service.settings.SettingsView;
import org.gregochr.liminal.support.Catalogues;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class BannersTest {

    private final Followers followers = mock(Followers.class);
    private final CatalogueService catalogues = mock(CatalogueService.class);
    private final NotificationService notifications = mock(NotificationService.class);
    private final Banners banners = new Banners(followers, catalogues, notifications);

    private static SettingsView settings(boolean sonos, List<String> rooms, String wake, String sleep, boolean hue,
            List<String> groups) {
        return new SettingsView(sonos,
            rooms.stream().map(key -> new SettingsView.Room(key, "name of " + key)).toList(),
            wake == null ? null : new SettingsView.Favourite(wake, "name of " + wake),
            sleep == null ? null : new SettingsView.Favourite(sleep, "name of " + sleep), 35, "linear", hue,
            groups.stream().map(resource -> new SettingsView.Group(resource, "name of " + resource)).toList());
    }

    private void read() {
        when(catalogues.lastSonos()).thenReturn(Optional.of(Catalogues.sonos()));
        when(catalogues.lastHue()).thenReturn(Optional.of(Catalogues.hue()));
        when(followers.view(ServiceName.SONOS)).thenReturn(new FollowedState("e", Map.of()));
    }

    private static LiveState.Banner banner(BannerKind kind, String name) {
        return new LiveState.Banner(kind, name);
    }

    private static ResourceState room(Boolean online, boolean gone) {
        Reported reported = mock(Reported.class);
        when(reported.online()).thenReturn(online);
        when(reported.gone()).thenReturn(gone);
        return new ResourceState(reported, null, null);
    }

    @Test
    void thereIsNothingToSayWhenAllIsWell() {
        read();
        when(notifications.canAlert(1)).thenReturn(true);

        assertThat(banners.of(1, settings(true, List.of("atrium"), "birdsong", "rainfall", true,
            List.of("rooms/atrium", "zones/downstairs")), true)).isEmpty();
    }

    @Test
    void saysWhatIsMissingFromTheLastCatalogues() {
        read();

        assertThat(banners.of(1, settings(true, List.of("cellar"), "mixtape", "gone", true,
            List.of("rooms/cellar", "zones/attic")), false)).containsExactly(
                banner(BannerKind.ROOM_MISSING, "name of cellar"),
                banner(BannerKind.FAVOURITE_MISSING, "name of mixtape"),
                banner(BannerKind.FAVOURITE_MISSING, "name of gone"),
                banner(BannerKind.LIGHT_MISSING, "name of rooms/cellar"),
                banner(BannerKind.LIGHT_MISSING, "name of zones/attic"));
    }

    @Test
    void nothingIsCalledMissingBeforeACatalogueHasBeenRead() {
        when(catalogues.lastSonos()).thenReturn(Optional.empty());
        when(catalogues.lastHue()).thenReturn(Optional.empty());
        when(followers.view(ServiceName.SONOS)).thenReturn(new FollowedState("e", Map.of()));

        assertThat(banners.of(1, settings(true, List.of("cellar"), "gone", null, true, List.of("rooms/cellar")),
            false)).isEmpty();
    }

    @Test
    void anOfflineOrVanishedRoomIsSaid() {
        read();
        ResourceState offline = room(false, false);
        ResourceState gone = room(true, true);
        ResourceState fine = room(null, false);
        when(followers.view(ServiceName.SONOS)).thenReturn(new FollowedState("e",
            Map.of("rooms/atrium", offline, "rooms/gallery", gone)));
        SettingsView chosen = settings(true, List.of("atrium", "gallery"), null, null, false, List.of());

        assertThat(banners.of(1, chosen, false)).containsExactly(
            banner(BannerKind.ROOM_OFFLINE, "name of atrium"), banner(BannerKind.ROOM_OFFLINE, "name of gallery"));
        when(followers.view(ServiceName.SONOS)).thenReturn(new FollowedState("e", Map.of("rooms/atrium", fine)));
        assertThat(banners.of(1, chosen, false)).isEmpty();
    }

    @Test
    void anUnreachableServiceIsSaidOnlyIfItIsSwitchedOn() {
        read();
        when(followers.unreachable(ServiceName.SONOS)).thenReturn(true);
        when(followers.unreachable(ServiceName.HUE)).thenReturn(true);

        assertThat(banners.of(1, settings(true, List.of(), null, null, true, List.of()), false)).containsExactly(
            banner(BannerKind.SONOS_UNREACHABLE, null), banner(BannerKind.HUE_UNREACHABLE, null));
        assertThat(banners.of(1, settings(false, List.of("cellar"), null, null, false, List.of("rooms/cellar")),
            false)).isEmpty();
    }

    @Test
    void whileAnAlarmIsOnAMissingChoiceOrNoDeviceIsSaid() {
        read();
        List<LiveState.Banner> expected = List.of(banner(BannerKind.NOT_SET_UP, null),
            banner(BannerKind.NO_ALERTS, null));

        assertThat(banners.of(1, settings(true, List.of(), "birdsong", null, false, List.of()), true))
            .isEqualTo(expected);
        assertThat(banners.of(1, settings(true, List.of("atrium"), null, null, false, List.of()), true))
            .isEqualTo(expected);
        assertThat(banners.of(1, settings(false, List.of(), null, null, true, List.of()), true)).isEqualTo(expected);
        assertThat(banners.of(1, settings(false, List.of(), null, null, false, List.of()), true)).isEqualTo(expected);
        assertThat(banners.of(1, settings(false, List.of(), null, null, true, List.of("rooms/atrium")), true))
            .containsExactly(banner(BannerKind.NO_ALERTS, null));
        assertThat(banners.of(1, settings(true, List.of(), null, null, false, List.of()), false)).isEmpty();
    }

    @Test
    void whatAStopGaveUpOnIsNamedAsThePersonKnowsIt() {
        read();

        assertThat(banners.stopFailed(List.of("sonos:atrium", "hue:rooms/gallery", "hue:zones/downstairs")))
            .containsExactly(banner(BannerKind.STOP_FAILED, "the Atrium speaker"),
                banner(BannerKind.STOP_FAILED, "the Gallery lights"),
                banner(BannerKind.STOP_FAILED, "the Downstairs lights"));
        assertThat(banners.stopFailed(List.of("sonos:attic", "hue:zones/loft")))
            .containsExactly(banner(BannerKind.STOP_FAILED, "the attic speaker"),
                banner(BannerKind.STOP_FAILED, "the loft lights"));
    }

    @Test
    void beforeAnyCatalogueIsReadTheKeyIsGiven() {
        assertThat(banners.stopFailed(List.of("sonos:atrium", "hue:rooms/gallery")))
            .containsExactly(banner(BannerKind.STOP_FAILED, "the atrium speaker"),
                banner(BannerKind.STOP_FAILED, "the gallery lights"));
    }

    @Test
    void aRoomsSpeakerAndLightsAreTwoFailuresAndOneTargetTwiceIsOne() {
        assertThat(banners.stopFailed(List.of("sonos:atrium", "hue:rooms/atrium", "sonos:atrium"))).containsExactly(
            banner(BannerKind.STOP_FAILED, "the atrium speaker"), banner(BannerKind.STOP_FAILED, "the atrium lights"));
    }

    @Test
    void anAlarmWithSoundAndLightsEachNeedsItsOwnChoices() {
        read();
        when(notifications.canAlert(1)).thenReturn(true);
        List<LiveState.Banner> notSetUp = List.of(banner(BannerKind.NOT_SET_UP, null));

        assertThat(banners.of(1, settings(true, List.of("atrium"), "birdsong", null, true, List.of()), true))
            .isEqualTo(notSetUp);
        assertThat(banners.of(1, settings(true, List.of(), "birdsong", null, true, List.of("rooms/atrium")), true))
            .isEqualTo(notSetUp);
        assertThat(banners.of(1, settings(true, List.of("atrium"), "birdsong", null, false, List.of()), true))
            .isEmpty();
    }
}
