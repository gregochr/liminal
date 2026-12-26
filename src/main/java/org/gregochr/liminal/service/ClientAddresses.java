package org.gregochr.liminal.service;

import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.Arrays;

/**
 * Who a request comes from, for the login throttle. Nothing a caller can write decides it. Behind the tunnel every
 * request arrives from the tunnel's address, and Cloudflare says in {@code CF-Connecting-IP} who sent it to them,
 * overwriting whatever the caller put there. That header is believed from the tunnel and from nowhere else.
 * {@code X-Forwarded-For} and {@code Forwarded} are never used: Cloudflare appends to what a caller sent, so their
 * first entry is the caller's to choose.
 */
@Component
@Slf4j
public class ClientAddresses {

    /** Looks a host name up. */
    @FunctionalInterface
    interface Resolver {
        InetAddress[] resolve(String host) throws UnknownHostException;
    }

    private final String tunnelHost;
    private final Resolver resolver;

    /**
     * Makes it.
     *
     * @param tunnelHost the name the tunnel has on the app's network, or empty when there is no tunnel
     */
    @Autowired
    public ClientAddresses(@Value("${liminal.tunnel.host:}") String tunnelHost) {
        this(tunnelHost, InetAddress::getAllByName);
    }

    ClientAddresses(String tunnelHost, Resolver resolver) {
        this.tunnelHost = tunnelHost;
        this.resolver = resolver;
    }

    /**
     * The address to hold a caller to.
     *
     * @param peer the address the connection comes from
     * @param connecting the request's {@code CF-Connecting-IP} header, or null
     * @return the header's address if the tunnel sent it, otherwise the peer's
     */
    public String of(String peer, String connecting) {
        if (connecting == null || connecting.isBlank() || !isTunnel(peer)) {
            return peer;
        }
        return connecting.strip();
    }

    /** Looked up each time: the tunnel's container may come back with another address. */
    private boolean isTunnel(String peer) {
        if (tunnelHost.isBlank()) {
            return false;
        }
        try {
            return Arrays.asList(resolver.resolve(tunnelHost)).contains(InetAddress.getByName(peer));
        } catch (UnknownHostException e) {
            log.warn("The tunnel could not be looked up, so its callers are held to its own address: {}",
                e.getClass().getSimpleName());
            return false;
        }
    }
}
