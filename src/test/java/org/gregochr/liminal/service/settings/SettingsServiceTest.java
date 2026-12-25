package org.gregochr.liminal.service.settings;

import org.gregochr.liminal.homecontrol.HomeControlHue;
import org.gregochr.liminal.homecontrol.HomeControlSonos;
import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.model.Role;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.FieldsException;
import org.gregochr.liminal.service.UnavailableException;
import org.gregochr.liminal.support.Catalogues;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** Saving and reading settings against a real database. */
@DataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class SettingsServiceTest {

    @Autowired private PlaybackConfigRepository configs;
    @Autowired private UserRepository users;
    @Autowired private PlatformTransactionManager manager;

    private final HomeControlSonos sonos = mock(HomeControlSonos.class);
    private final HomeControlHue hue = mock(HomeControlHue.class);
    private SettingsService service;
    private long userId;

    private final java.util.List<Long> told = new java.util.ArrayList<>();

    @BeforeEach
    void setUp() {
        service = new SettingsService(configs, users, new CatalogueService(sonos, hue, Runnable::run), told::add,
            manager);
        userId = users.save(User.builder().username("sam").displayName("Sam").passwordHash("x").role(Role.USER)
            .build()).getId();
    }

    @AfterEach
    void tidy() {
        configs.deleteAll();
        users.deleteAll();
    }

    private void servicesUp() {
        when(sonos.catalogue()).thenReturn(Optional.of(Catalogues.sonos()));
        when(hue.catalogue()).thenReturn(Optional.of(Catalogues.hue()));
    }

    private static SettingsRequest.Ref ref(String key) {
        return key == null ? null : new SettingsRequest.Ref(key);
    }

    private static List<SettingsRequest.Ref> rooms(String... keys) {
        return Arrays.stream(keys).map(SettingsRequest.Ref::new).toList();
    }

    private static List<SettingsRequest.GroupRef> groups(String... resources) {
        return Arrays.stream(resources).map(SettingsRequest.GroupRef::new).toList();
    }

    private static SettingsRequest request(List<SettingsRequest.Ref> rooms, String wake, String sleep, int minutes,
            List<SettingsRequest.GroupRef> groups) {
        return new SettingsRequest(true, rooms, ref(wake), ref(sleep), minutes, "linear", true, groups);
    }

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
    void aNewRoomThatCannotBeCheckedSavesNothing() {
        when(sonos.catalogue()).thenReturn(Optional.empty());

        UnavailableException refused = catchThrowableOfType(UnavailableException.class,
            () -> service.save(userId, request(rooms("atrium"), null, null, 20, groups())));

        assertThat(refused).hasMessageContaining("nothing was saved");
        assertThat(configs.findByUserId(userId)).isEmpty();
    }

    @Test
    void aNewLightThatCannotBeCheckedSavesNothing() {
        when(hue.catalogue()).thenReturn(Optional.empty());

        UnavailableException refused = catchThrowableOfType(UnavailableException.class,
            () -> service.save(userId, request(rooms(), null, null, 20, groups("rooms/atrium"))));

        assertThat(refused).hasMessageContaining("Hue");
        assertThat(configs.findByUserId(userId)).isEmpty();
    }

    static Stream<org.junit.jupiter.params.provider.Arguments> refusedChoices() {
        return Stream.of(
            org.junit.jupiter.params.provider.Arguments.of("sonosRooms",
                request(rooms("cellar"), null, null, 20, groups())),
            org.junit.jupiter.params.provider.Arguments.of("wakeFavourite",
                request(rooms(), "nothing", null, 20, groups())),
            org.junit.jupiter.params.provider.Arguments.of("wakeFavourite",
                request(rooms(), "mixtape", null, 20, groups())),
            org.junit.jupiter.params.provider.Arguments.of("sleepFavourite",
                request(rooms(), null, "silent", 20, groups())),
            org.junit.jupiter.params.provider.Arguments.of("hueGroups",
                request(rooms(), null, null, 20, groups("rooms/cellar"))),
            org.junit.jupiter.params.provider.Arguments.of("hueGroups",
                request(rooms(), null, null, 20, groups("zones/downstairs", "rooms/atrium"))));
    }

    @ParameterizedTest
    @MethodSource("refusedChoices")
    void aChoiceTheCatalogueDoesNotOfferIsRefused(String field, SettingsRequest request) {
        servicesUp();

        FieldsException refused = catchThrowableOfType(FieldsException.class, () -> service.save(userId, request));

        assertThat(refused.fields()).containsOnlyKeys(field);
        assertThat(configs.findByUserId(userId)).isEmpty();
    }

    @Test
    void aZoneAndOneOfItsRoomsAreRefusedByName() {
        servicesUp();
        service.save(userId, request(rooms(), null, null, 20, groups("rooms/atrium")));

        FieldsException refused = catchThrowableOfType(FieldsException.class, () -> service.save(userId,
            request(rooms(), null, null, 20, groups("rooms/atrium", "zones/downstairs"))));

        assertThat(refused.fields()).containsEntry("hueGroups",
            "Downstairs already includes Atrium. Choose one of them.");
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

    static Stream<org.junit.jupiter.params.provider.Arguments> malformed() {
        List<SettingsRequest.Ref> many = new ArrayList<>();
        for (int i = 0; i <= SettingsShape.MOST_CHOICES; i++) {
            many.add(new SettingsRequest.Ref("r" + i));
        }
        List<SettingsRequest.Ref> withNull = new ArrayList<>();
        withNull.add(null);
        return Stream.of(
            of("sonosEnabled", new SettingsRequest(null, rooms(), null, null, 20, "linear", true, groups())),
            of("hueEnabled", new SettingsRequest(true, rooms(), null, null, 20, "linear", null, groups())),
            of("sleepMinutes", new SettingsRequest(true, rooms(), null, null, null, "linear", true, groups())),
            of("sleepMinutes", request(rooms(), null, null, 4, groups())),
            of("sleepMinutes", request(rooms(), null, null, 91, groups())),
            of("sleepCurve", new SettingsRequest(true, rooms(), null, null, 20, "steep", true, groups())),
            of("sleepCurve", new SettingsRequest(true, rooms(), null, null, 20, null, true, groups())),
            of("sonosRooms", request(null, null, null, 20, groups())),
            of("sonosRooms", request(many, null, null, 20, groups())),
            of("sonosRooms", request(withNull, null, null, 20, groups())),
            of("sonosRooms", request(rooms("Not A Key"), null, null, 20, groups())),
            of("sonosRooms", request(rooms("atrium", "atrium"), null, null, 20, groups())),
            of("hueGroups", request(rooms(), null, null, 20, null)),
            of("hueGroups", request(rooms(), null, null, 20, groups("lights/atrium"))),
            of("wakeFavourite", request(rooms(), "No", null, 20, groups())),
            of("sleepFavourite", new SettingsRequest(true, rooms(), null, new SettingsRequest.Ref(null), 20,
                "linear", true, groups())));
    }

    private static org.junit.jupiter.params.provider.Arguments of(String field, SettingsRequest request) {
        return org.junit.jupiter.params.provider.Arguments.of(field, request);
    }

    @ParameterizedTest
    @MethodSource("malformed")
    void aMalformedRequestIsRefusedWithoutAskingAnyService(String field, SettingsRequest request) {
        FieldsException refused = catchThrowableOfType(FieldsException.class, () -> service.save(userId, request));

        assertThat(refused.fields()).containsOnlyKeys(field);
        verifyNoInteractions(sonos, hue);
    }

    @Test
    void theLimitsOfTheSleepAreAccepted() {
        assertThat(service.save(userId, request(rooms(), null, null, 5, groups())).sleepMinutes()).isEqualTo(5);
        assertThat(service.save(userId, request(rooms(), null, null, 90, groups())).sleepMinutes()).isEqualTo(90);
        assertThat(configs.findByUserId(userId).map(PlaybackConfig::getSleepMinutes)).contains(90);
    }

    @Test
    void whetherSonosIsUsedIsSaved() {
        service.save(userId, new SettingsRequest(false, List.of(), null, null, 45, "linear", false, List.of()));
        assertThat(service.get(userId).sonosEnabled()).isFalse();

        service.save(userId, new SettingsRequest(true, List.of(), null, null, 45, "linear", false, List.of()));
        assertThat(service.get(userId).sonosEnabled()).isTrue();
    }

    @Test
    void aRoomAddedToAZoneSavedEarlierIsRefused() {
        servicesUp();
        service.save(userId, request(rooms(), null, null, 20, groups("zones/downstairs")));

        FieldsException refused = catchThrowableOfType(FieldsException.class, () -> service.save(userId,
            request(rooms(), null, null, 20, groups("zones/downstairs", "rooms/atrium"))));

        assertThat(refused.fields()).containsOnlyKeys("hueGroups");
    }

    @Test
    void anEmptyEntryAmongTheLightsIsAFaultOfThatFieldNotOfTheServer() {
        FieldsException refused = catchThrowableOfType(FieldsException.class, () -> service.save(userId,
            request(rooms(), null, null, 20, Arrays.asList((SettingsRequest.GroupRef) null))));

        assertThat(refused.fields()).containsOnlyKeys("hueGroups");
    }

    @Test
    void asManyRoomsAsAreAllowedAreNotRefusedForTheirNumber() {
        String[] many = java.util.stream.IntStream.range(0, SettingsShape.MOST_CHOICES)
            .mapToObj(i -> "r" + i).toArray(String[]::new);
        when(sonos.catalogue()).thenReturn(Optional.of(new org.gregochr.liminal.homecontrol.SonosCatalogue(
            Arrays.stream(many).map(key -> Catalogues.room(key, key)).toList(), List.of())));

        SettingsView saved = service.save(userId, request(rooms(many), null, null, 20, groups()));

        assertThat(saved.sonosRooms()).hasSize(SettingsShape.MOST_CHOICES);
    }
}
