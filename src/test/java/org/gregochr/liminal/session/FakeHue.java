package org.gregochr.liminal.session;

import com.fasterxml.jackson.databind.JsonNode;
import org.gregochr.liminal.homecontrol.Reported;

import java.io.IOException;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** A fake hue-service: groups of lights. */
final class FakeHue extends FakeApi {

    static final class Group {

        boolean on = true;
        BigDecimal brightness = BigDecimal.valueOf(50);
    }

    final Map<String, Group> groups = new LinkedHashMap<>();

    FakeHue(Sim sim, String... paths) throws IOException {
        super(sim);
        for (String path : paths) {
            groups.put(path, new Group());
        }
    }

    @Override
    List<String> resources() {
        return List.copyOf(groups.keySet());
    }

    @Override
    Reported reported(String resource) {
        Group group = groups.get(resource);
        return new Reported(true, false, null, null, null, null, null, null, null, group.on, group.brightness, null);
    }

    @Override
    Runnable command(String method, String resource, String rest, JsonNode body) {
        Group group = groups.get(resource);
        return switch (rest) {
            case "off" -> () -> {
                group.on = false;
                cancel(resource, "overridden");
                done.add("off " + resource);
            };
            case "light" -> () -> {
                group.on = body.path("on").asBoolean();
                group.brightness = body.get("brightness").decimalValue();
                cancel(resource, "overridden");
                done.add("light " + resource + " " + group.brightness);
            };
            default -> throw new AssertionError("Not a command: " + method + " " + resource + " " + rest);
        };
    }

    @Override
    void rampInstalled(String resource, FakeRamp ramp) {
        groups.get(resource).on = true;
    }

    @Override
    void rampEnded(String resource, FakeRamp ramp) {
        Group group = groups.get(resource);
        group.brightness = ramp.to;
        group.on = !ramp.thenOff;
        done.add("ramp-end " + resource);
    }
}
