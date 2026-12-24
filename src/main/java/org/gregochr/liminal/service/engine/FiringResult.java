package org.gregochr.liminal.service.engine;

/** What became of a firing. Any of these means it need never be fired again. */
public enum FiringResult {

    /** The wake is saved, and is taken up again after a restart. */
    SAVED,

    /** It was stopped before it was saved. */
    CANCELLED,

    /** It could not be got going, which the user has been told. */
    GIVEN_UP
}
