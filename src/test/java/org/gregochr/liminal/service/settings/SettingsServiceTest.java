package org.gregochr.liminal.service.settings;

import org.gregochr.liminal.homecontrol.SonosCatalogue;
import org.gregochr.liminal.service.FieldsException;
import org.gregochr.liminal.support.Catalogues;
import org.junit.jupiter.api.Test;
import java.util.List;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Saving and reading settings. */
class SettingsServiceTest extends SettingsServiceFixture {

    @Test
    void withNothingSavedTheDefaultsAreShown() {
        SettingsView view = service.get(userId);

        assertThat(view).isEqualTo(new SettingsView(true, List.of(), null, null, 35, "logarithmic", false, List.of()));
        verifyNoInteractions(sonos, hue);
    }

    @Test
    void aSaveIsToldToTheUsersScreens() {
        service.save(userId, new SettingsRequest(false, java.util.List.of(), null, null, 45, "linear", false,
            java.util.List.of()));

        assertThat(told).containsExactly(userId);
    }

    @Test
    void savesTheWholeWithTheCataloguesNamesInTheOrderGiven() {
        servicesUp();

        SettingsView saved = service.save(userId, request(rooms("gallery", "atrium"), "birdsong", "rainfall", 20,
            groups("zones/downstairs", "rooms/gallery")));

        SettingsView expected = new SettingsView(true,
            List.of(new SettingsView.Room("gallery", "Gallery"), new SettingsView.Room("atrium", "Atrium")),
            new SettingsView.Favourite("birdsong", "Birdsong FM"),
            new SettingsView.Favourite("rainfall", "Rainfall FM"), 20, "linear", true,
            List.of(new SettingsView.Group("zones/downstairs", "Downstairs"),
                new SettingsView.Group("rooms/gallery", "Gallery")));
        assertThat(saved).isEqualTo(expected);
        assertThat(service.get(userId)).isEqualTo(expected);
    }

    @Test
    void whatIsUnchangedIsNotCheckedSoItCanBeSavedWhileTheServicesAreDown() {
        servicesUp();
        service.save(userId, request(rooms("atrium"), "birdsong", null, 20, groups("rooms/atrium")));
        when(sonos.catalogue()).thenReturn(Optional.empty());
        when(hue.catalogue()).thenReturn(Optional.empty());

        SettingsView saved = service.save(userId,
            request(rooms("atrium"), "birdsong", null, 45, groups("rooms/atrium")));

        assertThat(saved.sleepMinutes()).isEqualTo(45);
        assertThat(saved.sonosRooms()).containsExactly(new SettingsView.Room("atrium", "Atrium"));
        assertThat(saved.wakeFavourite()).isEqualTo(new SettingsView.Favourite("birdsong", "Birdsong FM"));
        assertThat(saved.sleepFavourite()).isNull();
        assertThat(saved.hueGroups()).containsExactly(new SettingsView.Group("rooms/atrium", "Atrium"));
    }

    @Test
    void choicesCanBeRemovedWhileTheServicesAreDown() {
        servicesUp();
        service.save(userId, request(rooms("atrium", "gallery"), "birdsong", "rainfall", 20,
            groups("rooms/atrium")));
        when(sonos.catalogue()).thenReturn(Optional.empty());
        when(hue.catalogue()).thenReturn(Optional.empty());

        SettingsView saved = service.save(userId, request(rooms("gallery"), null, null, 20, groups()));

        assertThat(saved.sonosRooms()).containsExactly(new SettingsView.Room("gallery", "Gallery"));
        assertThat(saved.wakeFavourite()).isNull();
        assertThat(saved.sleepFavourite()).isNull();
        assertThat(saved.hueGroups()).isEmpty();
    }

    @Test
    void aFavouriteSavedEarlierKeepsItsPlaceWhenItIsNoLongerOffered() {
        servicesUp();
        service.save(userId, request(rooms(), "birdsong", null, 20, groups()));
        when(sonos.catalogue()).thenReturn(Optional.of(new org.gregochr.liminal.homecontrol.SonosCatalogue(
            Catalogues.sonos().rooms(), List.of())));

        SettingsView saved = service.save(userId, request(rooms("atrium"), "birdsong", null, 20, groups()));

        assertThat(saved.wakeFavourite()).isEqualTo(new SettingsView.Favourite("birdsong", "Birdsong FM"));
    }

