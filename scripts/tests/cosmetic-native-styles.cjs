const assert = require('node:assert/strict');
const fs = require('node:fs');
const path = require('node:path');
const { chromium } = require('playwright');

(async () => {
  const root = path.resolve(__dirname, '../..');
  const output = process.argv[2];
  const baseline = process.argv[3];
  const candidate = fs.readFileSync(path.join(root, 'app/src/main/assets/adblock/content/cosmetic-procedural.js'), 'utf8');
  const browser = await chromium.launch({ headless: true, args: ['--no-sandbox'] });
  const samples = [];
  try {
    for (let round = 0; round < (baseline ? 3 : 1); round++) {
      for (const variant of baseline ? (round % 2 ? ['candidate', 'baseline'] : ['baseline', 'candidate']) : ['candidate']) {
        const page = await browser.newPage();
        try {
          await page.goto('about:blank');
          await page.addScriptTag({ content: variant === 'baseline' ? fs.readFileSync(baseline, 'utf8') : candidate });
          const session = await page.context().newCDPSession(page);
          await session.send('Performance.enable');
          await page.evaluate(() => {
            const sheet = document.createElement('style'); document.head.append(sheet);
            window.cosmetic = MidoriCosmetics.create(styles => {
              sheet.textContent = styles.map(item => `${item.selector}{${item.declarations}}`).join('\n');
            });
            document.body.innerHTML = '<main>Article</main>' + '<span>text</span>'.repeat(4096);
            cosmetic.update([
              { selector: [{ type: 'css-selector', arg: '.overlay' }] },
              { selector: [{ type: 'css-selector', arg: '.content' }], action: { type: 'style', arg: 'opacity: 1 !important' } },
              { selector: [{ type: 'css-selector', arg: '.content' }], action: { type: 'style', arg: 'max-height: none !important' } },
            ].map(JSON.stringify));
          });
          const before = await session.send('Performance.getMetrics');
          const start = Date.now();
          const immediate = await page.evaluate(() => {
            const overlay = document.createElement('div'); overlay.className = 'overlay'; overlay.textContent = 'Overlay';
            const content = document.createElement('article'); content.className = 'content';
            content.style.cssText = 'opacity:0.1;max-height:1px'; content.textContent = 'Delivered content';
            document.body.append(overlay, content);
            return getComputedStyle(overlay).display === 'none' && getComputedStyle(content).opacity === '1' && getComputedStyle(content).maxHeight === 'none';
          });
          await page.waitForFunction(() => {
            const overlay = document.querySelector('.overlay'), content = document.querySelector('.content');
            return overlay && content && getComputedStyle(overlay).display === 'none' && getComputedStyle(content).opacity === '1' && getComputedStyle(content).maxHeight === 'none';
          }, null, { timeout: 30000 });
          const latencyMs = Date.now() - start;
          const after = await session.send('Performance.getMetrics');
          const metric = (values, name) => values.metrics.find(item => item.name === name).value;
          await session.send('HeapProfiler.collectGarbage');
          const heap = metric(await session.send('Performance.getMetrics'), 'JSHeapUsedSize');
          const restored = await page.evaluate(() => {
            cosmetic.update([]);
            return getComputedStyle(document.querySelector('.overlay')).display !== 'none' &&
              getComputedStyle(document.querySelector('.content')).opacity === '0.1' &&
              cosmetic.retention().nodes === 0 && cosmetic.retention().attributes === 0;
          });
          assert.equal(restored, true);
          if (variant === 'candidate') assert.equal(immediate, true);
          samples.push({ round, variant, immediate, latencyMs,
            taskMs: (metric(after, 'TaskDuration') - metric(before, 'TaskDuration')) * 1000, heap });
        } finally { await page.close(); }
      }
    }
    const template = fs.readFileSync(path.join(root, 'app/src/androidTest/assets/cosmetic-retention.html'), 'utf8');
    const page = await browser.newPage();
    try {
      await page.route('http://localhost/**', route => route.fulfill({ contentType: 'text/html', body: template.replace('/*SOURCE*/', () => candidate) }));
      await page.goto('http://localhost/fixture');
      const result = await page.evaluate(() => runRetention(3));
      assert.equal(result.ok, true, result.error);
      samples.push({ retention: result });
    } finally { await page.close(); }
    const report = { scope: 'Android content script in headless Chromium, synthetic document; not whole-browser or live-site timings', samples };
    if (output) fs.writeFileSync(output, JSON.stringify(report, null, 2));
    console.log(JSON.stringify(report));
  } finally { await browser.close(); }
})().catch(error => { console.error(error); process.exitCode = 1; });
