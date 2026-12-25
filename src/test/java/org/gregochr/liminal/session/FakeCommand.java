package org.gregochr.liminal.session;

import java.time.Instant;

/** A command as a fake service holds it. */
final class FakeCommand {

    String id;
    String name;
    String resource;
    String status = "running";
    String cancelReason;
    String byCommandId;
    String clientId;
    Instant enqueuedAt;
    Instant finishedAt;
    Instant doneAt;
    Runnable effect;
    boolean fails;
}
