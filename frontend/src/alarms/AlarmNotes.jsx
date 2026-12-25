import { cappedRooms, missesClockChange } from './rules.js';

export default function AlarmNotes({ config, catalogue, target, type, days, time }) {
  return (
    <>
      {cappedRooms(config, catalogue, target).map(room => (
        <p className="note" key={room.key}>
          {room.name} is capped at {room.volumeCap}%, so it will not get louder than that.
        </p>
      ))}
      {missesClockChange({ type, days, time }) && (
        <p className="note">
          A repeating alarm between 01:00 and 01:59 does not ring on the Sunday the clocks go forward.
        </p>
      )}
    </>
  );
}
