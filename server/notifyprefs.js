// Which notifications someone wants. Stored per person in users.notify_prefs ({ type: false } turns one off).
// Every push type checks it on the server; "Need help" always rings.

/** The notification types people can turn off, by the app's names for them. All on by default. */
export const NOTIFY_TYPES = ['requests', 'friendDays', 'messages', 'groups', 'arrival', 'briefing', 'season', 'snow', 'updates',
  // Events: the switch over all of them, new listings, reminders and changes for the ones I'm going to, and what their organizers write.
  'events', 'eventsNew', 'eventReminders', 'eventMessages'];

/** SQL that is true when [userCol]'s person has not turned [type] off. */
export function allows(type, userCol = 'user_id') {
  if (!NOTIFY_TYPES.includes(type)) throw new Error(`unknown notification type ${type}`);
  return `NOT EXISTS (SELECT 1 FROM users nu WHERE nu.id = ${userCol} AND nu.notify_prefs->>'${type}' = 'false')`;
}
