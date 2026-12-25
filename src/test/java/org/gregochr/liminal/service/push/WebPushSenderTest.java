package org.gregochr.liminal.service.push;

import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.test.system.CapturedOutput;
import org.junit.jupiter.api.extension.ExtendWith;
import java.security.Security;
import java.security.Provider;
import com.sun.net.httpserver.HttpServer;
import org.bouncycastle.jce.ECNamedCurveTable;
import org.bouncycastle.jce.interfaces.ECPrivateKey;
import org.bouncycastle.jce.interfaces.ECPublicKey;
import org.bouncycastle.jce.provider.BouncyCastleProvider;
import org.gregochr.liminal.properties.VapidProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Web Push against a push service on this machine. */
@ExtendWith(OutputCaptureExtension.class)
class WebPushSenderTest {

    private static final Map<String, Integer> STATUSES = Map.of("/410", 410, "/moved", 307);
    private static final byte[] PAYLOAD = "{\"title\":\"t\"}".getBytes();

    private final CountDownLatch release = new CountDownLatch(1);
    private final List<String> encodings = new ArrayList<>();
    private final List<String> authorizations = new ArrayList<>();
    private final List<String> urgencies = new ArrayList<>();
    private final List<String> paths = new ArrayList<>();
    private final ExecutorService threads = Executors.newCachedThreadPool();
    private HttpServer server;
    private VapidProperties keys;
    private String p256dh;
    private String auth;

    @BeforeEach
    void setUp() throws Exception {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.setExecutor(threads);
        server.createContext("/", exchange -> {
            encodings.add(exchange.getRequestHeaders().getFirst("Content-Encoding"));
            authorizations.add(exchange.getRequestHeaders().getFirst("Authorization"));
            urgencies.add(exchange.getRequestHeaders().getFirst("Urgency"));
            paths.add(exchange.getRequestURI().getPath());
            exchange.getResponseHeaders().add("Location", "/201");
            if (exchange.getRequestURI().getPath().equals("/hang")) {
                await();
            }
            exchange.sendResponseHeaders(STATUSES.getOrDefault(exchange.getRequestURI().getPath(), 201), -1);
            exchange.close();
        });
        server.start();
        KeyPair vapid = keyPair();
        keys = new VapidProperties();
        keys.setPublicKey(point(vapid));
        keys.setPrivateKey(encode(((ECPrivateKey) vapid.getPrivate()).getD().toByteArray()));
        p256dh = point(keyPair());
        auth = encode(new byte[16]);
    }

    private void await() throws IOException {
        try {
            release.await();
        } catch (InterruptedException e) {
            throw new IOException(e);
        }
    }

    @AfterEach
    void stop() {
        release.countDown();
        server.stop(0);
        threads.shutdown();
    }

    private static KeyPair keyPair() throws GeneralSecurityException {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("ECDH", new BouncyCastleProvider());
        generator.initialize(ECNamedCurveTable.getParameterSpec("prime256v1"));
        return generator.generateKeyPair();
    }

    private static String point(KeyPair pair) {
        return encode(((ECPublicKey) pair.getPublic()).getQ().getEncoded(false));
    }

    private static String encode(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private String url(String path) {
        return "http://" + server.getAddress().getHostString() + ":" + server.getAddress().getPort() + path;
    }

    @Test
    void sendsAnEncryptedSignedMessageAndReturnsTheStatus() throws PushException {
        WebPushSender sender = new WebPushSender(keys);

        assertThat(sender.publicKey()).isEqualTo(keys.getPublicKey());
        assertThat(sender.send(url("/201"), p256dh, auth, PAYLOAD)).isEqualTo(201);
        assertThat(sender.send(url("/410"), p256dh, auth, PAYLOAD)).isEqualTo(410);
        assertThat(encodings).containsOnly("aes128gcm");
        assertThat(authorizations).allSatisfy(header -> assertThat(header).startsWith("vapid "));
        assertThat(urgencies).containsOnly("high");
    }

    @Test
    void aRedirectIsNotFollowed() throws PushException {
        assertThat(new WebPushSender(keys).send(url("/moved"), p256dh, auth, PAYLOAD)).isEqualTo(307);
        assertThat(paths).containsExactly("/moved");
    }

    @Test
    void aPushServiceThatDoesNotAnswerIsGivenUpWithoutNamingTheAddress() {
        // Long enough to connect on a loaded machine: what is given up is the wait for an answer.
        WebPushSender sender = new WebPushSender(keys, Duration.ofSeconds(2));

        assertThatThrownBy(() -> sender.send(url("/hang"), p256dh, auth, PAYLOAD))
            .isInstanceOf(PushException.class).hasMessage("HttpTimeoutException");
    }

    @Test
    void anInterruptedSendStaysInterrupted() {
        WebPushSender sender = new WebPushSender(keys);
        Thread.currentThread().interrupt();

        assertThatThrownBy(() -> sender.send(url("/hang"), p256dh, auth, PAYLOAD))
            .isInstanceOf(PushException.class).hasMessage("InterruptedException");

        assertThat(Thread.interrupted()).isTrue();
    }

    @Test
    void anUnreachablePushServiceAndUnusableKeysAreFailures() {
        WebPushSender sender = new WebPushSender(keys);
        String nowhere = url("/201");
        server.stop(0);

        assertThatThrownBy(() -> sender.send(nowhere, p256dh, auth, PAYLOAD))
            .isInstanceOf(PushException.class).hasMessage("ConnectException");
        assertThatThrownBy(() -> sender.send(nowhere, "AAAA", auth, PAYLOAD)).isInstanceOf(PushException.class);
    }

    @Test
    void withoutBothKeysAlertsAreOff() {
        for (String[] pair : new String[][] {{null, "p"}, {"k", " "}, {"", ""}, {"junk", "junk"}}) {
            VapidProperties missing = new VapidProperties();
            missing.setPublicKey(pair[0]);
            missing.setPrivateKey(pair[1]);
            WebPushSender sender = new WebPushSender(missing);

            assertThat(sender.publicKey()).isNull();
            assertThatThrownBy(() -> sender.send("https://push.example.test/x", p256dh, auth, PAYLOAD))
                .isInstanceOf(PushException.class).hasMessage("alerts are not set up");
        }
    }

    @Test
    void aKeyThatIsMissingOrBlankIsSaidToBeMissing(CapturedOutput output) {
        for (String[] pair : new String[][] {{null, "p"}, {"k", "  "}, {"  ", "p"}}) {
            VapidProperties missing = new VapidProperties();
            missing.setPublicKey(pair[0]);
            missing.setPrivateKey(pair[1]);
            int before = output.getAll().length();

            new WebPushSender(missing);

            assertThat(output.getAll().substring(before)).contains("VAPID keys are not configured");
        }
    }

    @Test
    void theSignerItNeedsIsSetUpWhereThereIsNone() throws PushException {
        Provider had = Security.getProvider("BC");
        Security.removeProvider("BC");
        try {
            assertThat(new WebPushSender(keys).send(url("/201"), p256dh, auth, PAYLOAD)).isEqualTo(201);
        } finally {
            if (had != null && Security.getProvider("BC") == null) {
                Security.addProvider(had);
            }
        }
    }
}
