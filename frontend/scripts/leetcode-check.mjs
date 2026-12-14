// Drives the running app through the LeetCode flow (code without main) and saves screenshots.
//   node scripts/leetcode-check.mjs [baseUrl]
import { mkdirSync } from 'node:fs';
import { dirname, join } from 'node:path';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';

const base = process.argv[2] ?? 'http://127.0.0.1:5173';
const out = join(dirname(fileURLToPath(import.meta.url)), '..', 'screenshots', 'leetcode');
mkdirSync(out, { recursive: true });

const browser = await chromium.launch().catch(() => chromium.launch({ channel: 'chrome' }));
const page = await browser.newPage({ viewport: { width: 1440, height: 900 } });
const problems = [];
page.on('pageerror', (e) => problems.push(`pageerror: ${e.message}`));
page.on('console', (m) => m.type() === 'error' && problems.push(`console: ${m.text()}`));
const fail = (msg) => { problems.push(msg); };

async function visualize() {
  await page.click('text=Visualize execution');
  await page.waitForSelector('.controls', { timeout: 30000 });
  const label = await page.textContent('.step-count');
  const next = await page.textContent('.cm-line-next').catch(() => '');
  return { label, next: next.trim() };
}

async function stepTo(fraction) {
  const count = Number((await page.textContent('.step-count')).match(/of (\d+)/)[1]);
  const cur = Number((await page.textContent('.step-count')).match(/Step (\d+)/)[1]) - 1;
  const target = Math.round(cur + (count - 1 - cur) * fraction);
  await page.focus('body');
  for (let s = cur; s < target; s++) await page.keyboard.press('ArrowRight');
  await page.waitForTimeout(150);
}

await page.goto(`${base}/visualize`);
for (const [i, [name, frac]] of [['TwoSum', 0.6], ['MaxDepthBinaryTree', 0.5], ['ReverseLinkedList', 0.6], ['NumberOfIslands', 0.3], ['LRUCache', 0.7]].entries()) {
  await page.selectOption('.sample-pick select', name);
  const input = await page.inputValue('.method-input textarea');
  const { label, next } = await visualize();
  console.log(`${name}: input ${JSON.stringify(input)} -> ${label}, starts at: ${next}`);
  await page.screenshot({ path: join(out, `${i + 1}a-${name}-start.png`) });
  await stepTo(frac);
  await page.screenshot({ path: join(out, `${i + 1}b-${name}.png`) });
  console.log(`  output: ${JSON.stringify(await page.textContent('.output pre'))}, objects: ${await page.locator('.heap [data-node]').count()}`);
  await page.click('text=Edit code');
  const editorText = await page.textContent('.cm-content');
  if (editorText.includes('Added by the visualizer')) fail(`${name}: driver still shown after Edit code`);
}

// Paste a new LeetCode answer: valid parentheses, a stack problem.
await page.click('.cm-content');
await page.keyboard.press('ControlOrMeta+a');
await page.keyboard.press('Delete');
await page.evaluate(() => navigator.clipboard?.writeText?.('').catch(() => {}));
const code = `class Solution {
public boolean isValid(String s) {
Deque<Character> stack = new ArrayDeque<>();
for (char c : s.toCharArray()) {
if (c == '(') stack.push(')');
else if (c == '[') stack.push(']');
else if (c == '{') stack.push('}');
else if (stack.isEmpty() || stack.pop() != c) return false;
}
return stack.isEmpty();
}
}`;
await page.keyboard.insertText(code);
await page.waitForTimeout(200);
console.log(`pasted: signature ${await page.textContent('.method-input-head code')}, default input ${JSON.stringify(await page.inputValue('.method-input textarea'))}`);
await page.fill('.method-input textarea', 'Input: s = "([]{})"\nOutput: true');
const r = await visualize();
console.log(`isValid: ${r.label}, starts at: ${r.next}`);
await page.focus('body');
await page.keyboard.press('End');
await page.waitForTimeout(150);
console.log(`  output: ${JSON.stringify(await page.textContent('.output pre'))}`);
await page.screenshot({ path: join(out, '6-ValidParentheses-end.png') });
await page.click('text=Edit code');

// A bad input shows a clear message instead of a compile error.
await page.fill('.method-input textarea', 's = 42');
await page.click('text=Visualize execution');
await page.waitForSelector('.banner.error');
console.log(`bad input: ${await page.textContent('.banner.error')}`);
await page.screenshot({ path: join(out, '7-bad-input.png') });

await browser.close();
if (problems.length) {
  console.error(problems.join('\n'));
  process.exit(1);
}
console.log(`screenshots in ${out}`);
