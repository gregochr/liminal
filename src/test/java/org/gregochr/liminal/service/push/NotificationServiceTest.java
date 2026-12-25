package org.gregochr.liminal.service.push;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.gregochr.liminal.model.PushSubscription;
import org.gregochr.liminal.model.Role;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.properties.PushProperties;
import org.gregochr.liminal.repository.PushSubscriptionRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.gregochr.liminal.service.FieldsException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/** Subscriptions against a real database, with a push service that answers as it is told. */
@DataJpaTest
@ExtendWith(OutputCaptureExtension.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
class NotificationServiceTest {

    private static final String ENDPOINT = "https://push.example.test/send/secret-token-1";

    @Autowired private PushSubscriptionRepository subscriptions;
    @Autowired private UserRepository users;

    private final Map<String, Object> answers = new HashMap<>();
    private final List<String> payloads = new ArrayList<>();
    private final List<Long> told = new ArrayList<>();
    private CapturedOutput output;
    private String publicKey = "public";
    private NotificationService service;
    private long sam;
    private long alex;

    private final PushSender sender = new PushSender() {
        @Override
        public String publicKey() {
            return publicKey;
        }

        @Override
        public int send(String endpoint, String p256dh, String auth, byte[] payload) throws PushException {
            payloads.add(new String(payload, StandardCharsets.UTF_8));
            Object answer = answers.getOrDefault(endpoint, 201);
            if (answer instanceof PushException failure) {
                throw failure;
            }
            return (Integer) answer;
        }
    };

    @BeforeEach
    void setUp(CapturedOutput captured) {
        output = captured;
        PushProperties hosts = new PushProperties();
        hosts.setAllowedHosts(List.of("push.example.test"));
        service = new NotificationService(subscriptions, users, sender, new ObjectMapper(), Runnable::run,
            new PushAddresses(hosts), told::add, new KnownDevices(subscriptions));
        sam = user("sam");
        alex = user("alex");
    }

    @AfterEach
    void tidy() {
        subscriptions.deleteAll();
        users.deleteAll();
    }

    private long user(String name) {
        return users.save(User.builder().username(name).displayName(name).passwordHash("x").role(Role.USER).build())
            .getId();
    }

    private static SubscriptionRequest request(String endpoint, String p256dh) {
        return new SubscriptionRequest(endpoint, new SubscriptionRequest.Keys(p256dh, "auth"));
    }

    private List<String> endpoints(long userId) {
        return subscriptions.findByUserId(userId).stream().map(PushSubscription::getEndpoint).toList();
    }

    private String allLogged() {
        return output.getAll().lines().filter(line -> line.contains("NotificationService"))
            .reduce("", String::concat);
    }

    /** A service whose database reads fail from the time it is told to. */
    private NotificationService failingReads(AtomicBoolean down, KnownDevices[] known) {
        PushSubscriptionRepository reads = mock(PushSubscriptionRepository.class, delegatesTo(subscriptions));
        doAnswer(call -> {
            if (down.get()) {
                throw new DataAccessResourceFailureException("down");
            }
            return subscriptions.findByUserId(sam);
        }).when(reads).findByUserId(sam);
        PushProperties hosts = new PushProperties();
        hosts.setAllowedHosts(List.of("push.example.test"));
        known[0] = new KnownDevices(reads);
        return new NotificationService(reads, users, sender, new ObjectMapper(), Runnable::run,
            new PushAddresses(hosts), told::add, known[0]);
    }

    @Test
    void theLastKnownDevicesAreToldWhileTheDatabaseCannotBeRead() {
        service.subscribe(sam, request(ENDPOINT, "key"));
        AtomicBoolean down = new AtomicBoolean();
        NotificationService failing = failingReads(down, new KnownDevices[1]);
        assertThat(failing.deliver(sam, "one", "read")).isEqualTo(1);
        down.set(true);

        assertThat(failing.deliver(sam, "two", "remembered")).isEqualTo(1);
        assertThat(allLogged()).doesNotContain("secret-token");
    }

    @Test
    void devicesAreKnownFromStartUpThoughNeverReadSince() {
        service.subscribe(sam, request(ENDPOINT, "key"));
        KnownDevices[] known = new KnownDevices[1];
        NotificationService failing = failingReads(new AtomicBoolean(true), known);
        known[0].load();

        assertThat(failing.deliver(sam, "Alarm failed", "x")).isEqualTo(1);
    }

    @Test
    void aDeviceSignedOutGoneOrTakenByAnotherIsForgottenToo() {
        String gone = ENDPOINT + "-gone";
        String taken = ENDPOINT + "-taken";
        AtomicBoolean down = new AtomicBoolean();
        NotificationService failing = failingReads(down, new KnownDevices[1]);
        failing.subscribe(sam, request(ENDPOINT, "key"));
        failing.subscribe(sam, request(gone, "key"));
        failing.subscribe(sam, request(taken, "key"));
        answers.put(gone, 410);
        assertThat(failing.deliver(sam, "one", "read")).isEqualTo(2);
        failing.unsubscribe(sam, ENDPOINT);
        failing.subscribe(alex, request(taken, "key"));
        down.set(true);
        payloads.clear();

        assertThat(failing.deliver(sam, "two", "remembered")).isZero();
        assertThat(payloads).isEmpty();
    }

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
        answers.put(ENDPOINT, 299);
        service.subscribe(sam, request(ENDPOINT, "k"));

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
}
