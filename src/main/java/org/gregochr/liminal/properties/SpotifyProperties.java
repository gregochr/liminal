package org.gregochr.liminal.properties;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** Spotify application credentials and endpoints, bound from configuration. */
@Component
@ConfigurationProperties(prefix = "spotify")
@Getter
@Setter
public class SpotifyProperties {

    private String clientId;
    private String clientSecret;
    private String redirectUri;
}
