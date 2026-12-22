import { describe, expect, it } from 'vitest';
import { CONFIDENT } from './classify';
import { open } from './fixtures';
import { readProblem } from './problem';
import type { ViewKind } from './types';

// What each program is really about. The same Java type appears under several kinds on purpose:
// int[][] is a graph, a grid, a DP table and a plain matrix; ArrayDeque is a stack and a queue.
const EXPECTED: [string, ViewKind][] = [
  ['BubbleSort', 'array'],
  ['BinarySearch', 'array'],
  ['QuickSort', 'array'],
  ['UnionFind', 'unionFind'],
  ['MatrixSpiral', 'matrix'],
  ['GridPathsDp', 'dp'],
  ['EditDistance', 'dp'],
  ['Knapsack', 'dp'],
  ['IslandsDfs', 'grid'],
  ['MazeBfs', 'grid'],
  ['FriendCircles', 'graph'],
  ['GraphBfs', 'graph'],
  ['GraphDfsRecursive', 'graph'],
  ['CourseOrder', 'graph'],
  ['ShortestRoutes', 'graph'],
  ['BracketCheck', 'stack'],
  ['BstInsert', 'tree'],
  ['TreeDepth', 'tree'],
  ['TrieWords', 'tree'],
  ['LinkedListReverse', 'linkedList'],
  ['DoublyLinked', 'linkedList'],
  ['LinkedQueue', 'linkedList'],
  ['MinHeap', 'heap'],
  ['TopKPriorityQueue', 'heap'],
  ['TwoSumHashMap', 'map'],
  ['WordFrequency', 'map'],
  ['LruCache', 'map'],
  ['FibRecursive', 'recursion'],
  ['FibMemo', 'recursion'],
  ['MergeSort', 'recursion'],
  ['Permutations', 'recursion'],
  // Not used while the rules were written: these check that the rules hold beyond the samples.
  ['cases/CoinChange', 'dp'],
  ['cases/MinPathSumInPlace', 'dp'],
  ['cases/NetworkDelayFloyd', 'dp'],
  ['cases/WordSearch', 'grid'],
  ['cases/RottingOranges', 'grid'],
  ['cases/CourseScheduleDfs', 'graph'],
  ['cases/ValidPath', 'graph'],
  ['cases/ProvincesMatrixBfs', 'graph'],
  ['cases/RotateImage', 'matrix'],
  ['cases/GameOfLife', 'matrix'],
  ['cases/SearchMatrix', 'matrix'],
  ['cases/ValidParentheses', 'stack'],
  ['cases/DailyTemperatures', 'stack'],
  ['cases/QueueByStacks', 'stack'],
  ['cases/LongestSubstring', 'text'],
  ['cases/ValidPalindrome', 'text'],
  ['cases/LongestPalindrome', 'text'],
  ['cases/IsSubsequence', 'text'],
  ['cases/ValidAnagram', 'array'],
  ['cases/GenerateParentheses', 'recursion'],
  ['cases/MinWindowSum', 'array'],
  ['cases/ContainsDuplicate', 'set'],
  ['cases/KthLargest', 'heap'],
  ['cases/MergeTwoLists', 'linkedList'],
  ['cases/LevelOrder', 'tree'],
  ['cases/ValidateBst', 'tree'],
  ['cases/PascalTriangle', 'list'],
  ['cases/HouseRobberVars', 'array'],
  ['cases/TrapRain', 'array'],
  ['cases/LcsMemo', 'recursion'],
  ['cases/RedundantConnection', 'unionFind'],
  ['cases/ProvincesUnionFind', 'unionFind'],
  ['cases/SynonymGroups', 'unionFind'],
  ['cases/RangeSumSegmentTree', 'segmentTree'],
  ['cases/RangeMinZeroBased', 'segmentTree'],
  ['cases/SegmentTreeBottomUp', 'segmentTree'],
  ['cases/CountSmallerFenwick', 'fenwick'],
  ['cases/PrefixSumsFenwick', 'fenwick'],
  ['cases/NumberOfOneBits', 'bits'],
  ['cases/SingleNumber', 'bits'],
  ['cases/SubsetsByMask', 'bits'],
  ['cases/ReverseBits', 'bits'],
  ['cases/FastPower', 'bits'],
  // Close to the ones above, but not the same: jumps along an array without roots, and a heap's 2i + 1.
  ['cases/FindDuplicate', 'array'],
  ['cases/HeapSortSift', 'heap'],
];

describe('the view chosen from code and execution alone', () => {
  it.each(EXPECTED)('%s → %s', (name, kind) => {
    const { primary } = open(name);
    expect(primary?.kind).toBe(kind);
    expect(primary!.confidence).toBeGreaterThanOrEqual(CONFIDENT);
    expect(primary!.reasons.length).toBeGreaterThan(0);
  });

  it('finds the structures around the main one', () => {
    const kinds = (n: string) => open(n).views.map((v) => v.kind);
    expect(kinds('GraphBfs')).toEqual(expect.arrayContaining(['graph', 'queue', 'set']));
    expect(kinds('ShortestRoutes')).toEqual(expect.arrayContaining(['graph', 'heap', 'array']));
    expect(kinds('FibMemo')).toEqual(expect.arrayContaining(['recursion', 'dp']));
    expect(kinds('cases/ValidPath')).toEqual(expect.arrayContaining(['graph', 'stack']));
  });

  it('falls back to the memory view when there is nothing to go on', () => {
    const { primary, views } = open('CompileErrorSample');
    expect(primary).toBeNull();
    expect(views).toEqual([]);
  });

  it('leaves out the driver added after the user\'s code', () => {
    for (const v of open('cases/ValidateBst').views) expect(v.title).not.toMatch(/Main|tree\b/);
  });
});

describe('the problem statement', () => {
  // DegreeTable only counts the ones in a square int[][]: code and execution cannot say what it stands for.
  it('settles a 2D array that the code leaves open', () => {
    expect(open('cases/DegreeTable').views.find((v) => v.title === 'table')?.kind).toBe('matrix');
    const graph = open('cases/DegreeTable', 'You are given an undirected graph of n vertices.').views.find((v) => v.title === 'table')!;
    expect(graph.kind).toBe('graph');
    expect(graph.reasons.join()).toContain('graph');
    expect(open('cases/DegreeTable', 'Given an n x n grid, count the neighbours.').views.find((v) => v.title === 'table')?.kind).toBe('grid');
  });

  it('never overrules what the code does', () => {
    expect(open('BubbleSort', 'Given an undirected graph and a binary tree, use a heap.').primary?.kind).toBe('array');
    expect(open('EditDistance', 'A maze: an n x n grid with islands.').primary?.kind).toBe('dp');
  });

  it('adds certainty when it agrees', () => {
    const alone = open('EditDistance').primary!;
    const both = open('EditDistance', 'Use dynamic programming to find the minimum number of operations.').primary!;
    expect(both.confidence).toBeGreaterThan(alone.confidence);
    expect(both.confidence).toBeLessThanOrEqual(1);
  });

  it('is read for general vocabulary, strongest first', () => {
    expect(readProblem('Given the root of a binary tree, return its maximum depth.')[0].kind).toBe('tree');
    expect(readProblem('In how many distinct ways can you climb to the top?')[0].kind).toBe('dp');
    expect(readProblem('Print hello.')).toEqual([]);
  });
});
