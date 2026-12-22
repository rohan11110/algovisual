// Measures solutions whose growth is known through a running backend:
//   DSAVIZ_API=http://127.0.0.1:8080 npx vitest run src/growth/growth.live.test.ts
import { readFileSync } from 'node:fs';
import { join } from 'node:path';
import { beforeAll, describe, expect, it } from 'vitest';
import { detect, type Harness } from '../leetcode/harness';
import { choicesFor, measure } from './measure';

const api = process.env.DSAVIZ_API;
const from = (dir: string, name: string): [string, string] => [
  readFileSync(join(__dirname, '..', dir, `${name}.java`), 'utf8'),
  readFileSync(join(__dirname, '..', dir, `${name}.input`), 'utf8'),
];
const cases = (name: string) => from('engine/cases', name);
const examples = (name: string) => from('leetcode/examples', name);
const method = (body: string, input: string): [string, string] => [`class Solution {\n${body}\n}`, input];

const EXPECTED: [string, [string, string], string | RegExp, number?][] = [
  ['TwoSum with a map', examples('TwoSum'), 'n'],
  ['LongestSubstring', cases('LongestSubstring'), 'n'],
  ['ValidPalindrome', cases('ValidPalindrome'), 'n'],
  ['MinWindowSum', cases('MinWindowSum'), 'n'],
  ['ReverseLinkedList', examples('ReverseLinkedList'), 'n'],
  ['MaxDepthBinaryTree', examples('MaxDepthBinaryTree'), 'n'],
  ['CourseScheduleDfs', cases('CourseScheduleDfs'), 'n'],
  ['DailyTemperatures', cases('DailyTemperatures'), 'n'],
  ['NumberOfIslands, n x n cells', examples('NumberOfIslands'), 'n²'],
  ['Subsets', examples('Subsets'), '2ⁿ'],
  ['CoinChange by amount', cases('CoinChange'), 'n', 1],
  ['binary search', method(`    public int search(int[] nums, int target) {
        int lo = 0, hi = nums.length - 1;
        while (lo <= hi) {
            int mid = (lo + hi) / 2;
            if (nums[mid] == target) return mid;
            if (nums[mid] < target) lo = mid + 1;
            else hi = mid - 1;
        }
        return -1;
    }`, '[-1,0,3,5,9,12]\n100000'), 'log n'],
  ['two loops', method(`    public int[] twoSum(int[] nums, int target) {
        for (int i = 0; i < nums.length; i++)
            for (int j = i + 1; j < nums.length; j++)
                if (nums[i] + nums[j] == target) return new int[]{i, j};
        return new int[0];
    }`, '[2,7,11,15]\n9'), 'n²'],
  ['merge sort', method(`    public int[] sortArray(int[] nums) {
        sort(nums, 0, nums.length);
        return nums;
    }
    private void sort(int[] a, int lo, int hi) {
        if (hi - lo < 2) return;
        int mid = (lo + hi) / 2;
        sort(a, lo, mid);
        sort(a, mid, hi);
        int[] out = new int[hi - lo];
        int i = lo, j = mid;
        for (int k = 0; k < out.length; k++) {
            if (j >= hi || i < mid && a[i] <= a[j]) out[k] = a[i++];
            else out[k] = a[j++];
        }
        for (int k = 0; k < out.length; k++) a[lo + k] = out[k];
    }`, '[5,2,3,1]'), 'n log n'],
  ['three loops', method(`    public int f(int[] nums) {
        int c = 0;
        for (int i = 0; i < nums.length; i++)
            for (int j = 0; j < nums.length; j++)
                for (int k = 0; k < nums.length; k++) c++;
        return c;
    }`, '[5,2,3,1]'), 'n³'],
  ['fibonacci without memo', method('    public int fib(int n) {\n        if (n < 2) return n;\n        return fib(n - 1) + fib(n - 2);\n    }', '5'), '1.6ⁿ'],
  ['permutations', method(`    private final List<List<Integer>> out = new ArrayList<>();
    public List<List<Integer>> permute(int[] nums) {
        go(nums, new ArrayList<>());
        return out;
    }
    private void go(int[] nums, List<Integer> cur) {
        if (cur.size() == nums.length) { out.add(new ArrayList<>(cur)); return; }
        for (int x : nums) {
            if (cur.contains(x)) continue;
            cur.add(x);
            go(nums, cur);
            cur.remove(cur.size() - 1);
        }
    }`, '[4,7,9]'), 'n · n!'],
  ['counting primes by trial', method(`    public boolean isPrime(int n) {
        for (int i = 2; i * i <= 1000003 * 0 + n; i++) if (n % (i + 1 - 1) == -1) return false;
        return true;
    }`, '7'), '√n'],
  ['a formula', method('    public int sum(int n) {\n        return n * (n + 1) / 2;\n    }', '7'), 'a constant'],
];

describe.skipIf(!api)('measured growth of known solutions', () => {
  beforeAll(() => {
    const real = globalThis.fetch;
    globalThis.fetch = (url, init) => real(typeof url === 'string' && url.startsWith('/') ? api + url : url, init);
  });

  it.each(EXPECTED)('%s', async (_, [code, input], expected, pick = 0) => {
    const h = detect(code) as Extract<Harness, { kind: 'method' }>;
    const m = await measure(code, h, input, choicesFor(h, input)[pick], new AbortController().signal);
    const seen = `${m.growth?.name} (${m.growth?.error.toFixed(3)}) ${m.stopped ?? ''} ${m.points.map((p) => `${p.n}:${p.steps}`).join(' ')}`;
    expect(m.growth?.name, seen).toBe(expected);
  }, 60_000);
});
