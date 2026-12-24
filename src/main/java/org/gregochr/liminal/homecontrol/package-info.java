/**
 * liminal's clients of the home-control services, sonos-service and hue-service: typed commands whose answers are
 * one of four results, the settling of an answer nobody can be sure of, and a follower of each event stream.
 *
 * <p>The package depends on no other layer of this app. Nothing in it keeps a circuit breaker: a breaker that opens at
 * alarm time is a silent failure.
 */
package org.gregochr.liminal.homecontrol;
