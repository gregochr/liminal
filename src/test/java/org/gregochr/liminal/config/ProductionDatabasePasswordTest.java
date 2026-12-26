package org.gregochr.liminal.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ProductionDatabasePasswordTest {

    private static MockEnvironment profile(String name) {
        MockEnvironment environment = new MockEnvironment();
        environment.setActiveProfiles(name);
        return environment;
    }

    private static MockEnvironment given(String profile, String value) {
        return profile(profile).withProperty("spring.datasource.password", value);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void productionRefusesToStartWithoutOne(String password) {
        assertThatThrownBy(() -> new ProductionDatabasePassword(given("prod", password)))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("DB_PASSWORD is not set");
    }

    @Test
    void productionRefusesToStartWhenNoneIsConfigured() {
        assertThatThrownBy(() -> new ProductionDatabasePassword(profile("prod")))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("DB_PASSWORD is not set");
    }

    @Test
    void productionRefusesTheOldPublicDefault() {
        assertThatThrownBy(() -> new ProductionDatabasePassword(given("prod", "liminal")))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("old default");
    }

    @Test
    void productionStartsOnAnyOther() {
        assertThatCode(() -> new ProductionDatabasePassword(given("prod", "a-random-value")))
            .doesNotThrowAnyException();
    }

    @Test
    void developmentIsNotHeldToIt() {
        assertThatCode(() -> new ProductionDatabasePassword(profile("test"))).doesNotThrowAnyException();
    }
}
