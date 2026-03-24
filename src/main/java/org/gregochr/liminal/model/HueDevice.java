package org.gregochr.liminal.model;

/**
 * A selectable Philips Hue room returned by the bridge.
 *
 * @param id   the grouped_light resource ID used for brightness control
 * @param name the room name (e.g. "Living Room")
 */
public record HueDevice(String id, String name) {}
