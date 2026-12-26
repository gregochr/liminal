package org.gregochr.liminal.service.settings;

import org.gregochr.liminal.homecontrol.HomeControlHue;
import org.gregochr.liminal.homecontrol.HomeControlSonos;
import org.gregochr.liminal.model.Role;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.repository.PlaybackConfigRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.support.Catalogues;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Settings against a real database, with the two services stood in for. */
@DataJpaTest
@Transactional(propagation = Propagation.NOT_SUPPORTED)
abstract class SettingsServiceFixture {

    @Autowired PlaybackConfigRepository configs;
    @Autowired UserRepository users;
    @Autowired PlatformTransactionManager manager;

    final HomeControlSonos sonos = mock(HomeControlSonos.class);
    final HomeControlHue hue = mock(HomeControlHue.class);
    SettingsService service;
    long userId;

    final java.util.List<Long> told = new java.util.ArrayList<>();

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

    void servicesUp() {
        when(sonos.catalogue()).thenReturn(Optional.of(Catalogues.sonos()));
        when(hue.catalogue()).thenReturn(Optional.of(Catalogues.hue()));
    }

    static SettingsRequest.Ref ref(String key) {
        return key == null ? null : new SettingsRequest.Ref(key);
    }

    static List<SettingsRequest.Ref> rooms(String... keys) {
        return Arrays.stream(keys).map(SettingsRequest.Ref::new).toList();
    }

    static List<SettingsRequest.GroupRef> groups(String... resources) {
        return Arrays.stream(resources).map(SettingsRequest.GroupRef::new).toList();
    }

    static SettingsRequest request(List<SettingsRequest.Ref> rooms, String wake, String sleep, int minutes,
            List<SettingsRequest.GroupRef> groups) {
        return new SettingsRequest(true, rooms, ref(wake), ref(sleep), minutes, "linear", true, groups);
    }
}
