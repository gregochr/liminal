package org.gregochr.liminal.properties;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/** VAPID keys that identify this server to browser push services, bound from configuration. */
@Component
@ConfigurationProperties(prefix = "vapid")
@Getter
@Setter
public class VapidProperties {

    private String publicKey;
    private String privateKey;
}
