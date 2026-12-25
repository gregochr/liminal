/**
 * What is missing from the form, by field, as the server names them. Empty when it can be sent. Whether a
 * one-off's time has passed is left to the server: it rings by the server's clock and time zone, not this device's.
 */
export function alarmProblems({ type, days, date, time }) {
  const problems = {};
  if (!time) problems.wakeTime = 'Choose a time.';
  if (type === 'RECURRING') {
    if (!days.length) problems.days = 'Choose at least one day.';
  } else if (!date) {
    problems.date = 'Choose a date.';
  }
  return problems;
}

/** True for the one repeating alarm that is known not to ring: 01:00 to 01:59 on the Sunday clocks go forward. */
export function missesClockChange({ type, days, time }) {
  return type === 'RECURRING' && Boolean(days?.includes('SUNDAY')) && Boolean(time?.startsWith('01:'));
}

/** The chosen rooms that will not get as loud as `target`. */
export function cappedRooms(config, catalogue, target) {
  if (!config?.sonosEnabled || !catalogue?.sonos.available) return [];
  const chosen = new Set((config.sonosRooms ?? []).map(room => room.key));
  return catalogue.sonos.rooms.filter(
    room => chosen.has(room.key) && typeof room.volumeCap === 'number' && target > room.volumeCap,
  );
}
