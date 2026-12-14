import { visibleLocals, type HeapObject, type ProgramState } from '../trace/replay';
import { isRef, type Value } from '../trace/types';

/** A reference from one object slot (field name, index, map key/value) to another object. */
export interface Edge {
  from: string;
  slot: string;
  to: string;
}

export interface HeapGraph {
  /** Objects to draw, in discovery order. */
  nodes: string[];
  /** Spanning-forest roots, in the order they are reached from the stack and statics. */
  roots: string[];
  /** Spanning-forest children (first time an object was reached), in slot order. */
  children: Map<string, string[]>;
  edges: Edge[];
  /** True when more objects were reachable than are drawn. */
  clipped: boolean;
}

export interface Size {
  width: number;
  height: number;
}

export interface Placement {
  x: number;
  y: number;
}

export interface Layout {
  positions: Map<string, Placement>;
  width: number;
  height: number;
}

const MAX_NODES = 250;

/** The references held by an object, in display order. */
export function refsOf(o: HeapObject): { slot: string; to: string }[] {
  const out: { slot: string; to: string }[] = [];
  const add = (slot: string, v: Value) => {
    if (isRef(v)) out.push({ slot, to: v.ref });
  };
  o.fields.forEach((v, k) => add(k, v));
  o.values.forEach((v, i) => add(String(i), v));
  o.entries.forEach(([k, v], i) => {
    add(`k${i}`, k);
    add(`v${i}`, v);
  });
  return out;
}

/** Noise objects that are not worth drawing: main's empty String[] args. */
function hidden(o: HeapObject): boolean {
  return o.kind === 'array' && o.className === 'java.lang.String[]' && o.length === 0;
}

/**
 * Builds the reachable heap graph. The backend sends objects and references only; whether two
 * reference fields form a tree or a doubly linked list is decided here, from the shape alone.
 */
export function buildGraph(state: ProgramState): HeapGraph {
  const rootRefs: string[] = [];
  for (const f of state.stack) for (const [, v] of visibleLocals(f, state)) if (isRef(v)) rootRefs.push(v.ref);
  state.statics.forEach((v) => isRef(v) && rootRefs.push(v.ref));

  const seen = new Set<string>();
  const nodes: string[] = [];
  const roots: string[] = [];
  const children = new Map<string, string[]>();
  const edges: Edge[] = [];
  let clipped = false;

  const visit = (id: string): boolean => {
    const o = state.heap.get(id);
    if (!o || hidden(o) || seen.has(id)) return false;
    if (nodes.length >= MAX_NODES) {
      clipped = true;
      return false;
    }
    seen.add(id);
    nodes.push(id);
    children.set(id, []);
    // Iterative-enough: depth is bounded by MAX_NODES.
    for (const r of refsOf(o)) {
      const target = state.heap.get(r.to);
      if (!target || hidden(target)) continue;
      const fresh = visit(r.to);
      if (seen.has(r.to)) edges.push({ from: id, slot: r.slot, to: r.to });
      if (fresh) children.get(id)!.push(r.to);
    }
    return true;
  };

  // Start from objects that no other object points to, so a chain reached part-way along by one
  // variable is still drawn whole from its head; then from the rest, for structures that are cycles.
  const pointedAt = new Set<string>();
  const reach = new Set<string>();
  const queue = [...rootRefs];
  while (queue.length > 0 && reach.size < MAX_NODES * 4) {
    const id = queue.pop()!;
    const o = state.heap.get(id);
    if (!o || reach.has(id)) continue;
    reach.add(id);
    for (const r of refsOf(o)) {
      if (r.to !== id) pointedAt.add(r.to);
      queue.push(r.to);
    }
  }
  for (const id of [...rootRefs.filter((r) => !pointedAt.has(r)), ...rootRefs]) {
    if (visit(id)) roots.push(id);
  }
  return { nodes, roots, children, edges, clipped };
}

const H_GAP = 28;
const V_GAP = 44;
const CHAIN_GAP = 56;
const COMPONENT_GAP = 40;
const ROW_GAP = 10;

