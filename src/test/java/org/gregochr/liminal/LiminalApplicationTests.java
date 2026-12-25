package org.gregochr.liminal;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.security.core.userdetails.UserDetailsService;

import static org.assertj.core.api.Assertions.assertThat;

// Its own database and scheduler name: earlier tests' apps are still running, and Spring finds databases by name.
@SpringBootTest(properties = {"spring.datasource.url=jdbc:h2:mem:liminal-context;DB_CLOSE_DELAY=-1",
    "spring.quartz.scheduler-name=context-loads"})
class LiminalApplicationTests {

    @Autowired
    private ApplicationContext context;

    /** A default user would be a second way in, with its password in the log. */
    @Test
    void contextLoadsAndMakesNoDefaultUser() {
        assertThat(context.getBeansOfType(UserDetailsService.class)).isEmpty();
    }

}
