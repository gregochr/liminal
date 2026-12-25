package org.gregochr.liminal.service.settings;

import org.gregochr.liminal.service.FieldsException;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

/** What can be told of a settings request without asking a service: every field is there and well formed. */
final class SettingsShape {

    /** More than any house has, and few enough to fit what a session saves. */
    static final int MOST_CHOICES = 16;

    static final int SHORTEST_SLEEP = 5;
    static final int LONGEST_SLEEP = 90;

    private static final String KEY = "[a-z][a-z0-9_]{0,31}";
    private static final Pattern ROOM_OR_FAVOURITE = Pattern.compile(KEY);
    private static final Pattern GROUP = Pattern.compile("(rooms|zones)/" + KEY);
    private static final String MISSING = "This is missing.";

    private final Map<String, String> fields = new LinkedHashMap<>();

    private SettingsShape() {
    }

    static void check(SettingsRequest request) {
        SettingsShape shape = new SettingsShape();
        shape.required("sonosEnabled", request.sonosEnabled());
        shape.required("hueEnabled", request.hueEnabled());
        shape.sleep(request);
        shape.list("sonosRooms", keys(request.sonosRooms()), ROOM_OR_FAVOURITE);
        shape.list("hueGroups", resources(request.hueGroups()), GROUP);
        shape.favourite("wakeFavourite", request.wakeFavourite());
        shape.favourite("sleepFavourite", request.sleepFavourite());
        if (!shape.fields.isEmpty()) {
            throw new FieldsException(shape.fields);
        }
    }

    private static List<String> keys(List<SettingsRequest.Ref> refs) {
        return refs == null ? null : refs.stream().map(ref -> ref == null ? null : ref.key()).toList();
    }

    private static List<String> resources(List<SettingsRequest.GroupRef> refs) {
        return refs == null ? null : refs.stream().map(ref -> ref == null ? null : ref.resource()).toList();
    }

    private void required(String field, Object value) {
        if (value == null) {
            fields.put(field, MISSING);
        }
    }

    private void sleep(SettingsRequest request) {
        Integer minutes = request.sleepMinutes();
        if (minutes == null || minutes < SHORTEST_SLEEP || minutes > LONGEST_SLEEP) {
            fields.put("sleepMinutes",
                "Choose between " + SHORTEST_SLEEP + " and " + LONGEST_SLEEP + " minutes.");
        }
        if (!"linear".equals(request.sleepCurve()) && !"logarithmic".equals(request.sleepCurve())) {
            fields.put("sleepCurve", "Choose linear or logarithmic.");
        }
    }

    private void list(String field, List<String> values, Pattern pattern) {
        if (values == null) {
            fields.put(field, MISSING);
        } else if (values.size() > MOST_CHOICES) {
            fields.put(field, "Choose no more than " + MOST_CHOICES + ".");
        } else if (!values.stream().allMatch(value -> value != null && pattern.matcher(value).matches())) {
            fields.put(field, "One of these is not a choice on offer.");
        } else if (new HashSet<>(values).size() != values.size()) {
            fields.put(field, "Choose each one only once.");
        }
    }

    private void favourite(String field, SettingsRequest.Ref ref) {
        if (ref != null && !Objects.toString(ref.key(), "").matches(KEY)) {
            fields.put(field, "This is not a favourite on offer.");
        }
    }
}
