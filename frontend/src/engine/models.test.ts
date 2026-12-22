import { describe, expect, it } from 'vitest';
import { ALL, open } from './fixtures';
import { layoutForest, layoutGraph } from './layout';
import type { ChainModel, EntriesModel, GraphModel, SequenceModel, TablesModel, TreeModel } from './types';

const marked = <T extends { marks: string[] }>(xs: T[], mark: string) => xs.filter((x) => x.marks.includes(mark));

describe('models', () => {
  it.each(ALL)('%s: every view can be drawn at every step', (name) => {
    const { steps, views, draw } = open(name);
    const every = Math.max(1, Math.floor(steps.length / 80));
    for (const v of views) {
      for (let i = 0; i < steps.length; i += every) {
        const m = draw(v.kind, i);
        const points = m.type === 'graph' || m.type === 'tree' ? m.nodes : [];
        for (const p of points) expect(Number.isFinite(p.x) && Number.isFinite(p.y)).toBe(true);
        expect(new Set(points.map((p) => p.id)).size).toBe(points.length);
      }
    }
  });

  it('going back gives the same picture as before', () => {
    const { draw, steps } = open('GraphBfs');
    const i = Math.floor(steps.length / 2);
    const before = draw('graph', i);
    draw('graph', i + 5);
    expect(draw('graph', i)).toEqual(before);
  });

  it('array: values, what was read, and the variables that point into it', () => {
    const { draw, find } = open('BinarySearch');
    const i = find((e, p) => e.op === 'assign' && e.target === 'mid' && p.state.stack.length > 1);
    const t = (draw('array', i) as TablesModel).tables[0];
    expect(t.rows[0].map((c) => c.text)).toEqual(['1', '3', '5', '7', '9', '11', '13']);
    expect(Object.values(t.colPointers).flat()).toEqual(expect.arrayContaining(['lo', 'hi', 'mid']));
  });

  it('dp: shows the cells a value was made from', () => {
    const { draw, find, steps } = open('GridPathsDp');
    const i = find((e) => e.op === 'write' && e.target === 't[1][1]');
    const t = (draw('dp', i) as TablesModel).tables[0];
    expect(t.rows[1][1].marks).toEqual(expect.arrayContaining(['filled', 'changed']));
    expect(t.rows[0][1].marks).toContain('read');
    expect(t.rows[1][0].marks).toContain('read');
    expect(t.rows[2][2].marks).not.toContain('filled');
    expect(t.caption).toMatch(/^t\[1\]\[1\] = 7, using /);
    const end = (draw('dp', steps.length - 3) as TablesModel).tables[0];
    if (end) expect(end.rows.flat().every((c) => c.marks.includes('filled'))).toBe(true);
  });

  it('grid: current cell, open calls, visited and waiting cells', () => {
    const dfs = open('IslandsDfs');
    const deep = dfs.find((_, p) => p.state.stack.length >= 4);
    const t = (dfs.draw('grid', deep) as TablesModel).tables[0];
    expect(marked(t.rows.flat(), 'path').length).toBeGreaterThan(0);
    const bfs = open('MazeBfs');
    const i = bfs.find((e) => e.op === 'insert' && e.explanation.includes('[2, 3, 5]'));
    const m = (bfs.draw('grid', i) as TablesModel).tables[0];
    expect(m.rows[2][3].marks).toContain('waiting');
    expect(m.rows[0][0].marks).toContain('visited');
  });

  it('graph: nodes, edges, where the walk is and what waits', () => {
    const { draw, find, steps } = open('GraphBfs');
    const i = find((e) => e.op === 'declare' && e.target === 'u');
    const g = draw('graph', i) as GraphModel;
    expect(g.directed).toBe(false);
    expect(g.nodes).toHaveLength(6);
    expect(g.edges).toHaveLength(6);
    expect(marked(g.nodes, 'current').map((n) => n.label)).toEqual(['0']);
    const end = draw('graph', steps.length - 2) as GraphModel;
    expect(marked(end.nodes, 'visited')).toHaveLength(6);
    // The loop's own variables are gone once it has ended, so no edge is being looked along.
    expect(marked(end.edges, 'visited').length).toBe(6);
    expect(end.caption).toBeNull();
  });

  it('graph: reads matrices, weights and directions', () => {
    const last = (n: string) => {
      const o = open(n);
      return o.draw('graph', o.steps.length - 2) as GraphModel;
    };
    const matrix = open('FriendCircles');
    const m = matrix.draw('graph', matrix.find((_, p) => p.state.stack.length > 2)) as GraphModel;
    expect(m.edges.map((e) => `${e.from}-${e.to}`)).toEqual(['0-1', '1-2', '3-4']);
    expect(last('ShortestRoutes').edges.find((e) => e.from === '1' && e.to === '3')?.label).toBe('5');
    const next = open('CourseOrder');
    const d = next.draw('graph', next.find((e) => e.op === 'declare' && e.target === 'u')) as GraphModel;
    expect(d.directed).toBe(true);
    expect(d.edges).toHaveLength(5);
  });

  it('tree: parents, sides and the node in use', () => {
    const { draw, steps } = open('BstInsert');
    const t = draw('tree', steps.length - 2) as TreeModel;
    const by = new Map(t.nodes.map((n) => [n.label, n]));
    expect([...by.keys()].sort()).toEqual(['20', '30', '40', '50', '60', '70', '80']);
    for (const [child, parent] of [['30', '50'], ['70', '50'], ['20', '30'], ['40', '30'], ['60', '70'], ['80', '70']]) {
      expect(by.get(child)!.parent).toBe(by.get(parent)!.id);
      expect(Math.sign(by.get(child)!.x - by.get(parent)!.x)).toBe(Math.sign(Number(child) - Number(parent)));
    }
    const trie = open('TrieWords');
    const edges = (trie.draw('tree', trie.steps.length - 2) as TreeModel).nodes.map((n) => n.edge);
    expect(edges).toEqual(expect.arrayContaining(['c', 'a', 't']));
  });

  it('recursion: the calls made so far, with what returned ones gave', () => {
    const { draw, find, steps } = open('FibRecursive');
    const i = find((e) => e.explanation === 'FibRecursive.fib returns 2');
    const t = draw('recursion', i) as TreeModel;
    expect(t.nodes.find((n) => n.label === 'fib(3)')?.note).toBe('= 2');
    expect(t.nodes.find((n) => n.label === 'fib(6)')?.marks).toEqual(['path']);
    const end = draw('recursion', steps.length - 1) as TreeModel;
    expect(end.nodes).toHaveLength(25);
    expect(end.nodes[0].note).toBe('= 8');
  });

  it('heap: drawn as the tree it stands for, only as far as it is used', () => {
    const { draw, find } = open('MinHeap');
    const i = find((e) => e.explanation.startsWith('MinHeap.pop returns'));
    const t = draw('heap', i) as TreeModel;
    const value = new Map(t.nodes.map((n) => [n.id, Number(n.label)]));
    expect(t.nodes.length).toBeGreaterThan(1);
    for (const n of t.nodes) if (n.parent !== null) expect(value.get(n.parent)!).toBeLessThanOrEqual(value.get(n.id)!);
  });

  it('linked list: chains in order, their pointers and their ends', () => {
    const { draw, find } = open('LinkedListReverse');
    const i = find((e) => e.op === 'return' && e.target.endsWith('reverse'));
    const c = draw('linkedList', i) as ChainModel;
    expect(c.chains.map((x) => x.nodes.map((n) => n.label))).toEqual([['5', '4', '3', '2', '1']]);
    expect(c.chains[0].end.kind).toBe('null');
    expect((open('DoublyLinked').draw('linkedList', 20) as ChainModel).chains[0].double).toBe(true);
  });

  it('stack: the top comes first', () => {
    const { draw, find } = open('BracketCheck');
    const i = find((e, p) => e.op === 'insert' && [...p.state.heap.values()].some((o) => o.kind === 'deque' && o.values.length === 2));
    const s = draw('stack', i) as SequenceModel;
    expect(s.layout).toBe('stack');
    expect(s.items[0].cells).toHaveLength(2);
    expect(s.items[0].cells[0].marks).toContain('changed');
  });

  it('map: marks the key stored, the key found and the key that is missing', () => {
    const { draw, find } = open('TwoSumHashMap');
    const stored = draw('map', find((e) => e.op === 'insert')) as EntriesModel;
    expect(stored.maps[0].entries[0].marks).toEqual(['changed']);
    const lookup = draw('map', find((e) => e.op === 'lookup' && /not found/.test(e.explanation))) as EntriesModel;
    expect(lookup.maps[0].missing).not.toBeNull();
  });
});

