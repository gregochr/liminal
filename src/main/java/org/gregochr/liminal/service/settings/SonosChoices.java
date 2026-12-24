package org.gregochr.liminal.service.settings;

import org.gregochr.liminal.homecontrol.SonosCatalogue;
import org.gregochr.liminal.model.Choice;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Checks newly chosen rooms and favourites against sonos-service's catalogue, collecting what is wrong. */
final class SonosChoices {

    private final Map<String, SonosCatalogue.Room> rooms = new LinkedHashMap<>();
    private final Map<String, SonosCatalogue.Favourite> favourites = new LinkedHashMap<>();
    private final Map<String, String> fields;

    SonosChoices(SonosCatalogue catalogue, Map<String, String> fields) {
        catalogue.rooms().forEach(room -> rooms.put(room.key(), room));
        catalogue.favourites().forEach(favourite -> favourites.put(favourite.key(), favourite));
        this.fields = fields;
    }

    /** The chosen rooms with the catalogue's names; {@code added} are those not saved before. */
    List<Choice> rooms(List<String> chosen, Set<String> added, Map<String, String> savedNames) {
        if (!rooms.keySet().containsAll(added)) {
            fields.put("sonosRooms", "One of these rooms is no longer in Sonos. Choose again.");
        }
        return chosen.stream().map(key -> new Choice(key,
            rooms.containsKey(key) ? rooms.get(key).name() : savedNames.get(key))).toList();
    }

    /** The chosen favourite; if it is not the saved one it must be a radio station that can be played. */
    Choice favourite(String field, String key, Choice saved) {
        if (key == null) {
            return null;
        }
        SonosCatalogue.Favourite found = favourites.get(key);
        if (saved != null && key.equals(saved.key())) {
            return found == null ? saved : new Choice(key, found.name());
        }
        if (found == null) {
            fields.put(field, "This favourite is no longer in Sonos. Choose another.");
        } else if (!CatalogueService.offered(found)) {
            fields.put(field, "Choose a radio station that can be played.");
        }
        return new Choice(key, found == null ? null : found.name());
    }
}
