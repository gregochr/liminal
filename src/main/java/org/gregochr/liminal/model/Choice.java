package org.gregochr.liminal.model;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/**
 * Something chosen in Settings: what home-control calls it, and the name it showed when it was chosen.
 *
 * @param key a room or favourite key, or a Hue resource such as {@code rooms/lounge}
 * @param name the catalogue's name for it
 */
@Embeddable
public record Choice(
        @Column(name = "choice_key") String key,
        @Column(name = "choice_name") String name) {
}
