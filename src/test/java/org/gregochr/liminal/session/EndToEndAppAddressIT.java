package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.FakeService;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.web.ServerProperties;
import org.springframework.boot.web.server.PortInUseException;

import java.io.IOException;
import java.net.InetAddress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The app under test answers its own callers: nothing else on the machine can stand in for it. */
class EndToEndAppAddressIT extends EndToEndBase {

    @Test
    void theAppListensWhereItsCallersCall() {
        assertThat(app.bean(ServerProperties.class).getAddress()).isEqualTo(InetAddress.getLoopbackAddress());
    }

    @Test
    void aPortSomethingElseHoldsOnLoopbackStopsTheStart() throws IOException {
        app.close();
        try (FakeService holder = new FakeService()) {
            // On every address macOS would take this port and leave the holder to answer; Linux never would.
            assertThatThrownBy(() -> app.start(holder.url().getPort())).hasCauseInstanceOf(PortInUseException.class);
        }
    }
}
