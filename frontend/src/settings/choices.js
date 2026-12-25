/**
 * How a saved choice stands against what the service offers now. `saved` and `offered` entries are
 * {id, name, pinned}. While the service cannot be read nothing is claimed about the choice.
 */
export function describeChoice(saved, offered, available) {
  const found = available ? offered.find(entry => entry.id === saved.id) : undefined;
  return {
    id: saved.id,
    name: found?.name ?? saved.name,
    missing: available && !found,
    unpinned: found ? !found.pinned : false,
  };
}

export const roomChoices = (catalogue) =>
  (catalogue?.sonos.rooms ?? []).map(room => ({ id: room.key, name: room.name, pinned: room.pinned }));

export const favouriteChoices = (catalogue) =>
  (catalogue?.sonos.favourites ?? []).map(f => ({ id: f.key, name: f.name, pinned: f.pinned }));

export const hueChoices = (catalogue) => [
  ...(catalogue?.hue.rooms ?? []).map(r => ({ id: r.resource, name: r.name, pinned: r.pinned, kind: 'room' })),
  ...(catalogue?.hue.zones ?? []).map(z => ({ id: z.resource, name: z.name, pinned: z.pinned, kind: 'zone', rooms: z.rooms })),
];

/** The name of the chosen entry that stops `entry` being chosen too, or null: a zone and its room clash. */
export function clashOf(entry, chosenIds, offered) {
  const clash = offered.find(other => chosenIds.has(other.id)
    && ((entry.kind === 'zone' && entry.rooms.includes(other.id))
      || (other.kind === 'zone' && other.rooms.includes(entry.id))));
  return clash?.name ?? null;
}

const FIELD_NAMES = {
  sonosEnabled: 'Sonos',
  sonosRooms: 'Speaker rooms',
  wakeFavourite: 'Wake-up favourite',
  sleepFavourite: 'Sleep favourite',
  sleepMinutes: 'Sleep fade length',
  sleepCurve: 'Fade curve',
  hueEnabled: 'Philips Hue',
  hueGroups: 'Hue rooms and zones',
};

/** The name a person knows for a field the server rejected, including `sonosRooms[0].key`. */
export function fieldName(field) {
  return FIELD_NAMES[field.split(/[.[]/)[0]] ?? field;
}
