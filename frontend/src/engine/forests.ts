// Trees that live in an array: union-find, segment trees and Fenwick trees. Each is drawn as the tree
// its positions stand for. Only the links differ: a stored parent, i / 2, or i plus its lowest set bit.

import type { HeapObject } from '../trace/replay';
import { isRef, type Value } from '../trace/types';
import { caption, cellOf, keysUsed, MAX_NODES, pointersInto, present, textWidth, topFrame, type Context } from './context';
import { layoutForest, type TreeInput } from './layout';
import { label, nameOf, scopeOf } from './naming';
import type { Mark, TreeModel, TreeNodeModel, View } from './types';

const nothing: TreeModel = { type: 'tree', nodes: [], width: 0, height: 0, caption: null, clipped: false };
/** Positions drawn at most: a full tree of 7 levels. */
const MAX_PLACES = 127;

function place(nodes: Omit<TreeNodeModel, 'x' | 'y'>[], boxes: TreeInput[], rest: Pick<TreeModel, 'caption' | 'clipped'>): TreeModel {
  const { at, width, height } = layoutForest(boxes);
  return { type: 'tree', width, height, nodes: nodes.map((n) => ({ ...n, ...at.get(n.id)! })), ...rest };
}

const box = (n: Omit<TreeNodeModel, 'x' | 'y'>): TreeInput => ({ id: n.id, parent: n.parent, width: n.width });

// ---- union-find ----

interface Link {
  id: string;
  /** null for a root */
  parent: string | null;
  /** What a root holds, when that is not just itself: often minus the size of its group. */
  note: string | null;
  marks: Mark[];
}

export function unionFind(c: Context, view: View): TreeModel {
  const { scoped: state, events } = c.played;
  const o = present(c, view)[0];
  if (!o) return nothing;
  const links = o.kind === 'map' ? fromMap(c, o) : fromPlaces(c, o);
  const shown = links.slice(0, MAX_NODES);
  const by = new Map(shown.map((l) => [l.id, l]));
  const kids = new Map<string, Link[]>();
  for (const l of shown) if (l.parent !== null && by.has(l.parent)) kids.set(l.parent, [...(kids.get(l.parent) ?? []), l]);

  // Where the climb to the root stands, in the running call and in those waiting for it.
  const top = topFrame(state);
  const standing = (locals: Map<string, Value>) => view.climbers!.map((n) => locals.get(n)).filter((v) => v !== undefined).map((v) => label(state, v));
  const current = new Set(top ? standing(top.locals) : []);
  const path = new Set(state.stack.slice(0, -1).flatMap((f) => standing(f.locals)));
  const pointers = new Map<string, string[]>();
  if (o.kind === 'map') {
    for (const [name, v] of top?.locals ?? []) {
      const id = isRef(v) ? null : label(state, v);
      if (id !== null && by.has(id) && typeof v !== 'boolean') pointers.set(id, [...(pointers.get(id) ?? []), name]);
    }
  } else {
    for (const [i, names] of Object.entries(pointersInto(state, view.pointers[0], o.values.length - 1))) pointers.set(i, names);
  }

  const nodes: Omit<TreeNodeModel, 'x' | 'y'>[] = [];
  const done = new Set<string>();
  const addNode = (l: Link, parent: string | null) => {
    if (done.has(l.id)) return;
    done.add(l.id);
    const marks: Mark[] = [...l.marks];
    if (current.has(l.id)) marks.push('current');
    else if (path.has(l.id)) marks.push('path');
    nodes.push({ id: l.id, label: l.id, note: l.note, parent, edge: null, width: textWidth(l.id), marks, pointers: pointers.get(l.id) ?? [] });
    for (const k of kids.get(l.id) ?? []) addNode(k, l.id);
  };
  const roots = shown.filter((l) => l.parent === null || !by.has(l.parent));
  for (const l of roots) addNode(l, null);
  for (const l of shown) addNode(l, null); // anything left goes round in a circle

  const moved = shown.filter((l) => l.parent !== null && l.marks.includes('changed'));
  const groups = `${roots.length} group${roots.length === 1 ? '' : 's'}`;
  const linked = moved.length > 0 && moved.length < 4 && events.length > 0 ? `${moved.map((l) => `${l.id} now points to ${l.parent}`).join(', ')}. ` : '';
  return place(nodes, nodes.map(box), { caption: shown.length === 0 ? `${nameOf(state, o.id)} is empty` : `${linked}${groups}`, clipped: links.length > shown.length });
}

function fromPlaces(c: Context, o: HeapObject): Link[] {
  const { state } = c.played;
  const { written, touched } = c.engine.timeline;
  // Code that counts from 1 leaves place 0 unused: the program never looks at it.
  const unused = o.values.length > 2 && !touched.has(`${o.id}:0`) && touched.has(`${o.id}:${o.values.length - 1}`);
  return o.values.flatMap((v, i): Link[] => {
    const parent = typeof v === 'number' ? v : null;
    // A new array is full of zeros; until a place is first set, that zero is no link.
    const unset = parent === 0 && i > 0 && (written.get(`${o.id}:${i}`) ?? -1) > c.at;
    if (unset || (i === 0 && unused)) return [];
    const root = parent === null || parent === i || parent < 0 || parent >= o.values.length;
    return [{ id: String(i), parent: root ? null : String(parent), note: root && parent !== i ? label(state, v) : null, marks: cellOf(c, o.id, i, v).marks }];
  });
}

