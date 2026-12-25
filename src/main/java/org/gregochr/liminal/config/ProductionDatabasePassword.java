package org.gregochr.liminal.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.stereotype.Component;

/**
 * Refuses to start production on a database password that anyone can read: none, or the one that was once written into
 * the compose file in this public repository. As {@code JwtService} does for its secret.
 */
@Component
public class ProductionDatabasePassword {

    static final String OLD_PUBLIC_DEFAULT = "liminal";

    /** Checks the password the datasource is given. */
    public ProductionDatabasePassword(@Value("${spring.datasource.password:}") String password,
            Environment environment) {
        if (!environment.acceptsProfiles(Profiles.of("prod"))) {
            return;
        }
        if (password.isBlank()) {
            throw new IllegalStateException("DB_PASSWORD is not set. Refusing to start: set it to a random value.");
        }
        if (OLD_PUBLIC_DEFAULT.equals(password)) {
            throw new IllegalStateException("DB_PASSWORD is the old default, which is public in this repository. "
                + "Refusing to start: set it to a random value.");
        }
    }
}
