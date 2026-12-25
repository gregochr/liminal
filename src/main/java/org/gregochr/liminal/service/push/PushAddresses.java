package org.gregochr.liminal.service.push;

import org.gregochr.liminal.properties.PushProperties;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.List;
import java.util.Locale;

/**
 * Which addresses a push may be sent to: {@code https}, on the usual port, with no user name, at one of the configured
 * push services. An address given as numbers matches none of them.
 */
@Component
public class PushAddresses {

    private static final int HTTPS_PORT = 443;
    private static final String ANY = "*.";

    private final List<String> hosts;

    /** Makes it for the configured hosts. */
    public PushAddresses(PushProperties properties) {
        this.hosts = properties.getAllowedHosts().stream().map(host -> host.toLowerCase(Locale.ROOT)).toList();
    }

    /** Whether liminal sends to this address. */
    public boolean allowed(String endpoint) {
        try {
            URI uri = new URI(endpoint);
            return "https".equalsIgnoreCase(uri.getScheme()) && uri.getRawUserInfo() == null
                && (uri.getPort() == -1 || uri.getPort() == HTTPS_PORT) && known(uri.getHost());
        } catch (URISyntaxException e) {
            return false;
        }
    }

    private boolean known(String host) {
        if (host == null) {
            return false;
        }
        String name = host.toLowerCase(Locale.ROOT);
        return hosts.stream().anyMatch(allowed -> allowed.startsWith(ANY)
            ? name.endsWith(allowed.substring(1)) : name.equals(allowed));
    }
}
