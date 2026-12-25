const PAGE = 'https://www.ischgl.com/en/winter/silvretta-arena/open-facilities';
/** The status is only an icon: a tick or a cross. Any other icon is unknown. */
const ICONS = { open: 'open', closed: 'closed' };
const GRADES = ['Easy', 'Medium', 'Difficult', 'D. route', 'E. route'];

/** The lifts and all the slopes are two views of the same page. */
function requests(responses, ctx) {
  return responses.length ? [] : [{ url: `${PAGE}?type=lift` }, { url: `${PAGE}?type=slope` }];
}

const tidy = (html) => text(html || '').replace(/\s+/g, ' ').trim();
const first = (re, html) => (re.exec(html) || [])[1];

/** Hours Vienna is ahead of UTC: 2 from the last Sunday of March to the last Sunday of October (01:00 UTC), else 1. */
function viennaOffset(y, m, d, h, min) {
  const change = (month) => { const last = new Date(Date.UTC(y, month, 0)); return Date.UTC(y, month - 1, last.getUTCDate() - last.getUTCDay(), 1); };
  const utc = Date.UTC(y, m - 1, d, h - 1, min);
  return utc >= change(3) && utc < change(10) ? 2 : 1;
}

/** One view: its rows, and "Last update 25.12.2026, 09:25 o'clock" below them. */
function view(response, what) {
  const html = response.body, start = html.indexOf('id="accordion-facilities"');
  if (start < 0) throw new Error(`no list of ${what} (accordion-facilities) on the page`);
  const list = html.slice(start), rows = list.split('<div class="accordion-item facilities-accordion-item">').slice(1);
  if (!rows.length) throw new Error(`the list of ${what} is empty`);
  const said = /Last update\s+(\d\d)\.(\d\d)\.(\d{4}),\s+(\d\d):(\d\d)/.exec(list);
  if (!said) throw new Error(`no time of the last update under the list of ${what}`);
  const [, d, m, y, h, min] = said;
  return { rows, at: `${y}-${m}-${d}T${h}:${min}:00+0${viennaOffset(...[y, m, d, h, min].map(Number))}:00` };
}

function parts(row) {
  const icon = first(/facilities-accordion-item__status-icon--([\w-]+)/, row) || '';
  const name = tidy(first(/facilities-accordion-grid__name">\s*<h5[^>]*>([\s\S]*?)<\/h5>/, row));
  if (!name) throw new Error('a row without a name');
  return { name, status: Object.hasOwn(ICONS, icon) ? ICONS[icon] : 'unknown', type: first(/facilities-accordion-grid__typ">([\s\S]*?)<\/div>/, row) || '' };
}

function read(responses, ctx) {
  const lifts = view(responses[0], 'lifts'), slopes = view(responses[1], 'slopes'), items = [];
  for (const row of lifts.rows) {
    const { name, status, type } = parts(row), code = tidy(type);
    if (!/^[A-Z]\d+$/.test(code)) throw new Error(`a lift without its code: ${name}`);
    items.push({ id: code, name: `${code} ${name}`, kind: 'lift', status });
  }
  for (const row of slopes.rows) {
    const { name, status, type } = parts(row), grade = first(/title="([^"]+)"/, type);
    if (!GRADES.includes(grade)) throw new Error(`a slope without a grade we know: ${name}`);
    const number = tidy(type.replace(/<span class="status__letter">[^<]*<\/span>/, ''));
    // Their id on the map, with the number: 14 and 21 have the same one there.
    const id = first(/focus=(R_\d+)/, row);
    if (!id) throw new Error(`a slope without its id: ${name}`);
    items.push({ id: `${id} ${number}`.trim(), name: number && number !== name ? `${number} ${name}` : name, kind: 'slope', status });
  }
  return { updatedAt: lifts.at < slopes.at ? lifts.at : slopes.at, items };
}
