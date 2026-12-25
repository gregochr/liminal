package org.gregochr.liminal.properties;

import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * The hosts liminal sends push messages to. A subscription's address comes from whoever is signed in, so without this
 * it could point the server anywhere, inside the house included. {@code *.} stands for any host under a name.
 */
@Component
@ConfigurationProperties(prefix = "liminal.push")
@Getter
@Setter
public class PushProperties {

    /** Chrome and Android, Firefox, Safari and Apple devices, and Edge and Windows. */
    private List<String> allowedHosts = List.of("fcm.googleapis.com", "updates.push.services.mozilla.com",
        "*.push.apple.com", "*.notify.windows.com");
}