function fromMap(c: Context, o: HeapObject): Link[] {
  const { state } = c.played;
  const used = keysUsed(c).get(o.id) ?? [];
  const keys = new Set(o.entries.map(([k]) => label(state, k)));
  return o.entries.map(([k, v]): Link => {
    const id = label(state, k);
    const parent = label(state, v);
    const root = parent === id || !keys.has(parent);
    const mine = used.filter((x) => x.key === id);
    const marks: Mark[] = mine.some((x) => x.stored) ? ['changed'] : mine.length > 0 ? ['read'] : [];
    return { id, parent: root ? null : parent, note: root && parent !== id ? parent : null, marks };
  });
}

// ---- segment trees and Fenwick trees ----

/** Places the program ever writes, from the first node on; all of them for an array that starts out filled. */
function places(c: Context, o: HeapObject, base: number): number[] {
  const { written } = c.engine.timeline;
  const all = o.values.map((_, i) => i).filter((i) => i >= base);
  const used = all.filter((i) => written.has(`${o.id}:${i}`));
  return used.length > 0 ? used : all;
}

const covers = (from: number, to: number) => (from === to ? `[${from}]` : `[${from}..${to}]`);

export function segmentTree(c: Context, view: View): TreeModel {
  const { scoped: state } = c.played;
  const o = present(c, view)[0];
  if (!o) return nothing;
  const base = view.base ?? 1;
  const used = places(c, o, base);
  const shown = used.slice(0, MAX_PLACES);
  const has = new Set(shown);
  const left = (i: number) => 2 * i + 1 - base;
  const above = (i: number) => (i === base ? null : Math.floor((i - 1 + base) / 2));
  const spans = c.engine.timeline.spans.get(view.id);
  const frames = state.stack.map((f) => view.spans?.filter((s) => s.method === scopeOf(f.method)).map((s) => f.locals.get(s.node))[0]);
  const points = pointersInto(state, view.pointers[0], o.values.length - 1);
  const nodes = shown.map((i): Omit<TreeNodeModel, 'x' | 'y'> => {
    const cell = cellOf(c, o.id, i, o.values[i]);
    const marks = [...cell.marks];
    if (frames[frames.length - 1] === i) marks.push('current');
    else if (frames.includes(i)) marks.push('path');
    const filled = (c.engine.timeline.written.get(`${o.id}:${i}`) ?? 0) <= c.at;
    const span = spans?.get(i);
    const parent = above(i);
    return {
      id: String(i),
      label: filled ? cell.text : '·',
      note: spans ? (span && span.at <= c.at ? covers(span.from, span.to) : null) : `[${i}]`,
      parent: parent !== null && has.has(parent) ? String(parent) : null,
      edge: null,
      width: Math.max(44, textWidth(cell.text)),
      marks,
      pointers: points[i] ?? [],
    };
  });
  // Left before right, with a free place where only one of them is used.
  const boxes = nodes.flatMap((n) => {
    const i = Number(n.id);
    const free = (k: number): TreeInput => ({ id: `free-${k}`, parent: n.id, width: 38, phantom: true });
    const [l, r] = [left(i), left(i) + 1];
    return [box(n), ...(has.has(l) === has.has(r) ? [] : [free(has.has(l) ? r : l)])];
  });
  boxes.sort((a, b) => Number(a.id.replace('free-', '')) - Number(b.id.replace('free-', '')));
  const wrote = caption(c, new Set([o.id]), (_, i) => `${nameOf(state, o.id)}[${i}]`);
  return place(nodes, boxes, {
    caption: wrote ?? (spans ? 'Under each node: the positions it covers' : `Under each node: its place in ${nameOf(state, o.id)}`),
    clipped: used.length > shown.length,
  });
}

/** The value of the lowest set bit: 4 for 12. */
const lowest = (i: number) => i & -i;

export function fenwick(c: Context, view: View): TreeModel {
  const { scoped: state } = c.played;
  const o = present(c, view)[0];
  if (!o) return nothing;
  const base = view.base ?? 1;
  const n = o.values.length;
  const shown = o.values.map((_, i) => i).filter((i) => i >= base).slice(0, MAX_PLACES);
  const points = pointersInto(state, view.pointers[0], n - 1);
  const nodes = shown.map((i): Omit<TreeNodeModel, 'x' | 'y'> => {
    const cell = cellOf(c, o.id, i, o.values[i]);
    const up = base === 1 ? i + lowest(i) : i | (i + 1);
    const from = base === 1 ? i - lowest(i) + 1 : i & (i + 1);
    return {
      id: String(i),
      label: cell.text,
      note: covers(from, i),
      parent: up < n && up <= shown[shown.length - 1] ? String(up) : null,
      edge: null,
      width: Math.max(44, textWidth(cell.text)),
      marks: cell.marks,
      pointers: points[i] ?? [],
    };
  });
  return place(nodes, nodes.map(box), {
    caption: caption(c, new Set([o.id]), (_, i) => `${nameOf(state, o.id)}[${i}]`) ?? 'Under each node: the positions it covers',
    clipped: n - base > shown.length,
  });
}

