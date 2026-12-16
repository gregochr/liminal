package org.gregochr.liminal.service;

import gregochr.hue.client.HueBridgeClient;
import org.springframework.stereotype.Component;

/**
 * Creates the Hue bridge client for a bridge address and application key.
 *
 * <p>{@code HueBridgeClient.create} is static and so cannot be replaced in a test that runs through a real Quartz
 * thread; this is the one seam the fade job uses to reach the device, and integration tests replace it with a mock.
 */
@Component
public class HueBridgeClientFactory {

    /**
     * Creates a client for the bridge.
     *
     * @param bridgeIp the bridge's address
     * @param appKey   the application key the bridge issued
     * @return a client for that bridge
     */
    public HueBridgeClient create(String bridgeIp, String appKey) {
        return HueBridgeClient.create(bridgeIp, appKey);
    }
}
