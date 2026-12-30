// Every page of banskoski.com carries the same board (its "lifts-menu"): a row per lift and slope, with an icon for its status.
const STATUS = { open: 'open', close: 'closed' };

// A slope of theirs whose upper or lower part other slopes need: "closed" isn't believed while one of those is open.
const NEEDED_BY = {
  'slope-kolarski': ['slope-balkaniada'], // 4 ends on 1
  'slope-balkaniada': ['slope-banderitsa', 'slope-todorka'], // 2 and 6 start on 4
  'slope-shiligarnik-2': ['slope-strazhite', 'slope-ski-road-2'], // 12 starts on 10, and the way to the road goes over its end
  'slope-strazhite': ['slope-ski-road-2'], // the road starts where 12 ends
};

function requests(responses, ctx) {
  return responses.length ? [] : [{ url: 'https://www.banskoski.com/en/page/lifts-and-ski-slopes' }];
}

function rows(html, kind) {
  return html.split(/<div class="row nospace">/).slice(1).map((row) => {
    const name = text((row.match(/<span class="title">([\s\S]*?)<\/span>/) || [])[1] || '').trim();
    if (!name) throw new Error(`a ${kind} without a name`);
    const icon = (row.match(/<span class="status">\s*<img[^>]*\/icons\/([\w-]+)\.png/) || [])[1];
    const number = kind === 'slope' && (row.match(/<span class="image">\s*<img[^>]*\/icons\/(\d+)(?:-new)?\.png/) || [])[1];
    return {
      id: `${kind}-${name.toLowerCase().replace(/[^a-z0-9]+/g, '-')}`,
      name: number ? `${number} ${name}` : name,
      kind,
      status: Object.hasOwn(STATUS, icon) ? STATUS[icon] : 'unknown',
    };
  });
}

function read(responses, ctx) {
  const { status, body } = responses[0];
  if (status !== 200) throw new Error(`the page answered ${status}`);
  const lifts = body.indexOf('<h3>Ski lifts</h3>'), slopes = body.indexOf('<h3>Ski slopes</h3>', lifts), end = body.indexOf('Working hours', slopes);
  if (lifts < 0 || slopes < 0 || end < 0) throw new Error('the list of lifts and slopes is not on the page');
  const items = [...rows(body.slice(lifts, slopes), 'lift'), ...rows(body.slice(slopes, end), 'slope')];
  const open = new Set(items.filter((i) => i.status === 'open').map((i) => i.id));
  return { items: items.map((i) => (i.status === 'closed' && (NEEDED_BY[i.id] || []).some((id) => open.has(id)) ? { ...i, status: 'unknown' } : i)) };
}
