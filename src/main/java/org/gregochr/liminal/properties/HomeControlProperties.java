package org.gregochr.liminal.properties;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.net.URI;

/**
 * Where the home-control services are. The address must be an IP address or a name on the service's list of allowed
 * hosts, or the service refuses the call.
 */
@Component
@ConfigurationProperties(prefix = "home-control")
@Getter
@Setter
public class HomeControlProperties {

    /** sonos-service's base URL. No default here: application.yml has one, and prod must not have any. */
    private URI sonosUrl;

    /** hue-service's base URL. */
    private URI hueUrl;
}
