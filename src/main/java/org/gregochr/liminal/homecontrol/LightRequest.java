package org.gregochr.liminal.homecontrol;

import java.math.BigDecimal;

/**
 * What to set on a Hue group at once; a member left null is not sent.
 *
 * @param on whether to turn on
 * @param brightness the brightness percentage, at most two decimals
 * @param mirek the colour temperature
 * @param transitionMs the fade in milliseconds
 */
public record LightRequest(Boolean on, BigDecimal brightness, Integer mirek, Integer transitionMs) {
}
