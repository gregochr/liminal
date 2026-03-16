package org.gregochr.liminal;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@EnableScheduling
public class LiminalApplication {

    public static void main(String[] args) {
        SpringApplication.run(LiminalApplication.class, args);
    }

}
