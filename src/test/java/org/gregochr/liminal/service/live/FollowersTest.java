package org.gregochr.liminal.service.live;

import org.gregochr.liminal.homecontrol.FollowedState;
import org.gregochr.liminal.homecontrol.HomeControlEvents;
import org.gregochr.liminal.homecontrol.ResourceState;
import org.gregochr.liminal.homecontrol.WireStates;
import org.gregochr.liminal.service.ServiceName;
import org.gregochr.liminal.service.settings.CatalogueService;
import org.gregochr.liminal.support.MutableClock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

import java.time.Duration;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class FollowersTest {

    private final HomeControlEvents sonos = mock(HomeControlEvents.class);
    private final HomeControlEvents hue = mock(HomeControlEvents.class);
    private final MutableClock clock = new MutableClock();
    private final Followers followers = new Followers(sonos, hue, clock);

    @Test
    void startsAndClosesBoth() {
        followers.start();
        followers.close();

        verify(sonos).start();
        verify(hue).start();
        verify(sonos).close();
        verify(hue).close();
    }

    @Test
    void aServiceIsUnreachableAfterHalfAMinuteOutOfReach() {
        when(hue.connected()).thenReturn(true);
        followers.watch();
        clock.advance(Duration.ofSeconds(29));
        assertThat(followers.unreachable(ServiceName.SONOS)).isFalse();
        clock.advance(Duration.ofSeconds(1));
        assertThat(followers.unreachable(ServiceName.SONOS)).isTrue();
        assertThat(followers.unreachable(ServiceName.HUE)).isFalse();

        when(sonos.connected()).thenReturn(true);
        assertThat(followers.unreachable(ServiceName.SONOS)).isFalse();
        when(sonos.connected()).thenReturn(false);
        assertThat(followers.unreachable(ServiceName.SONOS)).isFalse();
    }

    @Test
    void theViewIsTheFollowers() {
        FollowedState view = new FollowedState("e", Map.of());
        when(hue.view()).thenReturn(view);

        assertThat(followers.view(ServiceName.HUE)).isSameAs(view);
    }

    @Test
    void asnapshotOrAChangedCatalogueHasItReadAgain() {
        CatalogueService catalogues = mock(CatalogueService.class);
        FollowerListener listener = new FollowerListener(ServiceName.HUE, catalogues);

        listener.onSnapshot(Map.of());
        listener.onCatalogueChanged();

        verify(catalogues, times(2)).changed(ServiceName.HUE);
    }

    @ParameterizedTest
    @ValueSource(strings = {"rooms/lounge", "household/home", "bridge/home"})
    void aStateThatOnlySaysWhatIsNotKnownAsksForNoCatalogue(String resource) {
        CatalogueService catalogues = mock(CatalogueService.class);
        FollowerListener listener = new FollowerListener(ServiceName.SONOS, catalogues);
        ResourceState state = WireStates.resource(
            new ObjectMapper().readTree("{\"reported\":{\"online\":true,\"unknown\":[\"online\"]}}"));

        listener.onState(resource, state);

        verifyNoInteractions(catalogues);
    }

    @Test
    void aTickWatchesReadsWhatIsDueAndResendsPictures() {
        Followers watched = mock(Followers.class);
        CatalogueService catalogues = mock(CatalogueService.class);
        LiveEvents live = mock(LiveEvents.class);

        new Tick(watched, catalogues, live).run();

        verify(watched).watch();
        verify(catalogues).refreshStale();
        verify(live).changedAll();
    }
}
