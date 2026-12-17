// Runs every LeetCode example through a live API: DSAVIZ_API=http://127.0.0.1:8080 npm test
import { readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';
import { describe, expect, it } from 'vitest';
import { buildProgram, detect } from './harness';

const API = process.env.DSAVIZ_API;
const dir = join(__dirname, 'examples');

const EXPECTED: Record<string, string> = {
  TwoSum: '[0, 1]\n',
  LongestSubstring: '3\n',
  ValidPalindrome: 'true\n',
  ReverseLinkedList: '[5, 4, 3, 2, 1]\n',
  MaxDepthBinaryTree: '3\n',
  NumberOfIslands: '3\n',
  Subsets: '[[], [1], [1, 2], [1, 2, 3], [1, 3], [2], [2, 3], [3]]\n',
  ClimbingStairs: '8\n',
  LRUCache: 'get(1) = 1\nget(2) = -1\nget(1) = -1\nget(3) = 3\nget(4) = 4\n',
  MergeIntervals: '[[1, 6], [8, 10], [15, 18]]\n',
  LinkedListCycle: 'true\n',
  RotateArray: 'nums = [5, 6, 7, 1, 2, 3, 4]\n',
  RedundantConnection: '[2, 3]\n',
  RangeSumQuery: 'sumRange(1,3) = 15\nsumRange(0,4) = 26\n',
  CountSmallerNumbers: '[2, 1, 1, 0]\n',
  SingleNumber: '4\n',
  GroupAnagrams: '',
  LowestCommonAncestor: '',
};

async function run(source: string) {
  const res = await fetch(`${API}/api/v1/runs`, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ code: source, stdin: '' }),
  });
  const { id } = (await res.json()) as { id: string };
  for (let i = 0; i < 60; i++) {
    const view = await (await fetch(`${API}/api/v1/runs/${id}`)).json();
    if (view.status !== 'queued' && view.status !== 'running') return view.result;
    await new Promise((r) => setTimeout(r, 500));
  }
  throw new Error('run did not finish');
}

describe.skipIf(!API)('LeetCode examples on the live API', () => {
  const files = readdirSync(dir).filter((f) => f.endsWith('.java'));
  it.each(files)('%s', { timeout: 60_000 }, async (f) => {
    const name = f.slice(0, -5);
    const code = readFileSync(join(dir, f), 'utf8');
    const input = readFileSync(join(dir, `${name}.input`), 'utf8');
    const program = buildProgram(code, detect(code), input);
    const result = await run(program.source);
    expect(result.compileErrors, program.source).toEqual([]);
    expect(result.status, result.stderr).toBe('completed');
    if (name === 'GroupAnagrams') expect(result.stdout).toMatch(/bat/);
    else expect(result.stdout).toBe(EXPECTED[name]);
    // The visualization starts on the call into the user's code.
    expect(result.events.some((e: { type: string; line?: number }) => e.type === 'line' && e.line === program.startLine)).toBe(true);
  });
});
