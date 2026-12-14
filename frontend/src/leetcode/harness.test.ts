import { readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';
import { describe, expect, it } from 'vitest';
import { buildProgram, defaultInput, detect, hasMain, InputError, Num, parseClasses, parseInput, unsupported } from './harness';

const dir = join(__dirname, 'examples');
const examples = readdirSync(dir)
  .filter((f) => f.endsWith('.java'))
  .map((f) => ({
    name: f.slice(0, -5),
    code: readFileSync(join(dir, f), 'utf8'),
    input: readFileSync(join(dir, f.replace(/\.java$/, '.input')), 'utf8'),
  }));

describe('detect', () => {
  it('runs code with its own main as it is', () => {
    expect(detect('public class Main { public static void main(String[] a) {} }')).toEqual({ kind: 'main' });
    expect(detect('void main() { IO.println(1); }')).toEqual({ kind: 'main' });
  });

  it('ignores main in comments and strings', () => {
    expect(hasMain('// static void main(String[] a)\nclass Solution { String s = "void main("; public int f() { return 1; } }')).toBe(false);
  });

  it('finds the public method of Solution, not private helpers', () => {
    const h = detect(examples.find((e) => e.name === 'NumberOfIslands')!.code);
    expect(h.kind).toBe('method');
    if (h.kind !== 'method') return;
    expect(h.method.name).toBe('numIslands');
    expect(h.method.params).toEqual([{ type: 'char[][]', name: 'grid' }]);
    expect(h.method.returnType).toBe('int');
  });

  it('reads generic, varargs and C-style array parameters', () => {
    const [c] = parseClasses('class Solution { public List<List<Integer>> f(Map<String, List<Integer>> m, int... xs, final int ys[]) { return null; } }');
    expect(c.methods[0].returnType).toBe('List<List<Integer>>');
    expect(c.methods[0].params).toEqual([
      { type: 'Map<String,List<Integer>>', name: 'm' },
      { type: 'int[]', name: 'xs' },
      { type: 'int[]', name: 'ys' },
    ]);
  });

  it('treats a class with a constructor and public methods as a design problem', () => {
    const h = detect(examples.find((e) => e.name === 'LRUCache')!.code);
    expect(h).toMatchObject({ kind: 'design', cls: 'LRUCache' });
  });

  it('explains when there is nothing to call', () => {
    expect(detect('interface Foo {}').kind).toBe('none');
  });

  it('reports parameter types it cannot build', () => {
    expect(unsupported(detect('class Solution { public Node cloneGraph(Node node) { return node; } }'))).toEqual(['Node']);
  });
});

describe('parseInput', () => {
  it('reads one value per line, as in a LeetCode test case', () => {
    const args = parseInput('[2,7,11,15]\n9');
    expect(args.map((a) => a.name)).toEqual([null, null]);
    expect(args[1].value).toEqual(new Num('9'));
  });

  it('reads the example line, ignoring Input: and everything from Output:', () => {
    const args = parseInput('Input: s = "a,b", k = -2\nOutput: 3\nExplanation: ...');
    expect(args).toEqual([
      { name: 's', value: 'a,b' },
      { name: 'k', value: new Num('-2') },
    ]);
  });

  it('keeps big numbers exactly', () => {
    expect(parseInput('9007199254740993')[0].value).toEqual(new Num('9007199254740993'));
  });

  it('points at bad input', () => {
    expect(() => parseInput('[1,2')).toThrow(/missing \]/);
    expect(() => parseInput('nums = {1}')).toThrow(InputError);
  });
});

