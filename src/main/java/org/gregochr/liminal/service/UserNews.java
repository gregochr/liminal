package org.gregochr.liminal.service;

/** Hears that something a user's screens show has changed. Never blocks. */
@FunctionalInterface
public interface UserNews {

    /** Something of this user's has changed. */
    void changed(long userId);
}
