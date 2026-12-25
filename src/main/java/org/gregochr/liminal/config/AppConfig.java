package org.gregochr.liminal.config;

import org.gregochr.liminal.homecontrol.HomeControlEvents;
import org.gregochr.liminal.homecontrol.HomeControlHue;
import org.gregochr.liminal.homecontrol.HomeControlSonos;
import org.gregochr.liminal.properties.HomeControlProperties;
import org.gregochr.liminal.service.ApplicationExit;
import org.gregochr.liminal.service.ServiceName;
import org.gregochr.liminal.service.live.FollowerListener;
import org.gregochr.liminal.service.live.Followers;
import org.gregochr.liminal.service.settings.CatalogueService;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;

import java.net.URI;
import java.time.Clock;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.IntConsumer;

/** The clock, the background threads, and the clients and followers of the home-control services. */
@Configuration
public class AppConfig {

    /** The time, injected wherever it decides anything. */
    @Bean
    public Clock clock() {
        return Clock.systemUTC();
    }

    /** A virtual thread for each piece of background work. */
    @Bean
    public Executor backgroundExecutor() {
        return Executors.newVirtualThreadPerTaskExecutor();
    }

    /** The client of sonos-service. */
    @Bean
    public HomeControlSonos homeControlSonos(HomeControlProperties properties) {
        return new HomeControlSonos(address(properties.getSonosUrl(), "HOME_CONTROL_SONOS_URL"));
    }

    /** The client of hue-service. */
    @Bean
    public HomeControlHue homeControlHue(HomeControlProperties properties) {
        return new HomeControlHue(address(properties.getHueUrl(), "HOME_CONTROL_HUE_URL"));
    }

    /**
     * The followers of both services, started once the app is ready. The catalogue service is taken lazily: it needs
     * the clients made here.
     */
    @Bean(destroyMethod = "")
    public Followers followers(HomeControlProperties properties, @Lazy CatalogueService catalogues, Clock clock) {
        return new Followers(
            HomeControlEvents.create("sonos", address(properties.getSonosUrl(), "HOME_CONTROL_SONOS_URL"),
                new FollowerListener(ServiceName.SONOS, catalogues)),
            HomeControlEvents.create("hue", address(properties.getHueUrl(), "HOME_CONTROL_HUE_URL"),
                new FollowerListener(ServiceName.HUE, catalogues)),
            clock);
    }

    /** Ends the process with an error. */
    @Bean
    public ApplicationExit applicationExit(ApplicationContext context) {
        return exit(context, System::exit);
    }

    /** Closes the context and halts with an error, on a thread of its own so that the caller is not held. */
    static ApplicationExit exit(ApplicationContext context, IntConsumer halt) {
        return () -> new Thread(() -> halt.accept(SpringApplication.exit(context, () -> 1))).start();
    }

    /** A service's address, which the prod profile leaves empty unless its variable is set. */
    static URI address(URI configured, String variable) {
        if (configured == null || configured.toString().isBlank()) {
            throw new IllegalStateException(variable + " is not set. Refusing to start: no alarm could play.");
        }
        return configured;
    }
}
