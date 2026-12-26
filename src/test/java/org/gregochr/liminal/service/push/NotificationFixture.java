package org.gregochr.liminal.service.push;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.gregochr.liminal.model.PushSubscription;
import org.gregochr.liminal.model.Role;
import org.gregochr.liminal.model.User;
import org.gregochr.liminal.properties.PushProperties;
import org.gregochr.liminal.repository.PushSubscriptionRepository;
import org.gregochr.liminal.repository.UserRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.extension.ExtendWith;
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

import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;

/** Subscriptions against a real database, with a push service that answers as it is told. */
@DataJpaTest
@ExtendWith(OutputCaptureExtension.class)
@Transactional(propagation = Propagation.NOT_SUPPORTED)
abstract class NotificationFixture {

    static final String ENDPOINT = "https://push.example.test/send/secret-token-1";

    @Autowired PushSubscriptionRepository subscriptions;
    @Autowired UserRepository users;

    final Map<String, Object> answers = new HashMap<>();
    final List<String> payloads = new ArrayList<>();
    final List<Long> told = new ArrayList<>();
    CapturedOutput output;
    String publicKey = "public";
    NotificationService service;
    long sam;
    long alex;

    final PushSender sender = new PushSender() {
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

    long user(String name) {
        return users.save(User.builder().username(name).displayName(name).passwordHash("x").role(Role.USER).build())
            .getId();
    }

    static SubscriptionRequest request(String endpoint, String p256dh) {
        return new SubscriptionRequest(endpoint, new SubscriptionRequest.Keys(p256dh, "auth"));
    }

    List<String> endpoints(long userId) {
        return subscriptions.findByUserId(userId).stream().map(PushSubscription::getEndpoint).toList();
    }

    String allLogged() {
        return output.getAll().lines().filter(line -> line.contains("NotificationService"))
            .reduce("", String::concat);
    }

    /** A service whose database reads fail from the time it is told to. */
    NotificationService failingReads(AtomicBoolean down, KnownDevices[] known) {
        PushSubscriptionRepository reads = mock(PushSubscriptionRepository.class, delegatesTo(subscriptions));
        doAnswer(call -> {
            if (down.get()) {
                throw new DataAccessResourceFailureException("down");
            }
            return subscriptions.findByUserId(sam);
        }).when(reads).findByUserId(sam);
        doAnswer(call -> {
            if (down.get()) {
                throw new DataAccessResourceFailureException("down");
            }
            return subscriptions.findByEndpoint(call.getArgument(0));
        }).when(reads).findByEndpoint(org.mockito.ArgumentMatchers.startsWith("https://push.example.test/"));
        PushProperties hosts = new PushProperties();
        hosts.setAllowedHosts(List.of("push.example.test"));
        known[0] = new KnownDevices(reads);
        return new NotificationService(reads, users, sender, new ObjectMapper(), Runnable::run,
            new PushAddresses(hosts), told::add, known[0]);
    }

    /** The paths the devices told of one alert were at. */
    int told(NotificationService by) {
        payloads.clear();
        return by.deliver(sam, "t", "b");
    }

    /** A service over a database whose reads and lookups can be made to fail, or to do something as they answer. */
    NotificationService over(PushSubscriptionRepository repository, KnownDevices known) {
        PushProperties hosts = new PushProperties();
        hosts.setAllowedHosts(List.of("push.example.test"));
        return new NotificationService(repository, users, sender, new ObjectMapper(), Runnable::run,
            new PushAddresses(hosts), told::add, known);
    }
}
