package org.gregochr.liminal.service.push;

import lombok.extern.slf4j.Slf4j;
import nl.martijndwars.webpush.Encoding;
import nl.martijndwars.webpush.Notification;
import nl.martijndwars.webpush.PushService;
import org.apache.http.HttpResponse;
import org.gregochr.liminal.properties.VapidProperties;
import org.jose4j.lang.JoseException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.security.GeneralSecurityException;
import java.security.Security;
import java.time.Duration;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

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

    /** Makes it from the configured keys; without them alerts are off. */
    @Autowired
    public WebPushSender(VapidProperties keys) {
        this(keys, ANSWER);
    }

    WebPushSender(VapidProperties keys, Duration patience) {
        this.patience = patience;
        this.service = service(keys);
        this.publicKey = service == null ? null : keys.getPublicKey();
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
            Notification notification = new Notification(endpoint, p256dh, auth, payload);
            return answer(service.sendAsync(notification, Encoding.AES128GCM));
        } catch (GeneralSecurityException | IOException | JoseException | IllegalArgumentException e) {
            throw new PushException(e.getClass().getSimpleName());
        }
    }

    private int answer(Future<HttpResponse> sent) throws PushException {
        try {
            return sent.get(patience.toMillis(), TimeUnit.MILLISECONDS).getStatusLine().getStatusCode();
        } catch (ExecutionException | TimeoutException e) {
            sent.cancel(true);
            throw new PushException(e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            sent.cancel(true);
            Thread.currentThread().interrupt();
            throw new PushException(e.getClass().getSimpleName());
        }
    }
}
