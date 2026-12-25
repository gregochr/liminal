package org.gregochr.liminal.config;

import org.gregochr.liminal.properties.HomeControlProperties;
import org.gregochr.liminal.service.live.Followers;
import org.gregochr.liminal.service.settings.CatalogueService;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.GenericApplicationContext;

import java.net.URI;
import java.time.Clock;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

class AppConfigTest {

    private final AppConfig config = new AppConfig();

    private static HomeControlProperties urls(String sonos, String hue) {
        HomeControlProperties properties = new HomeControlProperties();
        properties.setSonosUrl(sonos == null ? null : URI.create(sonos));
        properties.setHueUrl(hue == null ? null : URI.create(hue));
        return properties;
    }

    @Test
    void refusesToStartWithoutAServiceAddressAndNamesTheVariable() {
        assertThatThrownBy(() -> config.homeControlSonos(urls("", null)))
            .isInstanceOf(IllegalStateException.class).hasMessageContaining("HOME_CONTROL_SONOS_URL");
        assertThatThrownBy(() -> config.homeControlHue(urls(null, null)))
            .hasMessageContaining("HOME_CONTROL_HUE_URL");
    }

    @Test
    void makesTheClientsFollowersClockAndExecutor() throws Exception {
        HomeControlProperties set = urls("http://127.0.0.1:1", "http://127.0.0.1:1");

        assertThat(config.homeControlSonos(set)).isNotNull();
        assertThat(config.homeControlHue(set)).isNotNull();
        assertThat(config.clock().getZone()).isEqualTo(Clock.systemUTC().getZone());
        try (Followers followers = config.followers(set, mock(CatalogueService.class), config.clock())) {
            assertThat(followers).isNotNull();
        }
        CompletableFuture<Boolean> virtual = new CompletableFuture<>();
        config.backgroundExecutor().execute(() -> virtual.complete(Thread.currentThread().isVirtual()));
        assertThat(virtual.get(5, TimeUnit.SECONDS)).isTrue();
    }

    @Test
    void exitingClosesTheContextAndHaltsWithAnError() throws Exception {
        GenericApplicationContext context = new GenericApplicationContext();
        context.refresh();
        CompletableFuture<Integer> halted = new CompletableFuture<>();

        AppConfig.exit(context, halted::complete).fail();

        assertThat(halted.get(5, TimeUnit.SECONDS)).isEqualTo(1);
        assertThat(context.isActive()).isFalse();
        assertThat(config.applicationExit(context)).isNotNull();
    }
}
