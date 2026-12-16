package org.gregochr.liminal.model;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

/** A speaker or other playback target a user can choose. */
@Getter
@Setter
@NoArgsConstructor
@AllArgsConstructor
@Builder
public class PlaybackDevice {

    private String id;
    private String name;
    private String room;
    private String type;
    private boolean active;
}
