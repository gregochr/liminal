package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.FakeService;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.Environment;

import java.io.IOException;
import java.net.InetAddress;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** The app under test answers its own callers: nothing else on the machine can stand in for it. */
class EndToEndAppAddressIT extends EndToEndBase {

    @Test
    void theAppListensWhereItsCallersCall() {
        assertThat(app.bean(Environment.class).getProperty("server.address", InetAddress.class))
            .isEqualTo(InetAddress.getLoopbackAddress());
    }

    @Test
    void aPortSomethingElseHoldsOnLoopbackStopsTheStart() throws IOException {
        app.close();
        try (FakeService holder = new FakeService()) {
            // On every address macOS would take this port and leave the holder to answer; Linux never would.
            // Named, not imported: the web server module is the app's by way of its starter, and no code here is
            // compiled against it.
            assertThatThrownBy(() -> app.start(holder.url().getPort())).cause()
                .extracting(cause -> cause.getClass().getSimpleName()).isEqualTo("PortInUseException");
        }
    }
}
