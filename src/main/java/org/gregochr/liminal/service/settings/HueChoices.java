package org.gregochr.liminal.service.settings;

import org.gregochr.liminal.homecontrol.HueCatalogue;
import org.gregochr.liminal.model.Choice;
import org.gregochr.liminal.service.FieldsException;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Checks newly chosen Hue rooms and zones against hue-service's catalogue. */
final class HueChoices {

    private static final String FIELD = "hueGroups";

    private final Map<String, HueCatalogue.Group> rooms = new LinkedHashMap<>();
    private final Map<String, HueCatalogue.Group> zones = new LinkedHashMap<>();

    HueChoices(HueCatalogue catalogue) {
        catalogue.rooms().forEach(room -> rooms.put("rooms/" + room.key(), room));
        catalogue.zones().forEach(zone -> zones.put("zones/" + zone.key(), zone));
    }

    /** The chosen groups with the catalogue's names; {@code added} are those not saved before. */
    List<Choice> choose(List<String> chosen, Set<String> added, Map<String, String> savedNames) {
        if (added.stream().anyMatch(resource -> group(resource) == null)) {
            throw refused("One of these is no longer in Hue. Choose again.");
        }
        chosen.stream().filter(zones::containsKey).forEach(zone -> chosen.stream().filter(rooms::containsKey)
            .filter(room -> added.contains(zone) || added.contains(room))
            .filter(room -> CatalogueService.overlap(zones.get(zone), rooms.get(room)))
            .findFirst()
            .ifPresent(room -> {
                throw refused(zones.get(zone).name() + " already includes " + rooms.get(room).name()
                    + ". Choose one of them.");
            }));
        return chosen.stream().map(resource -> new Choice(resource,
            group(resource) == null ? savedNames.get(resource) : group(resource).name())).toList();
    }

    private HueCatalogue.Group group(String resource) {
        return rooms.containsKey(resource) ? rooms.get(resource) : zones.get(resource);
    }

    private static FieldsException refused(String why) {
        return new FieldsException(Map.of(FIELD, why));
    }
}