/** Lays out each spanning tree, then packs the trees onto shelves no wider than maxWidth. */
export function layoutGraph(
  graph: HeapGraph,
  sizes: Map<string, Size>,
  maxWidth: number,
  kinds: Map<string, string> = new Map(),
): Layout {
  const size = (id: string): Size => sizes.get(id) ?? { width: 80, height: 40 };
  const positions = new Map<string, Placement>();

  let shelfX = 0;
  let shelfY = 0;
  let shelfHeight = 0;
  let totalWidth = 0;

  for (const root of graph.roots) {
    const local = new Map<string, Placement>();
    const box = isMatrix(graph, root, kinds)
      ? layoutMatrix(graph, root, size, local)
      : isChain(graph, root)
        ? layoutChain(graph, root, size, local)
        : layoutTree(graph, root, size, local);

    if (shelfX > 0 && shelfX + box.width > maxWidth) {
      shelfX = 0;
      shelfY += shelfHeight + COMPONENT_GAP;
      shelfHeight = 0;
    }
    local.forEach((p, id) => positions.set(id, { x: p.x + shelfX, y: p.y + shelfY }));
    shelfX += box.width + COMPONENT_GAP;
    shelfHeight = Math.max(shelfHeight, box.height);
    totalWidth = Math.max(totalWidth, shelfX - COMPONENT_GAP);
  }
  return { positions, width: totalWidth, height: shelfY + shelfHeight };
}

const SEQUENCES = new Set(['array', 'list', 'deque', 'queue', 'set', 'collection']);

/**
 * An array or list whose children are all arrays or collections with no children of their own: a
 * 2D array or an adjacency list. Drawn as a column with its rows beside it.
 */
export function isMatrix(graph: HeapGraph, root: string, kinds: Map<string, string>): boolean {
  const kids = graph.children.get(root) ?? [];
  return (
    (kinds.get(root) === 'array' || kinds.get(root) === 'list') &&
    kids.length >= 2 &&
    kids.every((k) => SEQUENCES.has(kinds.get(k) ?? '') && (graph.children.get(k)?.length ?? 0) === 0)
  );
}

/** The outer array on the left, its rows stacked to the right of it. */
function layoutMatrix(graph: HeapGraph, root: string, size: (id: string) => Size, out: Map<string, Placement>): Size {
  const r = size(root);
  out.set(root, { x: 0, y: 0 });
  const x = r.width + CHAIN_GAP;
  let y = 0;
  let width = r.width;
  for (const k of graph.children.get(root) ?? []) {
    const s = size(k);
    out.set(k, { x, y });
    y += s.height + ROW_GAP;
    width = Math.max(width, x + s.width);
  }
  return { width, height: Math.max(r.height, y - ROW_GAP) };
}

/** Every object in the tree has at most one child: a linked list, or a single object. */
function isChain(graph: HeapGraph, root: string): boolean {
  let id: string | undefined = root;
  while (id) {
    const kids: string[] = graph.children.get(id) ?? [];
    if (kids.length > 1) return false;
    id = kids[0];
  }
  return true;
}

function layoutChain(graph: HeapGraph, root: string, size: (id: string) => Size, out: Map<string, Placement>): Size {
  let x = 0;
  let height = 0;
  let id: string | undefined = root;
  while (id) {
    out.set(id, { x, y: 0 });
    const s = size(id);
    x += s.width + CHAIN_GAP;
    height = Math.max(height, s.height);
    id = graph.children.get(id)?.[0];
  }
  return { width: x - CHAIN_GAP, height };
}

/** Tidy top-down tree: each subtree gets the width of its widest level, parents centred above. */
function layoutTree(graph: HeapGraph, root: string, size: (id: string) => Size, out: Map<string, Placement>): Size {
  const span = new Map<string, number>();
  const measure = (id: string): number => {
    const kids = graph.children.get(id) ?? [];
    const own = size(id).width;
    const kidsWidth = kids.reduce((sum, k) => sum + measure(k), 0) + H_GAP * Math.max(0, kids.length - 1);
    const w = Math.max(own, kidsWidth);
    span.set(id, w);
    return w;
  };
  let bottom = 0;
  const place = (id: string, left: number, top: number) => {
    const s = size(id);
    const w = span.get(id)!;
    out.set(id, { x: left + (w - s.width) / 2, y: top });
    bottom = Math.max(bottom, top + s.height);
    const kids = graph.children.get(id) ?? [];
    const kidsWidth = kids.reduce((sum, k) => sum + span.get(k)!, 0) + H_GAP * Math.max(0, kids.length - 1);
    let x = left + (w - kidsWidth) / 2;
    for (const k of kids) {
      place(k, x, top + s.height + V_GAP);
      x += span.get(k)! + H_GAP;
    }
  };
  const width = measure(root);
  place(root, 0, 0);
  return { width, height: bottom };
}
