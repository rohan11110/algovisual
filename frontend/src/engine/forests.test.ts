import { describe, expect, it } from 'vitest';
import { open } from './fixtures';
import type { TableModel, TablesModel, TreeModel, ViewKind } from './types';

/** Draws a view at every step. */
const film = (name: string, kind: ViewKind) => {
  const o = open(name);
  return o.steps.map((_, i) => o.draw(kind, i) as TreeModel);
};
const biggest = (film: TreeModel[]) => film.reduce((a, b) => (b.nodes.length > a.nodes.length ? b : a));
const last = (film: TreeModel[]) => film.filter((t) => t.nodes.length > 0).pop()!;
const parents = (t: TreeModel) => Object.fromEntries(t.nodes.map((n) => [n.id, n.parent]));

describe('union-find', () => {
  it('draws the groups as trees that join as links change', () => {
    const t = film('UnionFind', 'unionFind');
    expect(biggest(t).nodes.map((n) => n.id).sort()).toEqual(['0', '1', '2', '3', '4', '5']);
    expect(t.some((x) => x.caption === '6 groups')).toBe(true);
    expect(last(t).caption).toBe('2 groups');
    expect(parents(last(t))).toEqual({ 0: null, 1: '0', 2: '0', 3: '2', 4: null, 5: '4' });
    const linked = t.find((x) => x.caption?.startsWith('1 now points to 0'))!;
    expect(linked.caption).toBe('1 now points to 0. 5 groups');
    expect(linked.nodes.find((n) => n.id === '1')!.marks).toContain('changed');
  });

  it('never shows the zeros of a new array as links, nor a place the program does not use', () => {
    const start = film('UnionFind', 'unionFind').findIndex((t) => t.caption?.includes('now points to'));
    expect(start).toBeGreaterThan(5);
    for (const t of film('UnionFind', 'unionFind').slice(0, start)) for (const n of t.nodes) expect(n.parent).toBeNull();
    for (const t of film('cases/RedundantConnection', 'unionFind')) expect(t.nodes.map((n) => n.id)).not.toContain('0');
    expect(last(film('cases/RedundantConnection', 'unionFind')).caption).toBe('1 group');
  });

  it('shows what a root holds when it is marked by a negative number', () => {
    const t = last(film('cases/ProvincesUnionFind', 'unionFind'));
    expect(t.caption).toBe('2 groups');
    expect(t.nodes.filter((n) => n.parent === null).map((n) => n.note).sort()).toEqual(['-1', '-3']);
  });

  it('works on a map, by key', () => {
    const t = last(film('cases/SynonymGroups', 'unionFind'));
    expect(parents(t)).toEqual({ big: 'large', large: 'huge', huge: null, small: 'tiny', tiny: null });
    expect(t.caption).toBe('2 groups');
  });

  it('marks where the climb stands and the calls waiting for it', () => {
    const t = film('UnionFind', 'unionFind');
    const deep = t.find((x) => x.nodes.some((n) => n.marks.includes('path')))!;
    const now = deep.nodes.find((n) => n.marks.includes('current'))!;
    expect(deep.nodes.find((n) => n.marks.includes('path'))!.parent).toBe(now.id);
  });
});

describe('segment trees', () => {
  it.each([
    ['cases/RangeSumSegmentTree', 1, (a: number, b: number) => a + b],
    ['cases/RangeMinZeroBased', 0, Math.min],
  ] as const)('%s: each node covers the ranges of its children and combines their values', (name, base, combine) => {
    const t = last(film(name, 'segmentTree'));
    const by = new Map(t.nodes.map((n) => [Number(n.id), n]));
    const range = (n: { note: string | null }) => n.note!.slice(1, -1).split('..').map(Number);
    expect(by.get(base)!.parent).toBeNull();
    let inner = 0;
    for (const [i, n] of by) {
      const [l, r] = [by.get(2 * i + 1 - base), by.get(2 * i + 2 - base)];
      if (!l || !r) continue;
      inner++;
      expect(Number(n.label)).toBe(combine(Number(l.label), Number(r.label)));
      expect([range(l)[0], range(r).at(-1)]).toEqual([range(n)[0], range(n).at(-1)]);
      expect(range(l).at(-1)! + 1).toBe(range(r)[0]);
      expect(l.x).toBeLessThan(r.x);
    }
    expect(inner).toBe((t.nodes.length - 1) / 2);
  });

  it('keeps its shape while it is being filled', () => {
    const t = film('cases/RangeSumSegmentTree', 'segmentTree').filter((x) => x.nodes.length > 0);
    expect(new Set(t.map((x) => x.nodes.length))).toEqual(new Set([9]));
    expect(t[0].nodes.every((n) => n.label === '·' || n.note === null)).toBe(true);
    expect(t.some((x) => /^tree\[\d\] = 8, using tree\[\d\] = \d and tree\[\d\] = \d$/.test(x.caption ?? ''))).toBe(true);
    expect(t.some((x) => x.nodes.filter((n) => n.marks.includes('path')).length === 3)).toBe(true);
  });

  it('shows places instead when no call says what a node covers', () => {
    const t = last(film('cases/SegmentTreeBottomUp', 'segmentTree'));
    expect(t.nodes.map((n) => [n.id, n.label, n.note]).sort()).toEqual([
      ['1', '9', '[1]'], ['2', '3', '[2]'], ['3', '9', '[3]'], ['4', '3', '[4]'], ['5', '1', '[5]'], ['6', '9', '[6]'], ['7', '1', '[7]'],
    ]);
  });
});

describe('fenwick trees', () => {
  it('links each place to the next one its lowest bit leads to', () => {
    const t = last(film('cases/PrefixSumsFenwick', 'fenwick'));
    expect(parents(t)).toEqual({ 1: '2', 2: '4', 3: '4', 4: null, 5: null });
    expect(t.nodes.map((n) => [n.id, n.label, n.note]).sort()).toEqual([
      ['1', '1', '[1]'], ['2', '4', '[1..2]'], ['3', '5', '[3]'], ['4', '11', '[1..4]'], ['5', '4', '[5]'],
    ]);
  });
});

describe('bits', () => {
  const frames = (name: string) => {
    const o = open(name);
    return o.steps.map((_, i) => (o.draw('bits', i) as TablesModel).tables[0]).filter((t): t is TableModel => !!t);
  };
  const row = (t: TableModel, i: number) => t.rows[i].map((c) => c.text).join('');

  it('every row spells its number, with columns counted from the last bit', () => {
    for (const name of ['NumberOfOneBits', 'SingleNumber', 'SubsetsByMask', 'FastPower', 'ReverseBits']) {
      for (const t of frames(`cases/${name}`)) {
        expect(t.colNames!.at(-1)).toBe('0');
        t.rowNames!.forEach((text, i) => expect(BigInt.asIntN(t.rows[i].length === 32 ? 32 : 64, BigInt(`0b${row(t, i)}`))).toBe(BigInt(text.split(' = ')[1])));
      }
    }
  });

  it('marks the bits that flipped', () => {
    const t = frames('cases/NumberOfOneBits').find((x) => x.caption)!;
    expect(t.caption).toBe('n went from 44 to 40: 1 bit changed');
    expect(t.rows[0].map((c, i) => (c.marks.includes('changed') ? t.colNames![i] : '')).join('')).toBe('2');
  });

  it('points at the bit a shift selects', () => {
    const t = frames('cases/SubsetsByMask').find((x) => x.colPointers[7] && x.rowNames![0] === 'mask = 5')!;
    expect(t.colPointers[7]).toEqual(['i']);
    expect(t.rows[0][7].text).toBe('1');
  });
});
