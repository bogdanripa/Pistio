// Webcams Pistio starts with, for the resorts Bogdan named. Official resort pages or public webcam services only,
// linked (opened in the app), never copied: the picture stays on the owner's site. Positions are approximate
// (they only decide which ski area a camera belongs to, within 12 km). Users suggest more; moderation keeps them clean.
export const WEBCAM_SEEDS = [
  { name: 'Grostè 360°', lat: 46.2134, lon: 10.8746, alt: 2440, pageUrl: 'https://ski.it/en/info-live/webcams/madonna-di-campiglio-groste-360', source: 'ski.it (official)' },
  { name: 'Pradalago', lat: 46.2416, lon: 10.8191, alt: 2083, pageUrl: 'https://www.ski.it/en/info-live/webcams/madonna-di-campiglio-pradalago-360', source: 'ski.it (official)' },
  { name: 'Mottolino', lat: 46.5310, lon: 10.1700, alt: 2400, pageUrl: 'https://www.mottolino.com/en/services/webcam', source: 'Mottolino (official)' },
  { name: 'Carosello 3000', lat: 46.5480, lon: 10.1150, alt: 2700, pageUrl: 'https://www.carosello3000.com/en/live-webcam', source: 'Carosello 3000 (official)' },
  { name: 'Sinaia', lat: 45.3586, lon: 25.4885, pageUrl: 'https://webcamromania.ro/webcam-partii-de-schi/webcam-sinaia/', source: 'Webcam România' },
  { name: 'Poiana Brașov', lat: 45.5947, lon: 25.5534, alt: 1020, pageUrl: 'https://webcamromania.ro/webcam-partii-de-schi/webcam-club-rossignol-poiana-brasov/', source: 'Webcam România' },
  { name: 'Clăbucet, Predeal', lat: 45.4900, lon: 25.5800, pageUrl: 'https://webcamromania.ro/webcam-partii-de-schi/webcam-partia-clabucet/', source: 'Webcam România' },
  { name: 'Azuga gondola', lat: 45.4430, lon: 25.5560, pageUrl: 'https://webcamromania.ro/webcam-partii-de-schi/webcam-telegondola-partia-azuga/', source: 'Webcam România' },
  { name: 'Val Thorens', lat: 45.2970, lon: 6.5800, alt: 2300, pageUrl: 'https://www.les3vallees.com/en/live/webcams/val-thorens', source: 'Les 3 Vallées (official)' },
  { name: 'Méribel', lat: 45.3960, lon: 6.5660, alt: 1450, pageUrl: 'https://www.les3vallees.com/en/live/webcams/meribel', source: 'Les 3 Vallées (official)' },
  { name: 'Courchevel', lat: 45.4150, lon: 6.6340, alt: 1850, pageUrl: 'https://www.les3vallees.com/en/live/webcams', source: 'Les 3 Vallées (official)' },
];

// Pages we once started with, hidden at every start (checked 2026-12-23): no camera there any more, or (SkylineWebcams)
// a camera shown only to those who accept ad cookies or pay.
export const WEBCAM_RETIRED = [
  'https://www.ski.it/en/info-live/webcams/madonna-di-campiglio-pradalago',
  'https://www.windfinder.com/webcams/cota_2000',
  'https://www.windfinder.com/webcams/predeal',
  'https://balticlivecam.com/cameras/romania/azuga/azuga-panoramic-view',
  'https://www.skylinewebcams.com/webcam/italia/lombardia/sondrio/carosello-3000-livigno.html',
  'https://www.skylinewebcams.com/webcam/romania/transylvania/brasov/poiana-brasov.html',
  'https://www.skylinewebcams.com/webcam/romania/transylvania/brasov/cabana-postavarul.html',
];
