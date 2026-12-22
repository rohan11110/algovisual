import { describe, expect, it } from 'vitest';
import { detect, matchArgs, parseInput, type Harness, type Value, Num } from '../leetcode/harness';
import { choices, enlarge } from './enlarge';
import { fit, inWords, type Point } from './fit';

type M = Extract<Harness, { kind: 'method' }>;
const plain = (v: Value): unknown => (v instanceof Num ? Number(v.raw) : Array.isArray(v) ? v.map(plain) : v);

function grown(sig: string, input: string, n: number, pick = 0) {
  const { method } = detect(`class Solution { public int f(${sig}) { return 0; } }`) as M;
  const { values, pos } = matchArgs(method, parseInput(input));
  const all = choices(method.params, values);
  const out = enlarge(method.params, values, all[pick], n, pos);
  return { ...out, values: out.values.map(plain) as never[], names: all.map((c) => c.names.join('+')) };
}
const isSorted = (xs: number[]) => xs.every((x, i) => i === 0 || xs[i - 1] <= x);

describe('larger inputs', () => {
  it('keeps numbers sorted, different, repeated or in place as in the example', () => {
    const sorted = grown('int[] nums, int target', '[-1,0,3,5,9,12]\n9', 100);
    expect(sorted.n).toBe(100);
    expect(sorted.values[0]).toHaveLength(100);
    expect(isSorted(sorted.values[0])).toBe(true);
    expect(new Set(sorted.values[0]).size).toBe(100);
    expect(sorted.values[1]).toBe(9);
    expect(sorted.names).toEqual(['nums', 'target']);

    const mixed = grown('int[] nums', '[7,2,15,11]', 64).values[0] as number[];
    expect(isSorted(mixed)).toBe(false);
    expect(new Set(mixed).size).toBe(64);
    expect(new Set(grown('int[] nums', '[2,0,2,1,1,0]', 50).values[0])).toEqual(new Set([0, 1, 2]));
    expect([...(grown('int[] nums', '[3,0,1]', 10).values[0] as number[])].sort((a, b) => a - b)).toEqual([0, 1, 2, 3, 4, 6, 7, 8, 9, 10]);
  });

  it('repeats text, so palindromes, brackets and anagrams stay what they are', () => {
    const { values, n } = grown('String s', '"abba"', 32);
    expect(n).toBe(32);
    expect(values[0]).toBe([...(values[0] as string)].reverse().join(''));
    const two = grown('String s, String t', '"ace"\n"abcde"', 50);
    expect([(two.values[0] as string).length, (two.values[1] as string).length]).toEqual([30, 50]);
  });

  it('keeps a number that states a length right', () => {
    const merge = grown('int[] nums1, int m, int[] nums2, int n', '[1,2,3,0,0,0]\n3\n[2,5,6]\n3', 60);
    expect(merge.values.map((v: unknown) => (Array.isArray(v) ? v.length : v))).toEqual([60, 30, 30, 30]);
  });

  it('keeps edges between nodes that exist, pointing the same way', () => {
    const { values, n } = grown('int numCourses, int[][] prerequisites', '4\n[[1,0],[2,0],[3,1],[3,2]]', 40);
    expect(n).toBe(40);
    expect(values[0]).toBe(40);
    expect(values[1]).toHaveLength(40);
    for (const [a, b] of values[1] as [number, number][]) {
      expect(a).toBeGreaterThan(b);
      expect(a).toBeLessThan(40);
      expect(b).toBeGreaterThanOrEqual(0);
    }
    const weighted = grown('int[][] times, int n, int k', '[[2,1,1],[2,3,1],[3,4,1]]\n4\n2', 20);
    for (const e of weighted.values[0] as number[][]) {
      expect(e).toHaveLength(3);
      expect(Math.min(e[0], e[1])).toBeGreaterThanOrEqual(1);
      expect(Math.max(e[0], e[1])).toBeLessThanOrEqual(20);
    }
  });

  it('grows grids both ways, and lists of intervals by rows', () => {
    const grid = grown('char[][] grid', '[["1","0","1"],["0","1","0"],["1","1","1"]]', 12).values[0] as string[][];
    expect([grid.length, grid[0].length]).toEqual([12, 12]);
    const spans = grown('int[][] intervals', '[[1,3],[2,6],[8,10],[15,18]]', 40).values[0] as number[][];
    expect(spans).toHaveLength(40);
    for (const [a, b] of spans) expect(a).toBeLessThanOrEqual(b);
    const table = grown('int[][] matrix, int target', '[[1,3,5,7],[10,11,16,20],[23,30,34,60]]\n3', 30).values[0] as number[][];
    expect(isSorted(table.flat())).toBe(true);
    const triangle = grown('List<List<Integer>> triangle', '[[2],[3,4],[6,5,7]]', 9).values[0] as number[][];
    expect(triangle.map((r) => r.length)).toEqual([1, 2, 3, 4, 5, 6, 7, 8, 9]);
    const lists = grown('int[][] graph', '[[1,2],[3],[3],[]]', 10).values[0] as number[][];
    expect(Math.max(...lists.flat())).toBeLessThan(10);
  });

  it('keeps a search tree one, and finds nodes given by value in it', () => {
    const { values } = grown('TreeNode root, TreeNode p, TreeNode q', '[6,2,8,0,4,7,9]\n2\n8', 15);
    expect(values[0]).toEqual([8, 4, 12, 2, 6, 10, 14, 1, 3, 5, 7, 9, 11, 13, 15]);
    expect(values[0]).toContain(values[1]);
    expect(values[0]).toContain(values[2]);
  });

  it('offers a number to grow, and nothing when nothing can', () => {
    expect(grown('int n', '3', 500)).toMatchObject({ n: 500, values: [500] });
    expect(grown('int[] coins, int amount', '[1,2,5]\n11', 99, 1)).toMatchObject({ n: 99, values: [[1, 2, 5], 99] });
    const { method } = detect('class Solution { public int f(boolean b) { return 0; } }') as M;
    expect(choices(method.params, [true])).toEqual([]);
  });

  it('gives the same inputs every time', () => {
    expect(grown('int[] nums', '[7,2,15,11]', 64)).toEqual(grown('int[] nums', '[7,2,15,11]', 64));
  });
});

