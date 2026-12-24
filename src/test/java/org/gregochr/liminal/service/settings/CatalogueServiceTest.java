package org.gregochr.liminal.service.settings;

import org.gregochr.liminal.homecontrol.HomeControlHue;
import org.gregochr.liminal.homecontrol.HomeControlSonos;
import org.gregochr.liminal.service.ServiceName;
import org.gregochr.liminal.support.Catalogues;
import org.junit.jupiter.api.Test;

import java.util.ArrayDeque;
import java.util.List;
import java.util.Optional;
import java.util.Queue;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class CatalogueServiceTest {

    private final HomeControlSonos sonos = mock(HomeControlSonos.class);
    private final HomeControlHue hue = mock(HomeControlHue.class);
    private final Queue<Runnable> queued = new ArrayDeque<>();
    private final CatalogueService service = new CatalogueService(sonos, hue, queued::add);

    private void runQueued() {
        Runnable next;
        while ((next = queued.poll()) != null) {
            next.run();
        }
    }

    @Test
    void showsRadioThatCanBePlayedAndWhichRoomsAZoneExcludes() {
        when(sonos.catalogue()).thenReturn(Optional.of(Catalogues.sonos()));
        when(hue.catalogue()).thenReturn(Optional.of(Catalogues.hue()));

        CatalogueView view = service.view();

        assertThat(view.sonos().available()).isTrue();
        assertThat(view.sonos().rooms()).containsExactly(new CatalogueView.Room("atrium", "Atrium", 60, true),
            new CatalogueView.Room("gallery", "Gallery", null, false));
        assertThat(view.sonos().favourites()).extracting(CatalogueView.Favourite::key)
            .containsExactly("birdsong", "rainfall");
        assertThat(view.hue().rooms()).extracting(CatalogueView.HueRoom::resource)
            .containsExactly("rooms/atrium", "rooms/gallery");
        assertThat(view.hue().zones()).containsExactly(
            new CatalogueView.Zone("zones/downstairs", "Downstairs", true, List.of("rooms/atrium")));
    }

    @Test
    void aServiceThatDoesNotAnswerIsShownAsUnavailableAndEmpty() {
        when(sonos.catalogue()).thenReturn(Optional.empty());
        when(hue.catalogue()).thenReturn(Optional.empty());

        CatalogueView view = service.view();

        assertThat(view.sonos()).isEqualTo(new CatalogueView.Sonos(false, List.of(), List.of()));
        assertThat(view.hue()).isEqualTo(new CatalogueView.Hue(false, List.of(), List.of()));
    }

    @Test
    void isReadUntilAReadSucceedsAndThenNotAgain() {
        when(sonos.catalogue()).thenReturn(Optional.empty(), Optional.of(Catalogues.sonos()));
        when(hue.catalogue()).thenReturn(Optional.of(Catalogues.hue()));

        service.refreshStale();
        runQueued();
        assertThat(service.lastSonos()).isEmpty();
        service.refreshStale();
        runQueued();
        service.refreshStale();
        runQueued();

        assertThat(service.lastSonos()).contains(Catalogues.sonos());
        assertThat(service.lastHue()).contains(Catalogues.hue());
        verify(sonos, times(2)).catalogue();
        verify(hue, times(1)).catalogue();
    }

    @Test
    void aChangeIsReadAgainAndAFailedReadKeepsTheLastOne() {
        when(sonos.catalogue()).thenReturn(Optional.of(Catalogues.sonos())).thenThrow(new IllegalStateException())
            .thenReturn(Optional.of(Catalogues.sonos()));

        service.changed(ServiceName.SONOS);
        runQueued();
        service.changed(ServiceName.SONOS);
        runQueued();
        assertThat(service.lastSonos()).contains(Catalogues.sonos());
        service.changed(ServiceName.SONOS);
        runQueued();

        verify(sonos, times(3)).catalogue();
        verifyNoInteractions(hue);
    }

    @Test
    void oneReadAtATimeAndNewsDuringOneMakesAnother() {
        when(hue.catalogue()).thenAnswer(call -> {
            service.changed(ServiceName.HUE);
            return Optional.of(Catalogues.hue());
        }).thenReturn(Optional.of(Catalogues.hue()));

        service.changed(ServiceName.HUE);
        service.changed(ServiceName.HUE);
        assertThat(queued).hasSize(1);
        runQueued();
        service.refreshStale();
        runQueued();

        verify(hue, times(2)).catalogue();
    }
}
