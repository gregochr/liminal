// The shapes of docs/STEP-9G.md section 3.9.
export const config = (over = {}) => ({
  sonosEnabled: true,
  sonosRooms: [{ key: 'bedroom', name: 'Bedroom' }],
  wakeFavourite: { key: 'classic-fm', name: 'Classic FM' },
  sleepFavourite: { key: 'calm', name: 'Calm' },
  sleepMinutes: 35,
  sleepCurve: 'logarithmic',
  hueEnabled: true,
  hueGroups: [{ resource: 'rooms/bedroom', name: 'Bedroom lights' }],
  ...over,
})

export const catalogue = (over = {}) => ({
  sonos: {
    available: true,
    rooms: [
      { key: 'bedroom', name: 'Bedroom', volumeCap: 40, pinned: true },
      { key: 'kitchen', name: 'Kitchen', volumeCap: null, pinned: false },
    ],
    favourites: [
      { key: 'classic-fm', name: 'Classic FM', pinned: true },
      { key: 'calm', name: 'Calm', pinned: true },
      { key: 'jazz', name: 'Jazz', pinned: false },
    ],
  },
  hue: {
    available: true,
    rooms: [
      { resource: 'rooms/bedroom', name: 'Bedroom lights', pinned: true },
      { resource: 'rooms/hall', name: 'Hall', pinned: false },
    ],
    zones: [{ resource: 'zones/upstairs', name: 'Upstairs', pinned: true, rooms: ['rooms/bedroom'] }],
  },
  ...over,
})

export const session = (over = {}) => ({
  phase: 'RUNNING',
  volume: 30,
  targetVolume: null,
  startAt: '2026-12-24T07:00:00Z',
  endAt: '2026-12-24T07:30:00Z',
  ...over,
})

export const liveState = (over = {}) => ({ sleep: null, wakes: [], snoozes: [], banners: [], alarms: 'mark-1', ...over })

export const alarm = (over = {}) => ({
  id: 7,
  alarmType: 'RECURRING',
  days: ['MONDAY'],
  date: null,
  wakeTime: '07:00:00',
  startVolume: 10,
  targetVolume: 30,
  rampDurationMinutes: 20,
  enabled: true,
  ...over,
})
