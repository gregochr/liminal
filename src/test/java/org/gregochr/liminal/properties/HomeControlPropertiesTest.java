package org.gregochr.liminal.properties;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;

/** Where the home-control services are, as configuration sets it. */
class HomeControlPropertiesTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(HomeControlProperties.class)
    static class Binding {
    }

    private final ApplicationContextRunner context = new ApplicationContextRunner()
        .withUserConfiguration(Binding.class);

    @Test
    void theDefaultsAreTheServicesOnThisMachine() {
        context.run(app -> {
            HomeControlProperties properties = app.getBean(HomeControlProperties.class);
            assertThat(properties.getSonosUrl()).isEqualTo(URI.create("http://127.0.0.1:8781"));
            assertThat(properties.getHueUrl()).isEqualTo(URI.create("http://127.0.0.1:8782"));
        });
    }

    @Test
    void bothAddressesCanBeSet() {
        context.withPropertyValues("home-control.sonos-url=http://192.0.2.10:8781",
            "home-control.hue-url=http://192.0.2.11:8782").run(app -> {
                HomeControlProperties properties = app.getBean(HomeControlProperties.class);
                assertThat(properties.getSonosUrl()).isEqualTo(URI.create("http://192.0.2.10:8781"));
                assertThat(properties.getHueUrl()).isEqualTo(URI.create("http://192.0.2.11:8782"));
            });
    }
}
