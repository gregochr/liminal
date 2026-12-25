package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.HueGroup;

import java.util.List;

/** What a session is asked to do, as it was when the session began. */
public sealed interface SessionPlan permits SleepPlan, WakePlan {

    /** Whose session it is. */
    long userId();

    /** The Sonos rooms' keys, in order: the first is the coordinator. Empty when Sonos is off. */
    List<String> rooms();

    /** The key of the favourite to play. */
    String favourite();

    /** The Hue rooms and zones. Empty when Hue is off. */
    List<HueGroup> hueGroups();
}
