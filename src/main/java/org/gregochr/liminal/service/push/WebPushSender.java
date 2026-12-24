package org.gregochr.liminal.service.push;

import lombok.extern.slf4j.Slf4j;
import nl.martijndwars.webpush.Encoding;
import nl.martijndwars.webpush.Notification;
import nl.martijndwars.webpush.PushService;
import nl.martijndwars.webpush.Urgency;
import org.apache.http.Header;
import org.apache.http.client.methods.HttpPost;
import org.apache.http.util.EntityUtils;
import org.gregochr.liminal.properties.VapidProperties;
import org.jose4j.lang.JoseException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.Security;
import java.time.Duration;

/** Web Push with this server's VAPID keys. */
@Component
@Slf4j
public class WebPushSender implements PushSender {

    /** How long a push service is given to answer. */
    private static final Duration ANSWER = Duration.ofSeconds(10);

    private static final String SUBJECT = "mailto:noreply@liminal.chrisjgregory.dev";

    private final Duration patience;
    private final PushService service;
    private final String publicKey;
    private final HttpClient client;

    /** Makes it from the configured keys; without them alerts are off. */
    @Autowired
    public WebPushSender(VapidProperties keys) {
        this(keys, ANSWER);
    }

    WebPushSender(VapidProperties keys, Duration patience) {
        this.patience = patience;
        this.service = service(keys);
        this.publicKey = service == null ? null : keys.getPublicKey();
        this.client = HttpClient.newBuilder().connectTimeout(patience).followRedirects(HttpClient.Redirect.NEVER)
            .build();
    }

    private static PushService service(VapidProperties keys) {
        if (blank(keys.getPublicKey()) || blank(keys.getPrivateKey())) {
            // Push is the only way a failed alarm reaches anybody: without it every failure is silent.
            log.error("VAPID keys are not configured: push alerts are DISABLED, so nobody will be told if an alarm "
                + "fails. Set VAPID_PUBLIC_KEY and VAPID_PRIVATE_KEY.");
            return null;
        }
        if (Security.getProvider("BC") == null) {
            Security.addProvider(new org.bouncycastle.jce.provider.BouncyCastleProvider());
        }
        try {
            return new PushService(keys.getPublicKey(), keys.getPrivateKey(), SUBJECT);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            log.error("The VAPID keys are not usable: push alerts are DISABLED ({})", e.getClass().getSimpleName());
            return null;
        }
    }

    private static boolean blank(String text) {
        return text == null || text.isBlank();
    }

    @Override
    public String publicKey() {
        return publicKey;
    }

    @Override
    public int send(String endpoint, String p256dh, String auth, byte[] payload) throws PushException {
        if (service == null) {
            throw new PushException("alerts are not set up");
        }
        try {
            return client.send(request(endpoint, p256dh, auth, payload), HttpResponse.BodyHandlers.discarding())
                .statusCode();
        } catch (GeneralSecurityException | IOException | JoseException | IllegalArgumentException e) {
            throw new PushException(e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new PushException(e.getClass().getSimpleName());
        }
    }

    /**
     * The library encrypts and signs; the sending is the JDK's, which follows no redirect. High urgency, so that a
     * phone asleep by the bed does not hold back the news that an alarm failed.
     */
    private HttpRequest request(String endpoint, String p256dh, String auth, byte[] payload)
            throws GeneralSecurityException, IOException, JoseException {
        Notification notification = new Notification(endpoint, p256dh, auth,
            new String(payload, StandardCharsets.UTF_8), Urgency.HIGH);
        HttpPost post = service.preparePost(notification, Encoding.AES128GCM);
        HttpRequest.Builder request = HttpRequest.newBuilder(post.getURI())
            .timeout(patience)
            .POST(HttpRequest.BodyPublishers.ofByteArray(EntityUtils.toByteArray(post.getEntity())));
        for (Header header : post.getAllHeaders()) {
            request.header(header.getName(), header.getValue());
        }
        return request.build();
    }
}
