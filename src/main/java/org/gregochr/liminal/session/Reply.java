package org.gregochr.liminal.session;

/**
 * What a call came to, once an unknown fate was settled.
 *
 * @param outcome what became of it
 * @param commandId the command, when it was done and it is known
 * @param reason why, when it failed
 */
record Reply(Outcome outcome, String commandId, String reason) {

    enum Outcome {
        /** It was done. */
        DONE,
        /** It is over, but nothing says whether it was done: the state has to tell. */
        UNSURE,
        /** It was not done. */
        FAILED,
        /** The session may no longer act. */
        ENDED
    }

    static final Reply UNSURE = new Reply(Outcome.UNSURE, null, null);

    static final Reply ENDED = new Reply(Outcome.ENDED, null, null);

    static Reply done(String commandId) {
        return new Reply(Outcome.DONE, commandId, null);
    }

    static Reply failed(String reason) {
        return new Reply(Outcome.FAILED, null, reason);
    }

    /** Whether an end action needs no more trying: done, or overtaken by something newer. */
    boolean settlesAnEnd() {
        // A stale pause, level or off was not applied: it is looked at again and sent again.
        return outcome == Outcome.DONE || "superseded".equals(reason);
    }
}
