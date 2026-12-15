package org.gregochr.liminal.scheduler;

import org.gregochr.liminal.controller.ChaosController;
import org.gregochr.liminal.service.ChaosConfig;
import org.gregochr.liminal.service.HueChaosConfig;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.ActiveProfiles;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The fault-injection tooling must not exist in a production context.
 *
 * <p>These endpoints deliberately break alarms — {@code kill-token},
 * {@code network-blackout}, {@code drop-playback} — and they shipped behind nothing but
 * {@code /api/**} → {@code authenticated()}, on an app with open registration reachable from
 * the public internet. Any account could sabotage live alarms in the app whose entire purpose
 * is that alarms do not break.
 *
 * <p>Asserting on bean absence rather than on a 403 is the point. A role check can be
 * misconfigured, and a test for "returns 403" keeps passing if someone later relaxes the
 * rule; a bean that is not in the context cannot be reached however the security config
 * changes.
 *
 * <p>Runs with the real {@code prod} profile rather than a stand-in, so this exercises the
 * same {@code @Profile("!prod")} condition production uses. Profile order matters: "test"
 * comes last so its H2 datasource wins over application-prod.yml's Postgres, while "prod"
 * stays active for the guard itself.
 */
@SpringBootTest
@ActiveProfiles({"prod", "test"})
class ChaosAbsentInProductionIT {

    @Autowired private ApplicationContext context;

    @Test
    void chaosControllerIsNotRegisteredUnderTheProdProfile() {
        assertThat(context.getBeanNamesForType(ChaosController.class))
                .as("fault-injection endpoints must not exist in production")
                .isEmpty();
    }

    @Test
    void chaosConfigBeansAreNotRegisteredUnderTheProdProfile() {
        assertThat(context.getBeanNamesForType(ChaosConfig.class)).isEmpty();
        assertThat(context.getBeanNamesForType(HueChaosConfig.class)).isEmpty();
    }

    @Test
    void theApplicationStartsWithoutThem() {
        // HueFadeStepJob @Autowires HueChaosConfig. If that injection were still required the
        // context would fail to start here rather than failing this assertion — which is the
        // regression this guards: removing the beans must not break the production wiring.
        assertThat(context.getBeanNamesForType(org.gregochr.liminal.service.HueService.class))
                .as("production Hue wiring must survive the chaos beans being absent")
                .isNotEmpty();
    }
}
