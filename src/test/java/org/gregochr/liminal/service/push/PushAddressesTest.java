package org.gregochr.liminal.service.push;

import org.gregochr.liminal.properties.PushProperties;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;

/** The default list of push services. */
class PushAddressesTest {

    private final PushAddresses addresses = new PushAddresses(new PushProperties());

    @ParameterizedTest
    @ValueSource(strings = {"https://fcm.googleapis.com/fcm/send/x", "https://FCM.googleapis.com:443/x",
        "https://updates.push.services.mozilla.com/wpush/v2/x", "https://web.push.apple.com/x",
        "https://wns2-db5p.notify.windows.com/w/?token=x"})
    void theBrowsersPushServicesAreAllowed(String endpoint) {
        assertThat(addresses.allowed(endpoint)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {"http://fcm.googleapis.com/x", "https://fcm.googleapis.com:8443/x",
        "https://user@fcm.googleapis.com/x", "https://127.0.0.1/x", "https://[::1]/x", "https://192.168.1.1/x",
        "https://localhost/x", "https://push.apple.com.evil.example/x", "https://evilpush.apple.com/x",
        "https://fcm.googleapis.com.evil.example/x", "https:///x", "nonsense", "https://fcm.googleapis.com/ x"})
    void anythingElseIsNot(String endpoint) {
        assertThat(addresses.allowed(endpoint)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"https://xfcm.googleapis.com/x", "https://a.fcm.googleapis.com/x"})
    void aNamedHostAllowsNoOtherNameEndingLikeIt(String endpoint) {
        assertThat(addresses.allowed(endpoint)).isFalse();
    }
}
