package org.gregochr.liminal.session;

/** What became of a firing. */
public enum Fired {

    /** Its wake is saved, and is taken up again after a restart. */
    SAVED,

    /** It was stopped, or replaced, before it was saved. */
    CANCELLED,

    /** Its wake runs, but could not be saved by its deadline. */
    UNSAVED,

    /** There is no wake, and the user has been told why. */
    GIVEN_UP
}
