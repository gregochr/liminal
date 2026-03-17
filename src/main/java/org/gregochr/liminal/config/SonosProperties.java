package org.gregochr.liminal.config;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

@Component
@ConfigurationProperties(prefix = "sonos")
@Getter
@Setter
public class SonosProperties {

    private String clientId;
    private String clientSecret;
    private String redirectUri;
    private String callbackBaseUrl;
}
