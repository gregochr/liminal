package org.gregochr.liminal.service.engine;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * What a person is told when music could not be played. The engine gives codes, the services' own among them; only
 * the sentences here ever reach a screen, so no code, address or key can.
 */
final class FailureSentences {

    /** For a code nobody has written a sentence for. */
    static final String UNKNOWN = "Something went wrong with the music.";

    private static final Map<String, String> SENTENCES = new HashMap<>();

    static {
        say("The music system could not be reached.", "connection-refused", "no-answer", "shutting-down",
            "api-disabled");
        say("No speaker is online.", "no room is online", "device-offline");
        say("The speakers did not do what they were asked.", "device-timeout", "device-error", "failed");
        say("The speakers were busy or had just changed.", "rate-limited", "queue-full", "stale", "superseded",
            "cancelled", "group-changed", "regroup-mismatch", "no-coordinator", "no-group");
        say("That favourite cannot be played.", "unplayable", "no-playable-uri");
        say("A room or favourite you chose cannot be found. Please check your settings.", "not-found",
            "unknown-resource", "invalid-key", "pin-unmatched", "catalogue-changed");
        say("A speaker's volume cannot be changed.", "fixed-volume");
        say("The music did not start playing.", "it did not start playing");
        say("liminal could not play your wake-up music.", "liminal could not play your wake-up music.");
    }

    private FailureSentences() {
    }

    private static void say(String sentence, String... codes) {
        List.of(codes).forEach(code -> SENTENCES.put(code, sentence));
    }

    static String of(String reason) {
        return SENTENCES.getOrDefault(String.valueOf(reason), UNKNOWN);
    }
}
