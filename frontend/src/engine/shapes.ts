// The shape of a class of linked nodes, judged by how its objects really pointed at each other.

import type { HeapObject } from '../trace/replay';
import { isRef, type TypeInfo } from '../trace/types';
import type { Profile, Snapshot } from './profile';

export interface NodeShape {
  kind: 'linkedList' | 'tree' | 'graph';
  /** Fields to follow. */
  links: string[];
  /** A field that points back along another one (previous, parent). */
  back: string | null;
  confidence: number;
  reason: string;
}

/** The nodes a field leads to: directly, or through one array, list or map. */
export function follow(heap: Map<string, HeapObject>, o: HeapObject, field: string, cls: string): { to: string; slot: string }[] {
  const v = o.fields.get(field);
  if (v === undefined || !isRef(v)) return [];
  const target = heap.get(v.ref);
  if (!target) return [];
  if (target.className === cls) return [{ to: target.id, slot: field }];
  const out: { to: string; slot: string }[] = [];
  target.values.forEach((x, i) => {
    if (isRef(x) && heap.get(x.ref)?.className === cls) out.push({ to: x.ref, slot: String(i) });
  });
  for (const [k, x] of target.entries) {
    if (isRef(x) && heap.get(x.ref)?.className === cls) {
      out.push({ to: x.ref, slot: isRef(k) ? '' : typeof k === 'object' && k !== null && 'char' in k ? k.char : String(k) });
    }
  }
  return out;
}

interface Counted {
  edges: number;
  shared: number;
  cyclic: boolean;
  nodes: number;
}

function count(s: Snapshot, cls: string, links: string[]): Counted {
  const nodes = [...s.live].map((id) => s.heap.get(id)).filter((o): o is HeapObject => o?.className === cls);
  const inDegree = new Map<string, number>();
  const next = new Map<string, string[]>();
  let edges = 0;
  for (const n of nodes) {
    const to = links.flatMap((f) => follow(s.heap, n, f, cls).map((x) => x.to));
    next.set(n.id, to);
    edges += to.length;
    for (const t of to) inDegree.set(t, (inDegree.get(t) ?? 0) + 1);
  }
  // Remove nodes nobody points to until none are left; what remains is on or behind a cycle.
  const left = new Map(inDegree);
  const ready = nodes.filter((n) => !left.get(n.id)).map((n) => n.id);
  let removed = 0;
  while (ready.length > 0) {
    const id = ready.pop()!;
    removed++;
    for (const t of next.get(id) ?? []) {
      left.set(t, left.get(t)! - 1);
      if (left.get(t) === 0) ready.push(t);
    }
  }
  return { edges, shared: [...inDegree.values()].filter((n) => n > 1).length, cyclic: removed < nodes.length, nodes: nodes.length };
}

/** Whether following g from where f leads comes back, at every live node where both are set. */
function pointsBack(s: Snapshot, cls: string, f: string, g: string): { pairs: number; back: number } {
  let pairs = 0;
  let back = 0;
  for (const id of s.live) {
    const o = s.heap.get(id);
    if (o?.className !== cls) continue;
    for (const { to } of follow(s.heap, o, f, cls)) {
      pairs++;
      if (follow(s.heap, s.heap.get(to)!, g, cls).some((x) => x.to === id)) back++;
    }
  }
  return { pairs, back };
}

export function nodeShape(type: TypeInfo, p: Profile): NodeShape | null {
  const one = type.fields.filter((f) => f.link === 'one').map((f) => f.name);
  const many = type.fields.filter((f) => f.link === 'many').map((f) => f.name);
  if (one.length + many.length === 0) return null;
  const snaps = p.snapshots.filter((s) => [...s.live].filter((id) => s.heap.get(id)?.className === type.name).length > 1);
  if (snaps.length === 0) return null;
  const all = [...one, ...many];

  // A field that undoes another: previous, parent.
  let back: string | null = null;
  if (all.length > 1) {
    const undoes = (g: string) => {
      let pairs = 0;
      let returned = 0;
      for (const s of snaps) {
        for (const f of all) {
          if (f === g) continue;
          const r = pointsBack(s, type.name, f, g);
          pairs += r.pairs;
          returned += r.back;
        }
      }
      return pairs > 0 && returned / pairs > 0.7;
    };
    const candidates = one.filter(undoes);
    if (candidates.length > 1) {
      // Each undoes the other (a doubly linked list). The forward one is set on the first node made.
      const first = [...p.final.heap.values()].find((o) => o.className === type.name);
      const early = snaps[0].heap.get(first?.id ?? '') ?? first;
      back = candidates.find((g) => !isRef(early?.fields.get(g) ?? null)) ?? candidates[candidates.length - 1];
    } else back = candidates[0] ?? null;
  }
  const links = all.filter((f) => f !== back);
  const counts = snaps.map((s) => count(s, type.name, links));
  const share = (test: (c: Counted) => boolean) => counts.filter(test).length / counts.length;
  const forest = share((c) => !c.cyclic && c.shared === 0);

  if (links.length === 1 && many.length === 0) {
    return {
      kind: 'linkedList',
      links,
      back,
      confidence: 0.95,
      reason: back ? `Each node points forward (${links[0]}) and back (${back}): a doubly linked list` : `Each node points to one other node (${links[0]})`,
    };
  }
  if (forest >= 0.6) {
    return { kind: 'tree', links, back, confidence: 0.75 + 0.2 * forest, reason: `Nodes branch through ${links.join(', ')}, and no node ever had two parents` };
  }
  // Deleting or rotating nodes leaves short-lived double references; a few are still a tree.
  const loose = share((c) => !c.cyclic && c.shared <= Math.max(1, c.nodes * 0.15));
  if (many.length === 0 && loose >= 0.6) {
    return { kind: 'tree', links, back, confidence: 0.7, reason: `Nodes branch through ${links.join(', ')} with hardly any node reached twice` };
  }
  return { kind: 'graph', links, back, confidence: many.length > 0 ? 0.85 : 0.6, reason: `Nodes refer to each other through ${links.join(', ')}, with shared or circular references` };
}
