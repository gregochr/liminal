package org.gregochr.liminal.session;

import com.fasterxml.jackson.databind.node.ObjectNode;

/** What a fake service answers. */
record Answer(int status, boolean applied, String body) {

    static Answer problem(int status, boolean applied, String slug, String reason) {
        ObjectNode body = FakeApi.JSON.createObjectNode().put("type", "urn:home-control:problem:" + slug);
        if (reason != null) {
            body.put("reason", reason);
        }
        return new Answer(status, applied, body.toString());
    }

    static Answer refusal(FakeApi.Fault fault) {
        return switch (fault) {
            case OFFLINE -> problem(503, false, "device-offline", null);
            case UNKNOWN_KEY -> problem(404, false, "unknown-resource", null);
            case STALE -> problem(409, false, "stale", null);
            case FULL -> problem(429, false, "queue-full", null);
            default -> null;
        };
    }

    static ObjectNode of(FakeCommand command) {
        ObjectNode body = FakeApi.JSON.createObjectNode().put("commandId", command.id).put("command", command.name)
            .put("status", command.status);
        if (command.cancelReason != null) {
            body.put("cancelReason", command.cancelReason);
            if (command.byCommandId != null) {
                body.put("byCommandId", command.byCommandId);
            }
        }
        return body;
    }
}