describe('growth rates', () => {
  const sizes = [2, 3, 4, 5, 6, 8, 10, 12, 16, 20, 24, 32, 48, 64, 96, 128, 192, 256, 384, 512, 768, 1024, 1536, 2048];
  const points = (f: (n: number) => number, max = Infinity): Point[] =>
    sizes.filter((n) => n <= max).map((n) => ({ n, steps: Math.round(f(n)) }));
  const fact = (n: number): number => (n < 2 ? 1 : n * fact(n - 1));

  it.each<[string, (n: number) => number, number?]>([
    ['a constant', () => 7],
    ['log n', (n) => 4 * Math.floor(Math.log2(n)) + 5],
    ['√n', (n) => 3 * Math.floor(Math.sqrt(n)) + 4],
    ['n', (n) => 3 * n + 4],
    ['n', (n) => 5 * n + 20 + (n % 7)],
    ['n log n', (n) => 6 * n * Math.log2(n) + 9 * n + 3],
    ['n²', (n) => 2 * n * n + 5 * n + 4],
    ['n²', (n) => (n * (n - 1)) / 2 + 6 * n, 1024],
    ['n³', (n) => n ** 3 / 6 + n * n, 256],
    ['2ⁿ', (n) => 6 * 2 ** n + 3, 20],
    ['1.6ⁿ', (n) => 3 * 1.618 ** n, 32],
    ['3ⁿ', (n) => 2 * 3 ** n, 14],
    ['n!', (n) => 5 * fact(n) + 2 * n, 10],
  ])('recognizes %s', (name, f, max) => {
    expect(fit(points(f, max))?.name).toBe(name);
  });

  it('recognizes real measurements', () => {
    const read = (s: string) => s.split(' ').map((x) => ({ n: Number(x.split(':')[0]), steps: Number(x.split(':')[1]) }));
    // Two Sum: at some sizes the first numbers happen to be the answer.
    expect(fit(read('2:13 3:18 4:23 8:43 14:10 16:83 32:163 48:243 64:10 96:483 128:10 192:963 256:10 384:10 512:2563 768:3843 1024:5123 1536:7683 2048:10243'))?.name).toBe('n');
    expect(fit(read('2:4 3:7 4:13 5:22 6:37 7:61 8:100 9:163 10:265 12:697 14:1828 16:4789 20:32836 24:225073 28:1542685 32:10573732'))?.name).toBe('1.6ⁿ');
    expect(fit(read('2:43 3:173 4:833 5:4805 6:32567 7:253979 8:2239709'))?.name).toBe('n · n!');
  });

  it('says nothing when there is too little to go on or nothing fits', () => {
    expect(fit(points((n) => n, 5))).toBeNull();
    expect(fit(sizes.map((n, i) => ({ n, steps: i % 2 ? 10 : 10_000 })))).toBeNull();
    expect(fit([])).toBeNull();
  });

  it('puts the growth into words', () => {
    const square = points((n) => n * n);
    expect(inWords(square, fit(square))).toBe('An input twice as large takes about 4 times the work (from 1,024 to 2,048).');
    const two = points((n) => 5 * 2 ** n, 20);
    expect(inWords(two, fit(two))).toBe('Making the input one larger multiplies the work by about 2.0.');
  });
});
