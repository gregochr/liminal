package org.gregochr.liminal.model;

import lombok.*;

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
