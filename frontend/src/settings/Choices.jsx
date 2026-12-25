import { useState } from 'react';
import PickerRow from './PickerRow.jsx';
import RoomPicker from './RoomPicker.jsx';
import FavouritePicker from './FavouritePicker.jsx';
import HuePicker from './HuePicker.jsx';
import { describeChoice, favouriteChoices, hueChoices, roomChoices } from './choices.js';

const FAVOURITES = { wakeFavourite: 'Wake Up Favourite', sleepFavourite: 'Sleep Favourite' };

/** The rooms, favourites and lights, each shown from the settings and picked from the catalogue. */
export default function Choices({ cfg, change, catalogue, onOpenPicker }) {
  const [picking, setPicking] = useState(null);
  const rooms = roomChoices(catalogue);
  const favourites = favouriteChoices(catalogue);
  const lights = hueChoices(catalogue);
  const loading = !catalogue;
  const sonos = { service: 'Sonos', available: catalogue?.sonos.available === true, loading };
  const hue = { service: 'Hue', available: catalogue?.hue.available === true, loading };

  const open = (name) => {
    onOpenPicker();
    setPicking(name);
  };
  const close = () => setPicking(null);
  const done = (patch) => {
    change(patch);
    close();
  };

  return (
    <div className="config-section">
      <div className="section-title">Playback</div>
      <div className="config-card">
        <PickerRow
          {...sonos}
          label="Speaker Rooms"
          empty="None chosen"
          choices={(cfg.sonosRooms ?? []).map(r => describeChoice({ id: r.key, name: r.name }, rooms, sonos.available))}
          onOpen={() => open('sonosRooms')}
        />
        {Object.entries(FAVOURITES).map(([field, label]) => (
          <PickerRow
            key={field}
            {...sonos}
            label={label}
            empty="None chosen"
            choices={cfg[field]
              ? [describeChoice({ id: cfg[field].key, name: cfg[field].name }, favourites, sonos.available)]
              : []}
            onOpen={() => open(field)}
          />
        ))}
        {cfg.hueEnabled && (
          <PickerRow
            {...hue}
            label="Hue Rooms and Zones"
            empty="None chosen"
            choices={(cfg.hueGroups ?? []).map(g => describeChoice({ id: g.resource, name: g.name }, lights, hue.available))}
            onOpen={() => open('hueGroups')}
          />
        )}
      </div>

      {picking === 'sonosRooms' && (
        <RoomPicker offered={rooms} chosen={cfg.sonosRooms ?? []} onCancel={close} onDone={v => done({ sonosRooms: v })} />
      )}
      {FAVOURITES[picking] && (
        <FavouritePicker
          // The choice in hand belongs to one of the two settings.
          key={picking}
          title={FAVOURITES[picking]}
          offered={favourites}
          chosen={cfg[picking] ?? null}
          onCancel={close}
          onDone={v => done({ [picking]: v })}
        />
      )}
      {picking === 'hueGroups' && (
        <HuePicker offered={lights} chosen={cfg.hueGroups ?? []} onCancel={close} onDone={v => done({ hueGroups: v })} />
      )}
    </div>
  );
}
