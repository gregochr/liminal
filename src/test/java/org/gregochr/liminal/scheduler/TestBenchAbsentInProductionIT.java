package org.gregochr.liminal.scheduler;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The production context starts, and serves no fault-injection endpoint.
 *
 * <p>The Test Bench's endpoints under {@code /api/test-bench} deliberately broke alarms. They
 * have been deleted; this keeps them from coming back into production unnoticed.
 *
 * <p>Runs with the real {@code prod} profile. Profile order matters: "test" comes last so its
 * H2 datasource wins over application-prod.yml's Postgres, while "prod" stays active.
 */
@SpringBootTest
@ActiveProfiles({"prod", "test"})
class TestBenchAbsentInProductionIT {

    @Autowired
    @Qualifier("requestMappingHandlerMapping")
    private RequestMappingHandlerMapping handlerMapping;

    @Test
    void noTestBenchEndpointIsMappedUnderTheProdProfile() {
        List<String> paths = handlerMapping.getHandlerMethods().keySet().stream()
                .flatMap(mapping -> mapping.getPatternValues().stream())
                .toList();

        // The first assertion shows the list is really populated, so the second cannot pass on nothing.
        assertThat(paths).contains("/api/config");
        assertThat(paths).noneMatch(path -> path.startsWith("/api/test-bench"));
    }
}
