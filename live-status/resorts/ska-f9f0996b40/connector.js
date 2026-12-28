// Filzmoos from the lift company's own feed, the one its page of lifts and slopes draws from. It has ids and an open yes or no, nothing else:
// the names are the ones the page itself keeps for those ids. The page leaves out what the feed doesn't have (2a and 2b Piste Grossberg), and so do we.
const LIFTS = {
  9205: '4SB Grossberg', 9206: 'sixpack Mooslehen', 9207: '6er-KB Papageno', 9208: 'Verbindungslift Halsegg',
  9209: 'Schwaigalmlift', 9210: 'Geierberglift', 9211: 'Bögrainlift', 9212: 'Rettenegglift',
};
const SLOPES = {
  8685: '1a Piste Papageno', 8988: '1b Papageno', 945591: '1c Verbindungspiste',
  290508: '2 Familienabfahrt Grossberg a', 295814: '2 Familienabfahrt Grossberg b', 290509: '2 Grossberg Rote Abfahrt', 290510: '2 Grossberg Schwarze Abfahrt',
  8989: '2a Piste Grossberg', 8686: '2b Piste Grossberg', 8990: '3 Piste Halsegg', 8688: '4a Piste sixpack', 8991: '4b Piste sixpack',
  8992: '5 Piste Schwaigalm blau', 8689: '5 Piste Schwaigalm rot', 8690: '6 Piste Geierberg', 47983102: 'Funslope filZOO',
  8691: 'Piste Bögrain', 8692: 'Piste Rettenegg', 290511: 'Skiroute Halsegg', 290512: 'Verbindung Geierberg-Schwaigalm',
};
/** On our map these slopes hold a stretch that the others need to be reached or left. When one is closed while one of those is open, only a part
 *  can be closed, so its "closed" is unknown. */
const NEEDED_BY = {
  8685: [8988, 945591], // 1a: 1b and 1c start from it
  8691: [945591], // Bögrain: 1c ends on it
  290508: [290509, 290510, 8990], // 2 a: red and black cross it and end on it, 3 starts from it
  290509: [290510], // 2 red: black starts from it
  8990: [290511], // 3: the Halsegg ski route starts from it
  8688: [8990], // 4a: 3 ends on it
  8992: [290512], // 5 blue: the link from Geierberg ends on it
};

function requests(responses) {
  return responses.length ? [] : [{ url: 'https://filzmoos.ski/_w/skigebiet?id=FM' }];
}

function list(rows, names, kind) {
  if (!Array.isArray(rows) || !rows.length) throw new Error(`no ${kind}s in the feed`);
  // Ids without a name here are the cross-country track, the ski film and the routes for walking up.
  const found = rows.filter((r) => Object.hasOwn(names, r.id));
  if (!found.length) throw new Error(`none of the ${kind}s has an id we know`);
  return found.map((r) => ({ id: String(r.id), name: names[r.id], kind, status: r.offen === true ? 'open' : r.offen === false ? 'closed' : 'unknown' }));
}

function read(responses) {
  const feed = JSON.parse(responses[0].body);
  const slopes = list(feed.pisten, SLOPES, 'slope');
  const open = new Set(slopes.filter((s) => s.status === 'open').map((s) => Number(s.id)));
  for (const s of slopes) if (s.status === 'closed' && NEEDED_BY[s.id]?.some((id) => open.has(id))) s.status = 'unknown';
  return { items: [...list(feed.lifte, LIFTS, 'lift'), ...slopes] };
}
