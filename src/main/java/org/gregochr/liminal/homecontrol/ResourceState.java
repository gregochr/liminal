package org.gregochr.liminal.homecontrol;

/**
 * One resource as a service states it, in a snapshot, a state event or {@code GET /v1/state}.
 *
 * @param reported what the device last said
 * @param pendingCommandId the newest queued or running command, or null
 * @param ramp the ramp running or waiting on the resource, or null
 */
public record ResourceState(Reported reported, String pendingCommandId, RampMember ramp) {
}
