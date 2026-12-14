import { readFileSync, readdirSync } from 'node:fs';
import { join } from 'node:path';
import { describe, expect, it } from 'vitest';
import { buildSteps, stateAt } from '../trace/replay';
import type { RunResult } from '../trace/types';
import { arrowPath } from './arrows';
import { buildGraph, layoutGraph, type Size } from './layout';

const dir = join(__dirname, '..', '__fixtures__');
const fixtures = readdirSync(dir)
  .filter((f) => f.endsWith('.json'))
  .map((f) => [f.replace(/\.json$/, ''), JSON.parse(readFileSync(join(dir, f), 'utf8')) as RunResult] as const)
  .filter(([, r]) => r.events.length > 0);
const fixture = (name: string) => fixtures.find(([n]) => n === name)![1];

/** Deterministic pseudo-random sizes, so boxes of different shapes are packed. */
function sizesFor(ids: string[], seed: number): Map<string, Size> {
  let x = seed;
  const rnd = () => ((x = (x * 1103515245 + 12345) % 2147483648) / 2147483648);
  return new Map(ids.map((id) => [id, { width: 40 + Math.floor(rnd() * 200), height: 24 + Math.floor(rnd() * 80) }]));
}

function lastStateWithObjects(r: RunResult) {
  const steps = buildSteps(r.events);
  let best = stateAt(r.events, steps, 0).state;
  for (let i = 0; i < steps.length; i++) {
    const { state } = stateAt(r.events, steps, i);
    if (buildGraph(state).nodes.length >= buildGraph(best).nodes.length) best = state;
  }
  return best;
}

describe.each(fixtures)('layout of %s', (_name, r) => {
  it('never overlaps boxes, at any step or width', () => {
    const steps = buildSteps(r.events);
    steps.forEach((_, i) => {
      const { state } = stateAt(r.events, steps, i);
      const graph = buildGraph(state);
      const kinds = new Map(graph.nodes.map((id) => [id, state.heap.get(id)!.kind as string]));
      for (const maxWidth of [300, 900]) {
        const sizes = sizesFor(graph.nodes, i + maxWidth);
        const layout = layoutGraph(graph, sizes, maxWidth, kinds);
        expect(layout.positions.size).toBe(graph.nodes.length);
        const boxes = graph.nodes.map((id) => ({ id, ...layout.positions.get(id)!, ...sizes.get(id)! }));
        for (const a of boxes) {
          expect(a.x).toBeGreaterThanOrEqual(0);
          expect(a.y).toBeGreaterThanOrEqual(0);
          expect(a.x + a.width).toBeLessThanOrEqual(layout.width + 0.001);
          expect(a.y + a.height).toBeLessThanOrEqual(layout.height + 0.001);
          for (const b of boxes) {
            if (a.id >= b.id) continue;
            const overlap = a.x < b.x + b.width && b.x < a.x + a.width && a.y < b.y + b.height && b.y < a.y + a.height;
            expect(overlap, `step ${i}: ${a.id} and ${b.id}`).toBe(false);
          }
        }
      }
    });
  });
});

