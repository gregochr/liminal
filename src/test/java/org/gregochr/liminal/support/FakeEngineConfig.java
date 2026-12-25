package org.gregochr.liminal.support;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

/** Puts an engine that plays nothing in the app's place for one. */
@TestConfiguration(proxyBeanMethods = false)
public class FakeEngineConfig {

    @Bean
    @Primary
    public FakeEngine fakeEngine() {
        return new FakeEngine();
    }
}