describe('layouts', () => {
  it('forest: boxes on a level do not overlap', () => {
    const nodes = Array.from({ length: 60 }, (_, i) => ({ id: `${i}`, parent: i === 0 ? null : `${(i * 7) % i}`, width: 30 + ((i * 13) % 50) }));
    const { at, width } = layoutForest(nodes);
    const rows = new Map<number, { x: number; w: number }[]>();
    for (const n of nodes) {
      const p = at.get(n.id)!;
      rows.set(p.y, [...(rows.get(p.y) ?? []), { x: p.x, w: n.width }]);
      expect(p.x - n.width / 2).toBeGreaterThanOrEqual(0);
      expect(p.x + n.width / 2).toBeLessThanOrEqual(width);
    }
    for (const row of rows.values()) {
      row.sort((a, b) => a.x - b.x);
      for (let i = 1; i < row.length; i++) expect(row[i].x - row[i].w / 2).toBeGreaterThanOrEqual(row[i - 1].x + row[i - 1].w / 2);
    }
  });

  it('graph: layers for a DAG, apart from each other otherwise', () => {
    const dag = layoutGraph(['a', 'b', 'c'], [['a', 'b'], ['b', 'c']], true).at;
    expect(dag.get('a')!.x).toBeLessThan(dag.get('b')!.x);
    expect(dag.get('b')!.x).toBeLessThan(dag.get('c')!.x);
    const ring = [...layoutGraph(['a', 'b', 'c', 'd'], [['a', 'b'], ['b', 'c'], ['c', 'd'], ['d', 'a']], false).at.values()];
    for (const [i, p] of ring.entries()) for (const q of ring.slice(i + 1)) expect(Math.hypot(p.x - q.x, p.y - q.y)).toBeGreaterThan(50);
    expect(layoutGraph(['x'], [], false).at.get('x')).toBeDefined();
  });
});