    @Test
    void whatWasSavedKeepsItsNameAndPlaceWhenTheCatalogueHasChangedSince() {
        servicesUp();
        service.save(userId, request(rooms("atrium"), null, null, 20, groups("zones/downstairs")));
        when(hue.catalogue()).thenReturn(Optional.of(new org.gregochr.liminal.homecontrol.HueCatalogue(
            List.of(Catalogues.group("downstairs_room", "Lower", "l2"), Catalogues.group("atrium", "Atrium", "l1")),
            List.of())));
        when(sonos.catalogue()).thenReturn(Optional.of(new org.gregochr.liminal.homecontrol.SonosCatalogue(
            List.of(Catalogues.room("gallery", "Gallery")), List.of())));

        SettingsView saved = service.save(userId,
            request(rooms("atrium", "gallery"), null, null, 20, groups("zones/downstairs", "rooms/atrium")));

        assertThat(saved.sonosRooms()).extracting(SettingsView.Room::name).containsExactly("Atrium", "Gallery");
        assertThat(saved.hueGroups()).extracting(SettingsView.Group::name).containsExactly("Downstairs", "Atrium");
    }

    @Test
    void anOverlapThatIsAlreadySavedDoesNotStopAnotherChoiceBeingAdded() {
        when(hue.catalogue()).thenReturn(Optional.of(new org.gregochr.liminal.homecontrol.HueCatalogue(
            List.of(Catalogues.group("atrium", "Atrium", "l1"), Catalogues.group("gallery", "Gallery", "l3")),
            List.of(Catalogues.group("downstairs", "Downstairs", "l9")))));
        service.save(userId, request(rooms(), null, null, 20, groups("rooms/atrium", "zones/downstairs")));
        when(hue.catalogue()).thenReturn(Optional.of(Catalogues.hue()));

        SettingsView saved = service.save(userId,
            request(rooms(), null, null, 20, groups("rooms/atrium", "zones/downstairs", "rooms/gallery")));

        assertThat(saved.hueGroups()).hasSize(3);
    }

    @Test
    void aSavedFavouriteCanBeSwappedForAnotherThatIsOffered() {
        servicesUp();
        service.save(userId, request(rooms(), "birdsong", "birdsong", 20, groups()));

        SettingsView saved = service.save(userId, request(rooms(), "rainfall", "birdsong", 20, groups()));

        assertThat(saved.wakeFavourite()).isEqualTo(new SettingsView.Favourite("rainfall", "Rainfall FM"));
        assertThat(saved.sleepFavourite()).isEqualTo(new SettingsView.Favourite("birdsong", "Birdsong FM"));
    }

    @Test
    void whetherSonosIsUsedIsSaved() {
        service.save(userId, new SettingsRequest(false, List.of(), null, null, 45, "linear", false, List.of()));
        assertThat(service.get(userId).sonosEnabled()).isFalse();

        service.save(userId, new SettingsRequest(true, List.of(), null, null, 45, "linear", false, List.of()));
        assertThat(service.get(userId).sonosEnabled()).isTrue();
    }

    @Test
    void bothFavouritesKeptAreNotCheckedAndTheLogarithmicCurveIsTaken() {
        servicesUp();
        service.save(userId, request(rooms(), "birdsong", "rainfall", 20, groups()));
        when(sonos.catalogue()).thenReturn(Optional.empty());

        SettingsView saved = service.save(userId, new SettingsRequest(true, rooms(), ref("birdsong"),
            ref("rainfall"), 20, "logarithmic", true, groups()));

        assertThat(saved.sleepCurve()).isEqualTo("logarithmic");
        assertThat(saved.sleepFavourite()).isEqualTo(new SettingsView.Favourite("rainfall", "Rainfall FM"));
        assertThat(saved.wakeFavourite()).isEqualTo(new SettingsView.Favourite("birdsong", "Birdsong FM"));
    }

    @Test
    void changingASavedFavouriteToOneThatCannotBePlayedIsRefused() {
        servicesUp();
        service.save(userId, request(rooms(), "birdsong", null, 20, groups()));
        SettingsRequest unplayable = request(rooms(), "mixtape", null, 20, groups());

        FieldsException refused = catchThrowableOfType(FieldsException.class,
            () -> service.save(userId, unplayable));

        assertThat(refused.fields()).containsOnlyKeys("wakeFavourite");
    }

    @Test
    void aFavouriteKeptTakesTheNameItHasNow() {
        servicesUp();
        service.save(userId, request(rooms(), "birdsong", null, 20, groups()));
        when(sonos.catalogue()).thenReturn(Optional.of(new SonosCatalogue(Catalogues.sonos().rooms(),
            Catalogues.sonos().favourites().stream().map(favourite -> "birdsong".equals(favourite.key())
                ? new SonosCatalogue.Favourite(favourite.key(), favourite.id(), "Dawn FM", favourite.type(),
                    favourite.playable(), favourite.pinned())
                : favourite).toList())));

        SettingsView saved = service.save(userId, request(rooms("atrium"), "birdsong", null, 20, groups()));

        assertThat(saved.wakeFavourite().name()).isEqualTo("Dawn FM");
    }
}
