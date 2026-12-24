package org.gregochr.liminal.service.push;

/** Hands one push message to a push service. */
public interface PushSender {

    /** The server's public key, or null when alerts are not set up. */
    String publicKey();

    /**
     * Sends one message.
     *
     * @param endpoint the subscription's secret address; never to be logged
     * @param p256dh the browser's key
     * @param auth the browser's secret
     * @param payload the message
     * @return the push service's answer, an HTTP status
     * @throws PushException if no answer came
     */
    int send(String endpoint, String p256dh, String auth, byte[] payload) throws PushException;
}
