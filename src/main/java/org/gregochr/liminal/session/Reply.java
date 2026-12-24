package org.gregochr.liminal.session;

/**
 * What a call came to, once an unknown fate was settled.
 *
 * @param outcome what became of it
 * @param reason why, when it failed
 */
record Reply(Outcome outcome, String reason) {

    enum Outcome {
        /** It was done. */
        DONE,
        /** It is over, but nothing says whether it was done: the state has to tell. */
        UNSURE,
        /** It was not done. */
        FAILED,
        /** The session ended meanwhile. */
        ENDED
    }

    static final Reply DONE = new Reply(Outcome.DONE, null);

    static final Reply UNSURE = new Reply(Outcome.UNSURE, null);

    static final Reply ENDED = new Reply(Outcome.ENDED, null);

    static Reply failed(String reason) {
        return new Reply(Outcome.FAILED, reason);
    }
}
