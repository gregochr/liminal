package org.gregochr.liminal;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

/** Entry point of the Liminal application: sleep and wake scheduling over home-control's services. */
@SpringBootApplication
@EnableScheduling
public class LiminalApplication {

    /** Starts the Spring Boot application. */
    public static void main(String[] args) {
        SpringApplication.run(LiminalApplication.class, args);
    }

}
