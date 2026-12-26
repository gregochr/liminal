package org.gregochr.liminal.service.push;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.gregochr.liminal.model.PushSubscription;
import org.gregochr.liminal.service.FieldsException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

/** Keeping subscriptions and sending alerts to them. */
class NotificationServiceTest extends NotificationFixture {

    @Test
    void subscribingTwiceKeepsOneWithTheLatestKeys() {
        service.subscribe(sam, request(ENDPOINT, "first"));
        service.subscribe(sam, request(ENDPOINT, "second"));

        assertThat(subscriptions.findByUserId(sam)).extracting(PushSubscription::getP256dh).containsExactly("second");
    }

    @Test
    void aDeviceBelongsToWhoeverLastTurnedAlertsOnThere() {
        service.subscribe(sam, request(ENDPOINT, "first"));
        service.subscribe(alex, request(ENDPOINT, "second"));

        assertThat(endpoints(sam)).isEmpty();
        assertThat(endpoints(alex)).containsExactly(ENDPOINT);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"http://push.example.test/x", "https:///x", "not an address", "ftp://push.example.test"})
    void onlyAnHttpsAddressIsTaken(String endpoint) {
        FieldsException refused = catchThrowableOfType(FieldsException.class,
            () -> service.subscribe(sam, request(endpoint, "k")));

        assertThat(refused.fields()).containsOnlyKeys("endpoint");
        assertThat(subscriptions.count()).isZero();
    }

    @Test
    void anOverlongAddressIsRefused() {
        String endpoint = "https://push.example.test/" + "a".repeat(1024);

        assertThat(catchThrowableOfType(FieldsException.class,
            () -> service.subscribe(sam, request(endpoint, "k"))).fields()).containsOnlyKeys("endpoint");
    }

    @Test
    void missingKeysAreRefused() {
        for (SubscriptionRequest.Keys keys : new SubscriptionRequest.Keys[] {null,
            new SubscriptionRequest.Keys(null, "a"), new SubscriptionRequest.Keys("k", " "),
            new SubscriptionRequest.Keys("k".repeat(256), "a")}) {
            assertThat(catchThrowableOfType(FieldsException.class,
                () -> service.subscribe(sam, new SubscriptionRequest(ENDPOINT, keys))).fields())
                .containsOnlyKeys("keys");
        }
        assertThat(subscriptions.count()).isZero();
    }

    @Test
    void onlyTheCallersOwnSubscriptionIsForgotten() {
        service.subscribe(sam, request(ENDPOINT, "k"));

        service.unsubscribe(alex, ENDPOINT);
        assertThat(endpoints(sam)).containsExactly(ENDPOINT);
        service.unsubscribe(sam, ENDPOINT);
        service.unsubscribe(sam, ENDPOINT);

        assertThat(endpoints(sam)).isEmpty();
    }

    @Test
    void theScreensAreToldWhenADeviceComesOrGoes() {
        service.subscribe(sam, request(ENDPOINT, "k"));
        assertThat(told).containsExactly(sam);
        service.unsubscribe(sam, ENDPOINT);
        assertThat(told).containsExactly(sam, sam);
        service.subscribe(sam, request(ENDPOINT, "k"));
        answers.put(ENDPOINT, 410);

        service.deliver(sam, "t", "b");

        assertThat(told).hasSize(4);
    }

    @Test
    void anAddressNoLongerAllowedIsNotSentTo() {
        subscriptions.save(PushSubscription.builder().user(users.getReferenceById(sam))
            .endpoint("https://192.168.0.10/x").p256dh("k").auth("a").build());

        assertThat(service.deliver(sam, "t", "b")).isZero();
        assertThat(payloads).isEmpty();
    }

    @Test
    void theAnswerDecides() {
        String gone = "https://push.example.test/gone";
        String missing = "https://push.example.test/missing";
        String refused = "https://push.example.test/refused";
        String silent = "https://push.example.test/silent";
        String redirected = "https://push.example.test/redirected";
        answers.put(gone, 410);
        answers.put(missing, 404);
        answers.put(refused, 500);
        answers.put(redirected, 302);
        answers.put(silent, new PushException("TimeoutException"));
        for (String endpoint : List.of(ENDPOINT, gone, missing, refused, silent, redirected)) {
            service.subscribe(sam, request(endpoint, "k"));
        }

        int delivered = service.deliver(sam, "Title", "Body \"quoted\"");

        assertThat(delivered).isEqualTo(1);
        assertThat(endpoints(sam)).containsExactlyInAnyOrder(ENDPOINT, refused, silent, redirected);
        assertThat(payloads).hasSize(6).allSatisfy(payload -> assertThat(new ObjectMapper().readTree(payload)
            .get("body").asText()).isEqualTo("Body \"quoted\""));
        assertThat(allLogged()).contains("status=500", "TimeoutException").doesNotContain("push.example.test");
    }

    @Test
    void anyTwoHundredIsDelivered() {
        answers.put(ENDPOINT, 200);
        service.subscribe(sam, request(ENDPOINT, "k"));
        assertThat(service.deliver(sam, "t", "b")).isEqualTo(1);
        answers.put(ENDPOINT, 299);

        assertThat(service.deliver(sam, "t", "b")).isEqualTo(1);
        answers.put(ENDPOINT, 300);
        assertThat(service.deliver(sam, "t", "b")).isZero();
        answers.put(ENDPOINT, 199);
        assertThat(service.deliver(sam, "t", "b")).isZero();
    }

    @Test
    void anAlertGoesToEveryDeviceOfTheUserAndNobodyElses() {
        service.subscribe(sam, request(ENDPOINT, "k"));
        service.subscribe(alex, request("https://push.example.test/alex", "k"));

        service.alert(sam, "Alarm failed", "No music");

        assertThat(payloads).singleElement().satisfies(payload -> assertThat(new ObjectMapper().readTree(payload))
            .isEqualTo(new ObjectMapper().readTree("{\"title\":\"Alarm failed\",\"body\":\"No music\"}")));
        assertThat(allLogged()).doesNotContain("reached no device");
    }

    @Test
    void anAlertNobodyGetsIsLogged() {
        service.alert(sam, "Alarm failed", "No music");

        assertThat(allLogged()).contains("reached no device");
    }

    @Test
    void withoutKeysNothingIsSentAndNobodyCanBeAlerted() {
        service.subscribe(sam, request(ENDPOINT, "k"));
        assertThat(service.canAlert(sam)).isTrue();
        assertThat(service.canAlert(alex)).isFalse();
        publicKey = null;

        assertThat(service.publicKey()).isNull();
        assertThat(service.canAlert(sam)).isFalse();
        assertThat(service.deliver(sam, "t", "b")).isZero();
        assertThat(payloads).isEmpty();
    }

    @Test
    void anAlertThatBlowsUpDoesNotReachTheCaller() {
        answers.put(ENDPOINT, "not a number");
        service.subscribe(sam, request(ENDPOINT, "k"));

        service.alert(sam, "t", "b");

        assertThat(allLogged()).contains("could not be sent").doesNotContain(ENDPOINT);
    }

    @Test
    void anAddressAndKeysOfExactlyTheGreatestLengthAreTaken() {
        String base = "https://push.example.test/";
        String longest = base + "a".repeat(1024 - base.length());

        service.subscribe(sam, new SubscriptionRequest(longest,
            new SubscriptionRequest.Keys("k".repeat(255), "a".repeat(255))));

        assertThat(endpoints(sam)).containsExactly(longest);
    }
}
