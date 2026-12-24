package org.gregochr.liminal.session;

import org.gregochr.liminal.homecontrol.CommandResult;
import org.gregochr.liminal.homecontrol.FollowedState;
import org.gregochr.liminal.homecontrol.RampMember;
import org.gregochr.liminal.homecontrol.RampRequest;
import org.gregochr.liminal.homecontrol.Reported;
import org.gregochr.liminal.homecontrol.ServiceReads;

import java.util.List;
import java.util.function.Supplier;

/** One thing a fade runs on, a Sonos room or a Hue group, and what is particular to it. */
interface RampSide {

    /** Whether a fallback may still be sent here. */
    enum Check {
        /** It is still what the session chose. */
        CHOSEN,
        /** Somebody has regrouped it: nothing more is to be sent. */
        CHANGED,
        /** It cannot be told just now. */
        UNREADABLE
    }

    /**
     * One call of an end action.
     *
     * @param resource the resource it is posted to
     * @param call the call
     */
    record Action(String resource, Supplier<CommandResult> call) {
    }

    /** Names it to the user. */
    String what();

    ServiceReads reads();

    FollowedState followed();

    String resource();

    CommandResult post(RampRequest ramp);

    default Check check() {
        return Check.CHOSEN;
    }

    /** What does at once what the fade would have done by its end. */
    List<Action> finish();

    /** Does what has to be done before a fade is posted again after a restart; false ends the session's part. */
    default boolean rejoin() {
        return true;
    }

    /** Shows a fade's progress. */
    void show(RampMember ramp, Reported reported);
}