describe('buildProgram', () => {
  const twoSum = examples.find((e) => e.name === 'TwoSum')!;

  it('keeps the code on the same lines and starts at the call', () => {
    const p = buildProgram(twoSum.code, detect(twoSum.code), twoSum.input);
    const lines = p.source.split('\n');
    const original = twoSum.code.split('\n');
    expect(lines[0]).toBe('import java.util.*; ' + original[0]);
    expect(lines.slice(1, original.length - 1)).toEqual(original.slice(1, -1));
    expect(lines[p.startLine - 1].trim()).toBe('int[] result = solution.twoSum(nums, target);');
    expect(p.source).toContain('int[] nums = new int[]{2, 7, 11, 15};');
    expect(p.source).toContain('System.out.println(Arrays.toString(result));');
  });

  it('adds stream and function imports only when the code uses them', () => {
    const code = 'class Solution { public List<Integer> f(int[] a) { return Arrays.stream(a).boxed().collect(Collectors.toList()); } }';
    expect(buildProgram(code, detect(code), '[1]').source.split('\n')[0]).toMatch(
      /^import java\.util\.\*; import java\.util\.stream\.\*; class Solution/,
    );
  });

  it('matches named inputs to parameters by name, in any order', () => {
    const p = buildProgram(twoSum.code, detect(twoSum.code), 'target = 9, nums = [3,6]');
    expect(p.source).toContain('int[] nums = new int[]{3, 6};');
    expect(p.source).toContain('int target = 9;');
  });

  it('adds LeetCode node classes only when the code does not declare them', () => {
    const rev = examples.find((e) => e.name === 'ReverseLinkedList')!;
    const p = buildProgram(rev.code, detect(rev.code), rev.input);
    expect(p.source).toMatch(/^class ListNode \{/m);
    expect(p.source).toContain('ListNode head = list(new int[]{1, 2, 3, 4, 5});');
    const own = 'class ListNode { int val; ListNode next; ListNode(int v) { val = v; } }\n' + rev.code;
    const added = buildProgram(own, detect(own), rev.input).source.split('Added by the visualizer')[1];
    expect(added).not.toContain('class ListNode');
  });

  it('builds trees from level order with nulls', () => {
    const t = examples.find((e) => e.name === 'MaxDepthBinaryTree')!;
    expect(buildProgram(t.code, detect(t.code), t.input).source).toContain(
      'TreeNode root = tree(new Integer[]{3, 9, 20, null, null, 15, 7});',
    );
  });

  it('turns one-letter strings into chars for char grids', () => {
    const g = examples.find((e) => e.name === 'NumberOfIslands')!;
    expect(buildProgram(g.code, detect(g.code), '[["1","0"],["0","1"]]').source).toContain(
      "char[][] grid = new char[][]{new char[]{'1', '0'}, new char[]{'0', '1'}};",
    );
  });

  it('builds a linked list with a cycle from pos', () => {
    const c = examples.find((e) => e.name === 'LinkedListCycle')!;
    const p = buildProgram(c.code, detect(c.code), c.input);
    expect(p.source).toContain('ListNode head = list(new int[]{3, 2, 0, -4}, 1);');
  });

  it('reads LeetCode test cases where pos follows the list unnamed', () => {
    const c = examples.find((e) => e.name === 'LinkedListCycle')!;
    expect(buildProgram(c.code, detect(c.code), '[3,2,0,-4]\n1').source).toContain('ListNode head = list(new int[]{3, 2, 0, -4}, 1);');
  });

  it('finds tree nodes given as values inside the tree', () => {
    const code = 'class Solution { public TreeNode lowestCommonAncestor(TreeNode root, TreeNode p, TreeNode q) { return root; } }';
    const prog = buildProgram(code, detect(code), '[6,2,8,0,4,7,9,null,null,3,5]\n2\n8');
    expect(prog.source).toContain('TreeNode p = find(root, 2);');
    expect(prog.source).toContain('static TreeNode find(TreeNode node, int val)');
  });

  it('prints in-place results for void methods', () => {
    const r = examples.find((e) => e.name === 'RotateArray')!;
    expect(buildProgram(r.code, detect(r.code), r.input).source).toContain(
      'System.out.println("nums = " + Arrays.toString(nums));',
    );
  });

  it('calls design classes in order and labels what they return', () => {
    const l = examples.find((e) => e.name === 'LRUCache')!;
    const p = buildProgram(l.code, detect(l.code), l.input);
    expect(p.source).toContain('LRUCache obj = new LRUCache(2);');
    expect(p.source).toContain('obj.put(1, 1);');
    expect(p.source).toContain('System.out.println("get(1) = " + obj.get(1));');
    expect(p.source.split('\n')[p.startLine - 1].trim()).toBe('LRUCache obj = new LRUCache(2);');
  });

  it('explains wrong inputs instead of producing code that does not compile', () => {
    const h = detect(twoSum.code);
    expect(() => buildProgram(twoSum.code, h, '[1,2]')).toThrow(/takes 2 inputs, but 1 was given/);
    expect(() => buildProgram(twoSum.code, h, '[1,2]\n"x"')).toThrow(/target: expected a whole number/);
    expect(() => buildProgram(twoSum.code, h, '[1,2.5]\n3')).toThrow(/nums\[1\]: expected a whole number/);
    expect(() => buildProgram(twoSum.code, h, '[1]\n99999999999')).toThrow(/fits in an int/);
  });

  it('avoids clashing with parameter names', () => {
    const code = 'class Solution { public int f(int result, int solution) { return result + solution; } }';
    const p = buildProgram(code, detect(code), '1\n2');
    expect(p.source).toContain('Solution solution2 = new Solution();');
    expect(p.source).toContain('int result2 = solution2.f(result, solution);');
  });

  it('gives every example a default input that builds', () => {
    for (const e of examples) {
      const h = detect(e.code);
      expect(() => buildProgram(e.code, h, defaultInput(h)), e.name).not.toThrow();
    }
  });
});
