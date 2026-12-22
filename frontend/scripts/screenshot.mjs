// Drives the running app (vite dev server + backend API) in headless Chromium and saves screenshots
// of a few samples at interesting steps. Fails on any page error or console error.
//
//   node scripts/screenshot.mjs [baseUrl]     (default http://127.0.0.1:5173)
import { mkdirSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';

const base = process.argv[2] ?? 'http://127.0.0.1:5173';
const out = join(dirname(fileURLToPath(import.meta.url)), '..', 'screenshots');
mkdirSync(out, { recursive: true });

// [sample, fraction of the way through the steps]
const SHOTS = [
  ['BstInsert', 0.85],
  ['MazeBfs', 0.6],
  ['EditDistance', 0.6],
  ['LinkedListReverse', 0.7],
  ['GraphBfs', 0.6],
  ['MatrixSpiral', 0.3],
  ['FibRecursive', 0.25],
  ['WordFrequency', 0.9],
  ['UncaughtException', 1],
  ['CompileErrorSample', null],
];

// Playwright's own Chromium if it is installed, else the system Google Chrome.
const browser = await chromium.launch().catch(() => chromium.launch({ channel: 'chrome' }));
const page = await browser.newPage({ viewport: { width: 1440, height: 900 } });
const problems = [];
page.on('pageerror', (e) => problems.push(`pageerror: ${e.message}`));
page.on('console', (m) => m.type() === 'error' && problems.push(`console: ${m.text()}`));

await page.goto(`${base}/visualize`);
await page.screenshot({ path: join(out, '00-start.png') });

for (const [i, [name, at]] of SHOTS.entries()) {
  await page.selectOption('.sample-pick select', name);
  await page.click('text=Visualize execution');
  if (at === null) {
    await page.waitForSelector('.compile-errors', { timeout: 30000 });
  } else {
    await page.waitForSelector('.controls', { timeout: 30000 });
    const count = Number((await page.textContent('.step-count')).match(/of (\d+)/)[1]);
    const target = Math.round((count - 1) * at);
    await page.focus('body');
    await page.keyboard.press('Home');
    for (let s = 0; s < target; s++) await page.keyboard.press('ArrowRight');
    await page.waitForTimeout(150);
    const view = (await page.textContent('.tab.on')).trim();
    await page.screenshot({ path: join(out, `${String(i + 1).padStart(2, '0')}-${name}.png`) });
    // The memory view of the same step.
    await page.locator('.tab', { hasText: 'Memory' }).click();
    await page.waitForTimeout(150);
    const arrows = await page.locator('svg.arrows path.edge').count();
    const nodes = await page.locator('.heap [data-node]').count();
    console.log(`${name}: step ${target + 1}/${count}, view ${view}; memory: ${nodes} objects, ${arrows} arrows`);
  }
  await page.screenshot({ path: join(out, `${String(i + 1).padStart(2, '0')}-${name}${at === null ? '' : '-memory'}.png`) });
  if (at !== null) await page.click('text=Edit code');
}

await browser.close();
if (problems.length) {
  console.error(problems.join('\n'));
  process.exit(1);
}
console.log(`screenshots in ${out}`);
