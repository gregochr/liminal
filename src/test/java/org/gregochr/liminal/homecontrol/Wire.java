package org.gregochr.liminal.homecontrol;

import static org.assertj.core.api.Assertions.assertThat;

import au.com.dius.pact.core.model.V4Interaction;
import au.com.dius.pact.core.model.V4Pact;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import java.util.List;

/** Readers for the messages of liminal's pacts. */
final class Wire {

    private static final ObjectMapper JSON = new ObjectMapper();

    private Wire() {
    }

    /**
     * Applies a message with the follower's own reader, after a snapshot of the same epoch.
     *
     * @param pact the pact
     * @param description the message's description
     * @param listener what hears it
     * @return the follower's state afterwards
     */
    static EventMirror follow(V4Pact pact, String description, HomeControlListener listener) {
        EventMirror mirror = new EventMirror(listener);
        String opening = "{\"type\":\"snapshot\",\"epoch\":\"" + PactBodies.EPOCH + "\",\"seq\":0,"
            + "\"data\":{\"resources\":{}}}";
        assertThat(mirror.apply(PactBodies.EPOCH + "-0", opening, true, () -> { })).isTrue();
        assertThat(mirror.apply(PactBodies.EPOCH + "-1", message(pact, description).toString(), false, () -> { }))
            .isTrue();
        return mirror;
    }

    /**
     * The content of the message with this description, parsed.
     *
     * @param pact the pact
     * @param description the message's description
     * @return the JSON
     */
    static JsonNode message(V4Pact pact, String description) {
        String text = pact.getInteractions().stream().filter(V4Interaction.AsynchronousMessage.class::isInstance)
            .map(V4Interaction.AsynchronousMessage.class::cast)
            .filter(message -> description.equals(message.getDescription()))
            .map(message -> message.getContents().getContents().valueAsString())
            .findFirst().orElseThrow(() -> new AssertionError("The pact has no message " + description));
        try {
            return JSON.readTree(text);
        } catch (JacksonException e) {
            throw new AssertionError("The message " + description + " is not JSON", e);
        }
    }

    /**
     * Asserts that a pact holds exactly these interactions, by description.
     *
     * @param pact the pact
     * @param descriptions every description it must hold
     */
    static void assertHasExactly(V4Pact pact, List<String> descriptions) {
        assertThat(pact.getInteractions()).extracting(interaction -> interaction.getDescription())
            .containsExactlyInAnyOrderElementsOf(descriptions);
    }
}
