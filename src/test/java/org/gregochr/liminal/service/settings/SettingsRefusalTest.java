package org.gregochr.liminal.service.settings;

import org.gregochr.liminal.model.PlaybackConfig;
import org.gregochr.liminal.service.FieldsException;
import org.gregochr.liminal.service.UnavailableException;
import org.gregochr.liminal.support.Catalogues;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** What a save refuses, saving nothing. */
class SettingsRefusalTest extends SettingsServiceFixture {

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

    private static org.junit.jupiter.params.provider.Arguments of(String field, SettingsRequest request) {
        return org.junit.jupiter.params.provider.Arguments.of(field, request);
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
