package org.gregochr.liminal.service;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class ClientAddressesTest {

    private static final String TUNNEL = "10.9.0.3";
    private static final String CLIENT = "203.0.113.7";

    private final List<String> asked = new ArrayList<>();

    private ClientAddresses tunnelAt(String... addresses) {
        return new ClientAddresses("tunnel", host -> {
            asked.add(host);
            InetAddress[] found = new InetAddress[addresses.length];
            for (int i = 0; i < addresses.length; i++) {
                found[i] = InetAddress.getByName(addresses[i]);
            }
            return found;
        });
    }

    @Test
    void whatTheTunnelSaysOfItsCallerIsBelieved() {
        assertThat(tunnelAt("10.9.0.2", TUNNEL).of(TUNNEL, " " + CLIENT + " ")).isEqualTo(CLIENT);
        assertThat(asked).containsExactly("tunnel");
    }

    @Test
    void nobodyElseIsBelieved() {
        assertThat(tunnelAt(TUNNEL).of("10.9.0.1", CLIENT)).isEqualTo("10.9.0.1");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"", "  "})
    void aTunnelRequestWithoutTheHeaderIsHeldToTheTunnel(String header) {
        assertThat(tunnelAt(TUNNEL).of(TUNNEL, header)).isEqualTo(TUNNEL);
    }

    @Test
    void theTunnelIsLookedUpEachTimeSoThatANewAddressIsFollowed() {
        List<String> addresses = new ArrayList<>(List.of(TUNNEL, "10.9.0.4"));
        ClientAddresses moving = new ClientAddresses("tunnel",
            host -> new InetAddress[] {InetAddress.getByName(addresses.removeFirst())});

        assertThat(moving.of(TUNNEL, CLIENT)).isEqualTo(CLIENT);
        assertThat(moving.of("10.9.0.4", CLIENT)).isEqualTo(CLIENT);
    }

    @Test
    void aTunnelThatCannotBeLookedUpIsNotBelieved() {
        ClientAddresses unknown = new ClientAddresses("tunnel", host -> {
            throw new UnknownHostException(host);
        });

        assertThat(unknown.of(TUNNEL, CLIENT)).isEqualTo(TUNNEL);
    }

    @Test
    void withoutATunnelTheHeaderMeansNothing() {
        // The system resolves an empty name to the loopback address, which must not make loopback the tunnel.
        assertThat(new ClientAddresses("").of("127.0.0.1", CLIENT)).isEqualTo("127.0.0.1");
    }

    @Test
    void theNameIsResolvedByTheSystemAsShipped() {
        assertThat(new ClientAddresses("127.0.0.1").of("127.0.0.1", CLIENT)).isEqualTo(CLIENT);
    }
}
