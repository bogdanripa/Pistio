// Store pictures with a headline each: node tools/store/pictures.cjs <folder with ios-campiglio/ and android-campiglio/> <out folder>
// Order matters: the first three are what Pistio leads with (see friends, a route that fits, meet up).
const { chromium } = require('playwright');
const { readFileSync, mkdirSync } = require('node:fs');
const { join } = require('node:path');
const [from, out] = process.argv.slice(2);
const b64 = (file) => readFileSync(file).toString('base64');
const font = b64(join(__dirname, '../../site/assets/anton.woff2'));
const PICTURES = [
  ['01-friends-on-the-map', 'See your friends', 'on the slopes', 'friends-on-the-slopes'],
  ['52a-map-and-steps-to-george', 'Get a route that', 'fits your level', 'route-that-fits'],
  ['29a-group-directions', 'Meet up fast,', 'a way for each', 'meet-up'],
  ['44-open-lifts-and-slopes', 'Know what’s', 'open today', 'open-today'],
  ['52d-on-the-way-to-george', 'Every turn,', 'out loud', 'every-turn'],
  ['12-meeting-points', 'The spot you all', 'reach soonest', 'meeting-points'],
  ['10-crew-chat', 'Talk to everyone', 'in one tap', 'chat'],
  ['55-saying-take-me-to-folgarida', 'Just say', 'where to', 'say-where'],
];
(async () => {
  const browser = await chromium.launch();
  for (const [phone, width, height] of [['ios', 1320, 2868], ['android', 1080, 2400]]) {
    mkdirSync(join(out, phone), { recursive: true });
    const page = await browser.newPage({ viewport: { width, height } });
    for (const [i, [file, first, second, name]] of PICTURES.entries()) {
      await page.setContent(`<style>@font-face{font-family:Anton;src:url(data:font/woff2;base64,${font})}
        body{margin:0;height:100vh;overflow:hidden;text-align:center;background:radial-gradient(90vw 50vw at 90% 100%,rgba(0,216,204,.45),transparent),linear-gradient(#020B22,#051840 45%,#0A2A8A)}
        h1{margin:0;padding-top:7.5vw;height:29vw;font:400 11.6vw/1.14 Anton;text-transform:uppercase;color:#fff;white-space:nowrap}
        h1 span{display:block}h1 span+span{color:#00D8CC}
        img{display:block;margin:5vw auto 0;width:78vw;padding:2.2vw;background:#0b1430;border-radius:11vw;box-sizing:border-box;box-shadow:0 0 0 .4vw #2b3c70,0 6vw 14vw rgba(0,0,0,.5)}
        </style><h1><span>${first}</span><span>${second}</span></h1><img src="data:image/png;base64,${b64(join(from, `${phone}-campiglio`, `${file}.png`))}">`);
      await page.evaluate(() => Promise.all([document.fonts.load('10px Anton'), document.images[0].decode()]));
      const wide = await page.evaluate(() => { const r = document.createRange(); return Math.max(...[...document.querySelectorAll('h1 span')].map((s) => { r.selectNodeContents(s); return r.getBoundingClientRect().width; })) / innerWidth; });
      if (wide > 0.94) throw new Error(`"${first} ${second}" is too wide`);
      await page.screenshot({ path: join(out, phone, `${String(i + 1).padStart(2, '0')}-${name}.png`) });
    }
  }
  await browser.close();
})();
