package org.gregochr.liminal.properties;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;

import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.StandardEnvironment;
import org.springframework.core.io.ClassPathResource;

/** Where the home-control services are, as configuration sets it. */
class HomeControlPropertiesTest {

    @Configuration(proxyBeanMethods = false)
    @EnableConfigurationProperties(HomeControlProperties.class)
    static class Binding {
    }

    private final ApplicationContextRunner context = new ApplicationContextRunner()
        .withUserConfiguration(Binding.class);

    /** The shipped files bound as the app binds them, a later one under an earlier, with no variable set. */
    private static HomeControlProperties shipped(String... files) throws IOException {
        StandardEnvironment environment = new StandardEnvironment();
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_ENVIRONMENT_PROPERTY_SOURCE_NAME);
        environment.getPropertySources().remove(StandardEnvironment.SYSTEM_PROPERTIES_PROPERTY_SOURCE_NAME);
        for (String file : files) {
            new YamlPropertySourceLoader().load(file, new ClassPathResource(file))
                .forEach(environment.getPropertySources()::addLast);
        }
        return Binder.get(environment).bindOrCreate("home-control", HomeControlProperties.class);
    }

    @Test
    void theDefaultsAreTheServicesOnThisMachine() throws IOException {
        HomeControlProperties properties = shipped("application.yml");

        assertThat(properties.getSonosUrl()).isEqualTo(URI.create("http://127.0.0.1:8781"));
        assertThat(properties.getHueUrl()).isEqualTo(URI.create("http://127.0.0.1:8782"));
    }

    @Test
    void underProdAnUnsetAddressIsNoAddressSoThatTheAppRefusesToStart() throws IOException {
        HomeControlProperties properties = shipped("application-prod.yml", "application.yml");

        assertThat(properties.getSonosUrl()).isNull();
        assertThat(properties.getHueUrl()).isNull();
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
