package org.gregochr.liminal.service.push;

/**
 * A browser's push subscription, as {@code PushSubscription.toJSON()} gives it.
 *
 * @param endpoint the secret address to push to
 * @param keys what a message is encrypted with
 */
public record SubscriptionRequest(String endpoint, Keys keys) {

    /** The browser's key and secret. */
    public record Keys(String p256dh, String auth) {
    }
}
