// Wire values. These MUST stay exactly equal to java.time.DayOfWeek's constant
// names: Alarm.days is a List<DayOfWeek> bound straight from the request body,
// and Jackson matches enum names exactly. Sending 'Mon' here made every
// recurring-alarm save fail with a 400 that the UI silently discarded.
//
// DAYS is also the ordering key for grouping alarms, and the values the server
// returns, so display labels are kept separate rather than derived.
export const DAYS = ['MONDAY', 'TUESDAY', 'WEDNESDAY', 'THURSDAY', 'FRIDAY', 'SATURDAY', 'SUNDAY'];
const DAYS_FULL = ['Monday', 'Tuesday', 'Wednesday', 'Thursday', 'Friday', 'Saturday', 'Sunday'];
const DAYS_SHORT = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'];

export const dayShort = (day) => DAYS_SHORT[DAYS.indexOf(day)] || day;
export const dayFull = (day) => DAYS_FULL[DAYS.indexOf(day)] || day;