describe('layout shapes', () => {
  it('draws a linked list left to right', () => {
    const state = lastStateWithObjects(fixture('LinkedListReverse'));
    const graph = buildGraph(state);
    const sizes = sizesFor(graph.nodes, 1);
    const layout = layoutGraph(graph, sizes, 5000);
    const chain: string[] = [];
    for (let id: string | undefined = graph.roots[0]; id; id = graph.children.get(id)?.[0]) chain.push(id);
    expect(chain.length).toBeGreaterThanOrEqual(5);
    for (let i = 1; i < chain.length; i++) {
      expect(layout.positions.get(chain[i])!.x).toBeGreaterThan(layout.positions.get(chain[i - 1])!.x);
      expect(layout.positions.get(chain[i])!.y).toBe(0);
    }
  });

  it('keeps a part-reversed list on one row, starting from its head', () => {
    const r = fixture('LinkedListReverse');
    const steps = buildSteps(r.events);
    let checked = 0;
    steps.forEach((_, i) => {
      const { state } = stateAt(r.events, steps, i);
      const frame = state.stack.find((f) => f.method.endsWith('.reverse'));
      const prev = frame?.locals.get('prev');
      const cur = frame?.locals.get('cur');
      if (!prev || !cur || typeof prev !== 'object' || typeof cur !== 'object' || !('ref' in prev) || !('ref' in cur)) return;
      if (state.heap.get(prev.ref)!.fields.get('val') !== 4 || state.heap.get(cur.ref)!.fields.get('val') !== 5) return;
      const graph = buildGraph(state);
      // One spanning chain holds the reversed part 4 -> 3 -> 2 -> 1 (and node 5 too, once cur.next = prev ran).
      const chains = graph.roots.map((root) => {
        const vals: unknown[] = [];
        for (let id: string | undefined = root; id; id = graph.children.get(id)?.[0]) vals.push(state.heap.get(id)!.fields.get('val'));
        return vals.join(',');
      });
      expect(chains.some((c) => c.endsWith('4,3,2,1')), chains.join(' | ')).toBe(true);
      checked++;
    });
    expect(checked).toBeGreaterThan(0);
  });

  it('draws a binary search tree top-down with children below their parent', () => {
    const state = lastStateWithObjects(fixture('BstInsert'));
    const graph = buildGraph(state);
    const sizes = sizesFor(graph.nodes, 2);
    const layout = layoutGraph(graph, sizes, 5000);
    expect([...graph.children.values()].some((k) => k.length === 2)).toBe(true);
    graph.children.forEach((kids, parent) => {
      const p = layout.positions.get(parent)!;
      for (const k of kids) expect(layout.positions.get(k)!.y).toBeGreaterThan(p.y + sizes.get(parent)!.height);
      // Left child left of right child.
      if (kids.length === 2) expect(layout.positions.get(kids[0])!.x).toBeLessThan(layout.positions.get(kids[1])!.x);
    });
  });

  it('stacks the rows of a 2D array beside it', () => {
    const state = lastStateWithObjects(fixture('MatrixSpiral'));
    const graph = buildGraph(state);
    const kinds = new Map(graph.nodes.map((id) => [id, state.heap.get(id)!.kind as string]));
    const outer = graph.nodes.find((id) => state.heap.get(id)!.className === 'int[][]')!;
    const rows = graph.children.get(outer)!;
    expect(rows).toHaveLength(3);
    const layout = layoutGraph(graph, sizesFor(graph.nodes, 3), 5000, kinds);
    const xs = new Set(rows.map((r) => layout.positions.get(r)!.x));
    expect(xs.size).toBe(1);
    const ys = rows.map((r) => layout.positions.get(r)!.y);
    expect([...ys].sort((a, b) => a - b)).toEqual(ys);
  });

  it('hides main’s empty args array', () => {
    const r = fixture('LinkedListReverse');
    const steps = buildSteps(r.events);
    const { state } = stateAt(r.events, steps, 0);
    expect(buildGraph(state).nodes).toEqual([]);
  });
});

describe('arrows', () => {
  const end = (d: string) => d.trim().split(/[ ,MC]+/).filter(Boolean).slice(-2).map(Number);
  const box = { x: 100, y: 100, width: 80, height: 60 };

  it('enter from the left when the source is to the left', () => {
    expect(end(arrowPath({ x: 10, y: 120, width: 8, height: 8 }, box))).toEqual([100, 124]);
  });

  it('enter from the top when the source is above', () => {
    expect(end(arrowPath({ x: 130, y: 20, width: 8, height: 8 }, box))).toEqual([134, 100]);
  });

  it('enter from the right when the source is to the right', () => {
    expect(end(arrowPath({ x: 300, y: 300 - 170, width: 8, height: 8 }, box))).toEqual([180, 134]);
  });

  it('loop back into the box a reference sits in', () => {
    const [x, y] = end(arrowPath({ x: 120, y: 130, width: 8, height: 8 }, box));
    expect(y).toBe(100);
    expect(x).toBeGreaterThan(100);
    expect(x).toBeLessThan(180);
  });
});
