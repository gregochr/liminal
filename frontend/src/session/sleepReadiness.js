/**
 * What is still missing before Sleep can start, as words for a sentence, or null when nothing is. With no
 * settings to judge by, nothing is claimed: the server decides.
 */
export function sleepMissing(config) {
  if (!config) return null;
  if (!config.sonosEnabled && !config.hueEnabled) return 'Sonos or Philips Hue';
  const missing = [];
  if (config.sonosEnabled && !config.sonosRooms?.length) missing.push('speaker rooms');
  if (config.sonosEnabled && !config.sleepFavourite) missing.push('a sleep favourite');
  if (config.hueEnabled && !config.hueGroups?.length) missing.push('Hue lights');
  return missing.length ? missing.join(' and ') : null;
}

/** One line on what Sleep will do with the present settings. */
export function sleepSummary(config) {
  if (!config) return 'Settings could not be loaded';
  const missing = sleepMissing(config);
  if (missing) return `Choose ${missing} in Settings`;
  const what = config.sonosEnabled ? config.sleepFavourite.name : 'Lights only';
  return `${what} \u00b7 ${config.sleepMinutes} min fade`;
}
