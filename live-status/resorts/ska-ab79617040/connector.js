const LIFTS = 'https://www.valgardena.it/it/vacanze-invernali-dolomiti/piste-e-impianti/impianti-aperti/';
const HUB = 'https://tourism.api.opendatahub.com/v1/ODHActivityPoi';
/** The Dolomiti Superski valleys on our map, by the alliance's own numbers. */
const VALLEYS = { 1: 'Cortina', 3: 'Alta Badia', 4: 'Val Gardena', 5: 'Val di Fassa', 6: 'Arabba', 12: 'Civetta' };
/** The tourist office's word next to its icon. Any other word is unknown. */
const WORDS = { aperto: 'open', aperta: 'open', chiuso: 'closed', chiusa: 'closed' };
/** The parts of the tourist office's list we read: every lift, or only those by number that are on our map. */
const LIFT_PARTS = {
  Arabba: null, Marmolada: null,
  Corvara: ['1', '2', '19', '20', '23', '27', '29'],
  Colfosco: ['34', '36', '39', '40'],
  'San Cassiano': ['9', '11', '12'],
  'La Villa': ['3', '5', '6', '55'],
  'Canazei - Belvedere': ['102', '103', '104', '105', '106', '107', '108', '123', '130'],
  'Campitello Col Rodella': ['154', '155'],
  'Selva - Dantercepies': ['30', '31', '40', '41', '42'],
  'Selva - Plan de Gralba': ['33', '45', '47', '48', '49'],
  'Selva - Passo Sella': ['55'],
  'S. Cristina - Ciampinoi - Selva': ['29'],
};
/** The hub has the lifts too, but looks at them only every two hours. We take those the tourist office doesn't list. */
const HUB_LIFTS = '12_685 12_686 12_688 12_689 12_708 12_709 1_214 1_215 1_216 1_217 1_218 1_259 1_260'.split(' ');
/** Every slope of Arabba counts. Of the valleys next door, only these reach onto our map. */
const NEXT_SLOPES = [
  '12_6550873 12_6550880 12_6550882 12_6550885 12_6550888 12_6550890 12_6550904 12_6550909',
  '1_215840 1_215841 1_215862 1_215868 1_215874 1_215881 1_215883 1_215891 1_215901 1_215903 1_215915',
  '3_1774621196 3_215669 3_215680 3_215681 3_215682 3_215688 3_215693 3_215694 3_215695 3_215699 3_215700 3_215708 3_215713 3_215720 3_215722 3_215726 3_215732 3_215738 3_215740 3_215741 3_215749 3_215756 3_215763 3_215764 3_215765 3_609791 3_609792 3_64162268 3_64165076 3_805336210 3_805336213 3_80533627',
  '4_18442188 4_216093 4_216094 4_216097 4_216105 4_216111 4_216112 4_216115 4_216131 4_216177 4_216179 4_216180 4_216181 4_216182 4_216185 4_216200 4_216201 4_216219 4_76408941 4_79388405 4_862518910',
  '5_215999 5_216013 5_216019 5_216021 5_216033 5_216044 5_216045 5_216046 5_216048 5_216052 5_216061 5_216062 5_30122634 5_609795',
].flatMap((ids) => ids.split(' '));

function requests(responses, ctx) {
  if (responses.length) return [];
  const list = Object.keys(VALLEYS).map((v) => `"${v}"`).join(',');
  const query = {
    pagenumber: 1, pagesize: 1000, source: 'dss',
    fields: 'Id,IsOpen,Active,Number,Detail.it.Title',
    rawfilter: `and(in(SyncSourceInterface,"dssslopebase","dssliftbase"),in(Mapping.dss.regionId,${list}))`,
  };
  return [{ url: LIFTS }, { url: `${HUB}?${Object.entries(query).map(([k, v]) => `${k}=${encodeURIComponent(v)}`).join('&')}` }];
}

const tidy = (html) => text(html || '').replace(/\s+/g, ' ').trim();
const first = (re, html) => (re.exec(html) || [])[1];
const word = (w) => (Object.hasOwn(WORDS, w.toLowerCase()) ? WORDS[w.toLowerCase()] : 'unknown');

function officeLifts(body) {
  const html = body.replace(/<script[\s\S]*?<\/script>/g, ''), start = html.indexOf('<div class="col type">'), seen = new Set(), out = [];
  if (start < 0) throw new Error('no list of lifts on the page');
  let part = '';
  for (const row of html.slice(start).split(/(?=<div class="row (?:row-caption )?gx-3 cq-align-items-start">)/).slice(1)) {
    if (row.startsWith('<div class="row row-caption')) { part = tidy(first(/<div class="col">([\s\S]*?)<\/div>/, row)); continue; }
    if (!Object.hasOwn(LIFT_PARTS, part) || /icon-skibus/.test(row)) continue;
    const number = tidy(first(/number"><b[^>]*>([\s\S]*?)<\/b>/, row)), name = tidy(first(/<div><b>([\s\S]*?)<\/b>/, row));
    seen.add(part);
    if ((LIFT_PARTS[part] && !LIFT_PARTS[part].includes(number)) || name === 'Mickey Mouse') continue; // 40 is also a carpet
    if (!name) throw new Error(`a lift without a name under "${part}"`);
    const label = `${number} ${name}`.trim();
    out.push({ id: label, name: label, kind: 'lift', status: word(tidy(first(/data-bs-title="([^"]*)"/, row))) });
  }
  for (const p of Object.keys(LIFT_PARTS)) if (!seen.has(p)) throw new Error(`no lifts under "${p}"`);
  return out;
}

function hubItems(body) {
  const answer = JSON.parse(body), out = [];
  if (!Array.isArray(answer.Items)) throw new Error('no list from the Open Data Hub');
  if (answer.TotalPages > 1) throw new Error('the Open Data Hub has more than one page');
  const valleys = new Set();
  for (const x of answer.Items) {
    const [, kind, id, valley] = /:dss:(slope|lift):((\d+)_\d+)$/.exec(x.Id) || [];
    const name = tidy(x['Detail.it.Title']);
    if (kind === 'slope') valleys.add(valley);
    if (!id || !name || x.Active !== true || !(kind === 'lift' ? HUB_LIFTS.includes(id) : valley === '6' || NEXT_SLOPES.includes(id))) continue;
    out.push({ id: `${kind} ${id}`, name: `${tidy(x.Number)} ${name}`.trim(), kind, status: x.IsOpen === true ? 'open' : x.IsOpen === false ? 'closed' : 'unknown' });
  }
  for (const v of Object.keys(VALLEYS)) if (!valleys.has(v)) throw new Error(`no slopes of ${VALLEYS[v]} from the Open Data Hub`);
  return out;
}

function read(responses, ctx) {
  return { items: [...officeLifts(responses[0].body), ...hubItems(responses[1].body)] };
}
