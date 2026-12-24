/** What an alarm will play, or do, with the present settings. */
export function wakeLabel(config) {
  if (!config) return 'Settings not loaded';
  if (config.sonosEnabled) return config.wakeFavourite?.name ?? 'No favourite chosen';
  return config.hueEnabled ? 'Lights only' : 'Nothing switched on';
}
