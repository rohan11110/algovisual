// Positions for trees and graphs. Pure geometry: ids and sizes in, coordinates out.

export interface TreeInput {
  id: string;
  parent: string | null;
  width: number;
  /** A place kept free so a lone left or right child is drawn on its own side. */
  phantom?: boolean;
}

const LEVEL = 74;
const GAP = 14;

/** A tidy top-down forest. Children keep their given order; x is the centre of a node. */
export function layoutForest(nodes: TreeInput[]): { at: Map<string, { x: number; y: number }>; width: number; height: number } {
  const children = new Map<string | null, TreeInput[]>();
  const known = new Set(nodes.map((n) => n.id));
  for (const n of nodes) {
    const p = n.parent !== null && known.has(n.parent) ? n.parent : null;
    if (!children.has(p)) children.set(p, []);
    children.get(p)!.push(n);
  }
  const at = new Map<string, { x: number; y: number }>();
  let height = 0;
  const shift = (n: TreeInput, dx: number) => {
    const stack = [n];
    while (stack.length > 0) {
      const c = stack.pop()!;
      at.get(c.id)!.x += dx;
      stack.push(...(children.get(c.id) ?? []));
    }
  };
  // Returns the right edge of the subtree placed from `left`.
  const place = (n: TreeInput, left: number, depth: number): number => {
    const y = 34 + depth * LEVEL;
    if (!n.phantom) height = Math.max(height, y + 44);
    const kids = children.get(n.id) ?? [];
    if (kids.length === 0) {
      at.set(n.id, { x: left + n.width / 2, y });
      return left + n.width;
    }
    let right = left;
    for (const k of kids) right = place(k, right === left ? left : right + GAP, depth + 1);
    const centre = (at.get(kids[0].id)!.x + at.get(kids[kids.length - 1].id)!.x) / 2;
    at.set(n.id, { x: centre, y });
    const over = left - (centre - n.width / 2);
    if (over > 0) {
      shift(n, over);
      right += over;
    }
    return Math.max(right, at.get(n.id)!.x + n.width / 2);
  };
  let right = 12;
  for (const root of children.get(null) ?? []) right = place(root, right, 0) + GAP * 2;
  return { at, width: right, height };
}

/** Straight layers for a directed graph without cycles, a settled spring layout for any other. */
export function layoutGraph(ids: string[], edges: [string, string][], directed: boolean): { at: Map<string, { x: number; y: number }>; width: number; height: number } {
  const layered = directed ? layers(ids, edges) : null;
  return layered ?? springs(ids, edges);
}

function layers(ids: string[], edges: [string, string][]) {
  const level = new Map(ids.map((id) => [id, 0]));
  const waiting = new Map(ids.map((id) => [id, 0]));
  for (const [, b] of edges) waiting.set(b, (waiting.get(b) ?? 0) + 1);
  const ready = ids.filter((id) => waiting.get(id) === 0);
  let done = 0;
  while (ready.length > 0) {
    const a = ready.shift()!;
    done++;
    for (const [x, b] of edges) {
      if (x !== a) continue;
      level.set(b, Math.max(level.get(b)!, level.get(a)! + 1));
      waiting.set(b, waiting.get(b)! - 1);
      if (waiting.get(b) === 0) ready.push(b);
    }
  }
  if (done < ids.length) return null; // a cycle
  const columns: string[][] = [];
  for (const id of ids) (columns[level.get(id)!] ??= []).push(id);
  const tallest = Math.max(...columns.map((c) => c.length));
  const at = new Map<string, { x: number; y: number }>();
  columns.forEach((c, i) => c.forEach((id, j) => at.set(id, { x: 44 + i * 110, y: 44 + (j + (tallest - c.length) / 2) * 78 + (i % 2) * 10 })));
  return { at, width: 88 + (columns.length - 1) * 110, height: 98 + (tallest - 1) * 78 };
}

function springs(ids: string[], edges: [string, string][]) {
  const n = ids.length;
  const pos = ids.map((_, i) => ({ x: Math.cos((2 * Math.PI * i) / n), y: Math.sin((2 * Math.PI * i) / n) }));
  const index = new Map(ids.map((id, i) => [id, i]));
  const links = edges.map(([a, b]) => [index.get(a)!, index.get(b)!] as const).filter(([a, b]) => a !== b);
  const k = 1.1;
  if (n <= 80) {
    for (let round = 0; round < 250; round++) {
      const heat = 0.12 * (1 - round / 250);
      const move = pos.map(() => ({ x: 0, y: 0 }));
      for (let i = 0; i < n; i++) {
        for (let j = i + 1; j < n; j++) {
          const dx = pos[i].x - pos[j].x;
          const dy = pos[i].y - pos[j].y;
          const d = Math.max(0.05, Math.hypot(dx, dy));
          const f = (k * k) / d / d;
          move[i].x += dx * f;
          move[i].y += dy * f;
          move[j].x -= dx * f;
          move[j].y -= dy * f;
        }
        // A light pull to the middle keeps separate components on the page.
        move[i].x -= pos[i].x * 0.35;
        move[i].y -= pos[i].y * 0.35;
      }
      for (const [a, b] of links) {
        const dx = pos[a].x - pos[b].x;
        const dy = pos[a].y - pos[b].y;
        const d = Math.hypot(dx, dy) / k;
        move[a].x -= dx * d;
        move[a].y -= dy * d;
        move[b].x += dx * d;
        move[b].y += dy * d;
      }
      for (let i = 0; i < n; i++) {
        const d = Math.max(1e-6, Math.hypot(move[i].x, move[i].y));
        pos[i].x += (move[i].x / d) * Math.min(d, heat);
        pos[i].y += (move[i].y / d) * Math.min(d, heat);
      }
    }
  }
  // Scale so the closest pair is comfortably apart.
  let closest = Infinity;
  for (let i = 0; i < n; i++) for (let j = i + 1; j < n; j++) closest = Math.min(closest, Math.hypot(pos[i].x - pos[j].x, pos[i].y - pos[j].y));
  const scale = n > 1 ? Math.min(400, 78 / Math.max(0.05, closest)) : 1;
  const minX = Math.min(...pos.map((p) => p.x));
  const minY = Math.min(...pos.map((p) => p.y));
  const at = new Map(ids.map((id, i) => [id, { x: 44 + (pos[i].x - minX) * scale, y: 44 + (pos[i].y - minY) * scale }]));
  const all = [...at.values()];
  return { at, width: Math.max(...all.map((p) => p.x)) + 44, height: Math.max(...all.map((p) => p.y)) + 44 };
}
