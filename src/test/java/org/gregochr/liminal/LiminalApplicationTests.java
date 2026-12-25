package org.gregochr.liminal;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;

// Its own database and scheduler name: earlier tests' apps are still running, and Spring finds databases by name.
@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:liminal-context;DB_CLOSE_DELAY=-1",
    "spring.quartz.scheduler-name=context-loads"})
class LiminalApplicationTests {

    @Test
    void contextLoads() {
    }

}
