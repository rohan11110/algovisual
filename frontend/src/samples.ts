// Sample programs come straight from backend-java/samples/programs, the same files the backend
// tests run, so the two never drift apart.
const sources = import.meta.glob('../../backend-java/samples/programs/*.java', {
  query: '?raw',
  import: 'default',
  eager: true,
}) as Record<string, string>;

const stdins = import.meta.glob('../../backend-java/samples/programs/*.stdin', {
  query: '?raw',
  import: 'default',
  eager: true,
}) as Record<string, string>;

// LeetCode-style answers with no main method; the visualizer adds a driver (src/leetcode/harness.ts).
const leetcode = import.meta.glob('./leetcode/examples/*.java', { query: '?raw', import: 'default', eager: true }) as Record<
  string,
  string
>;
const leetcodeInputs = import.meta.glob('./leetcode/examples/*.input', {
  query: '?raw',
  import: 'default',
  eager: true,
}) as Record<string, string>;

const LEETCODE_ORDER = ['TwoSum', 'LongestSubstring', 'ValidPalindrome', 'ReverseLinkedList', 'MaxDepthBinaryTree', 'NumberOfIslands', 'Subsets', 'ClimbingStairs',
  'MergeIntervals', 'RotateArray', 'GroupAnagrams', 'LinkedListCycle', 'LowestCommonAncestor', 'LRUCache',
  'RedundantConnection', 'RangeSumQuery', 'CountSmallerNumbers', 'SingleNumber'];

export interface Sample {
  name: string;
  group: string;
  code: string;
  stdin: string;
  /** For code without main: the method's input, in LeetCode's format. */
  input?: string;
}

const GROUPS: [string, string[]][] = [
  ['Arrays', ['BubbleSort', 'BinarySearch', 'TwoPointerPairSum', 'ReverseArrayInPlace', 'MatrixSpiral', 'ArraysSortCopy']],
  ['Linked structures', ['LinkedListReverse', 'DoublyLinked', 'LinkedQueue', 'ArrayStack']],
  ['Trees and heaps', ['BstInsert', 'TreeDepth', 'MinHeap', 'TrieWords', 'TopKPriorityQueue', 'UnionFind']],
  ['Graphs', ['GraphBfs', 'GraphDfsRecursive', 'CourseOrder', 'ShortestRoutes', 'FriendCircles']],
  ['Grids', ['IslandsDfs', 'MazeBfs']],
  ['Recursion and DP', ['FibRecursive', 'FibMemo', 'MergeSort', 'QuickSort', 'NQueens', 'Permutations', 'Knapsack', 'GridPathsDp', 'EditDistance']],
  ['Collections and strings', ['WordFrequency', 'TwoSumHashMap', 'LruCache', 'BracketCheck', 'DequeSlidingWindow', 'StringBuilderReverse']],
  ['Java features', ['RecordsAndLambdas', 'EnumSwitch', 'ShapesInheritance', 'InnerClassCounter', 'StaticInitOrder',
    'FlexibleConstructor', 'CompactMain', 'NumericEdgeValues', 'SumStyles', 'ScannerSum', 'HelloWorld']],
  ['Errors and limits', ['ExceptionHandling', 'UncaughtException', 'CompileErrorSample', 'InfiniteLoop', 'DeepRecursion',
    'HugeAllocation', 'SystemExit']],
];

function load(): Sample[] {
  const byName = new Map<string, { code: string; stdin: string }>();
  for (const [path, code] of Object.entries(sources)) {
    const name = path.slice(path.lastIndexOf('/') + 1, -'.java'.length);
    const stdinPath = path.replace(/\.java$/, '.stdin');
    byName.set(name, { code, stdin: stdins[stdinPath] ?? '' });
  }
  const out: Sample[] = [];
  const lc = Object.entries(leetcode).map(([path, code]) => ({
    name: path.slice(path.lastIndexOf('/') + 1, -'.java'.length),
    code,
    input: (leetcodeInputs[path.replace(/\.java$/, '.input')] ?? '').trim(),
  }));
  lc.sort((a, b) => (LEETCODE_ORDER.indexOf(a.name) + 1 || 99) - (LEETCODE_ORDER.indexOf(b.name) + 1 || 99));
  for (const e of lc) out.push({ ...e, group: 'LeetCode style (no main needed)', stdin: '' });
  const used = new Set<string>();
  for (const [group, names] of GROUPS) {
    for (const name of names) {
      const s = byName.get(name);
      if (s) {
        out.push({ name, group, ...s });
        used.add(name);
      }
    }
  }
  for (const [name, s] of [...byName].sort()) {
    if (!used.has(name) && name !== 'HugeTrace' && name !== 'TightLoop') out.push({ name, group: 'More', ...s });
  }
  return out;
}

export const SAMPLES: Sample[] = load();
