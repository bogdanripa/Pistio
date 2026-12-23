// The first listings: Snow Fest, from the organizer's page (https://www.snow-fest.ro/#evenimente), dates as listed in issue 159 on 23 December 2026.
// Staff import them as drafts from their page, check them against the organizer's site and publish them by hand. Importing
// twice changes nothing. No pins (no venue is confirmed) and no pictures (we have no rights to theirs).

const audience = { any: [{ home: ['RO'] }, { current: ['RO'] }] };
const trip = (key, title, startDate, endDate, locality, country, tz, extra = {}) => ({
  key: `snow-fest/${key}`,
  data: {
    title: { en: title, ro: title },
    description: {
      en: `Snow Fest's ski week in ${locality}. The programme and what the price includes are on the event's website.`,
      ro: `Săptămâna de schi Snow Fest în ${locality}. Programul și ce include prețul sunt pe site-ul evenimentului.`,
    },
    organizer: 'Snow Fest', category: 'festival', locality, country, tz, startDate, endDate, availability: 'unknown',
    url: `https://www.snow-fest.ro/events/${key}`, audience, ...extra,
  },
});

export const SNOW_FEST = [
  trip('serre-chevalier-2027', 'Chill & Thrill by Snow Fest', '2027-01-02', '2027-01-09', 'Serre Chevalier', 'FR', 'Europe/Paris'),
  trip('ski-livigno-2027-wo', 'Italian Snow Fest #weekone', '2027-01-03', '2027-01-09', 'Livigno', 'IT', 'Europe/Rome', { availability: 'soldOut' }),
  trip('ski-livigno', 'Italian Snow Fest #weektwo', '2027-01-09', '2027-01-16', 'Livigno', 'IT', 'Europe/Rome'),
  trip('l3v', 'Snow Fest Val Thorens', '2027-03-13', '2027-03-20', 'Val Thorens', 'FR', 'Europe/Paris'),
  trip('l2a', 'Snow Fest Les 2 Alpes', '2027-03-20', '2027-03-27', 'Les Deux Alpes', 'FR', 'Europe/Paris'),
];
