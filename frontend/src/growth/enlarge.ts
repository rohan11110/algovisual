// Makes larger inputs out of the example the user gave. What makes an example fit its problem is
// kept where it can be seen: sorted numbers stay sorted, different ones stay different, text and
// repeated numbers are the example repeated (a palindrome stays one, brackets stay balanced), edges
// stay between nodes that exist. The same example always gives the same inputs.

import { kindOf, Num, type Param, type Value } from '../leetcode/harness';

export interface Choice {
  /** Parameters that get larger together. */
  names: string[];
}

export interface Input {
  /** The n of the chart: the length, count or number that grew. */
  n: number;
  values: Value[];
  pos?: Value;
}

const num = (x: number) => new Num(String(x));
const isInt = (v: Value): v is Num => v instanceof Num && v.isInteger;
const ints = (v: Value): number[] | null => (Array.isArray(v) && v.length > 0 && v.every(isInt) ? v.map((x) => Number(x.raw)) : null);
const isRows = (v: Value): v is Value[][] => Array.isArray(v) && v.length > 0 && v.every(Array.isArray);
const ascending = (xs: number[]) => xs.every((x, i) => i === 0 || xs[i - 1] <= x);

/** Small and repeatable (mulberry32). */
function random(seed: number): () => number {
  let a = seed;
  return () => {
    a = (a + 0x6d2b79f5) | 0;
    let t = Math.imul(a ^ (a >>> 15), 1 | a);
    t = (t + Math.imul(t ^ (t >>> 7), 61 | t)) ^ t;
    return ((t ^ (t >>> 14)) >>> 0) / 4294967296;
  };
}

function shuffled(xs: number[], rnd: () => number): number[] {
  const out = [...xs];
  for (let i = out.length - 1; i > 0; i--) {
    const j = Math.floor(rnd() * (i + 1));
    [out[i], out[j]] = [out[j], out[i]];
  }
  return out;
}

function sizeOf(v: Value): number | null {
  if (typeof v === 'string' || Array.isArray(v)) return v.length;
  return null;
}

/** Whether a parameter can be made larger: a text, a sequence, or a whole number above 1. */
function canGrow(p: Param, v: Value): boolean {
  const kind = kindOf(p.type);
  if (!kind) return false;
  if (kind.k === 'array' || kind.k === 'list' || kind.k === 'ListNode' || kind.k === 'String') return (sizeOf(v) ?? 0) > 0;
  if (kind.k === 'TreeNode') return Array.isArray(v) && v.length > 0;
  return (kind.k === 'int' || kind.k === 'long') && isInt(v) && Number(v.raw) > 1;
}

/** What can be made larger: everything that has a length together, or one parameter by itself. The first is the default. */
export function choices(params: Param[], values: Value[]): Choice[] {
  const growing = params.filter((p, i) => canGrow(p, values[i]));
  const long = growing.filter((p) => sizeOf(values[params.indexOf(p)]) !== null).map((p) => p.name);
  const linked = new Set(long.length > 0 ? lengths(params, values).keys() : []);
  const numbers = growing.filter((p) => sizeOf(values[params.indexOf(p)]) === null && !linked.has(p.name)).map((p) => p.name);
  const all = long.length > 0 ? long : numbers;
  const out: string[][] = all.length > 0 ? [all] : [];
  const singles = long.length > 1 ? [...long, ...numbers] : long.length === 1 ? numbers : numbers.length > 1 ? numbers : [];
  for (const n of singles) out.push([n]);
  return out.map((names) => ({ names }));
}

/** Whole-number parameters that state a length of another one ("m" and "n", "numCourses"), and which. */
function lengths(params: Param[], values: Value[]): Map<string, number> {
  const out = new Map<string, number>();
  params.forEach((p, i) => {
    const v = values[i];
    if (!isInt(v)) return;
    const n = Number(v.raw);
    const of = values.findIndex((x, j) => j !== i && (sizeOf(x) === n || nodesOf(x, n)));
    if (of >= 0 && n > 1) out.set(p.name, of);
  });
  return out;
}

/** Whether rows look like edges between nodes 0..n-1 or 1..n. */
function nodesOf(v: Value, n: number): boolean {
  if (!isRows(v) || !v.every((r) => r.length === v[0].length && (r.length === 2 || r.length === 3) && r.every(isInt))) return false;
  const ends = v.flatMap((r) => r.slice(0, 2).map((x) => Number((x as Num).raw)));
  return Math.min(...ends) >= 0 && (Math.max(...ends) === n - 1 || Math.max(...ends) === n);
}

/** The example with the chosen parameters made larger, so that the longest of them has about n elements. */
export function enlarge(params: Param[], values: Value[], choice: Choice, n: number, pos?: Value): Input {
  const grow = new Set(choice.names);
  const stated = lengths(params, values);
  // Edges grow with the number of nodes, which is then what n counts.
  const nodes = params.findIndex((p, i) => isInt(values[i]) && params.some((q, j) => grow.has(q.name) && nodesOf(values[j], Number((values[i] as Num).raw))) && stated.has(p.name));
  const longest = nodes >= 0 ? Number((values[nodes] as Num).raw) : Math.max(1, ...params.map((p, i) => (grow.has(p.name) ? (sizeOf(values[i]) ?? 0) : 0)));
  const factor = n / longest;
  let reached = 0;

  const out = params.map((p, i): Value => {
    const v = values[i];
    if (!grow.has(p.name)) return v;
    const rnd = random(1 + i * 1000 + n);
    const kind = kindOf(p.type)!;
    if (isInt(v)) {
      reached = Math.max(reached, n);
      return num(n);
    }
    const length = Math.max(1, Math.round(sizeOf(v)! * factor));
    if (typeof v === 'string') {
      const text = v.repeat(Math.max(1, Math.round(factor)));
      reached = Math.max(reached, text.length);
      return text;
    }
    if (nodes >= 0 && nodesOf(v, longest)) {
      reached = Math.max(reached, n);
      return edges(v as Value[][], longest, n, length, rnd);
    }
    if (kind.k === 'TreeNode') {
      reached = Math.max(reached, length);
      return tree(v as Value[], length, rnd);
    }
    const made = isRows(v) ? rows(v, length) : sequence(v as Value[], length, rnd);
    reached = Math.max(reached, made.length);
    return made;
  });

  // Lengths passed as numbers follow the sequences they describe.
  params.forEach((p, i) => {
    const of = stated.get(p.name);
    if (of === undefined || grow.has(p.name) || !grow.has(params[of].name)) return;
    out[i] = i === nodes ? num(n) : num(sizeOf(out[of]) ?? n);
  });
  // A node given by its value has to be in the new tree.
  params.forEach((p, i) => {
    const at = params.findIndex((q, j) => j < i && q.type === 'TreeNode' && grow.has(q.name));
    if (p.type !== 'TreeNode' || !isInt(values[i]) || at < 0) return;
    const there = (out[at] as Value[]).filter((x) => x !== null);
    out[i] = there[Math.min(there.length - 1, i % 2 === 0 ? there.length - 1 : Math.floor(there.length / 2))];
  });
  const scaledPos = isInt(pos ?? null) && Number((pos as Num).raw) > 0 ? num(Math.floor(Number((pos as Num).raw) * factor)) : pos;
  return { n: reached, values: out, pos: scaledPos };
}

function tile<T>(xs: T[], length: number): T[] {
  return Array.from({ length }, (_, i) => xs[i % xs.length]);
}

function sequence(v: Value[], length: number, rnd: () => number): Value[] {
  const xs = ints(v);
  if (!xs) {
    const words = v.every((x) => typeof x === 'string') ? (v as string[]) : null;
    // Different words stay different; characters and true/false repeat.
    if (!words || words.every((w) => w.length === 1) || new Set(words).size < words.length) return tile(v, length);
    return Array.from({ length }, (_, i) => words[i % words.length] + (i < words.length ? '' : letters(Math.floor(i / words.length))));
  }
  const sorted = xs.length > 2 && ascending(xs);
  if (new Set(xs).size < xs.length) {
    const t = tile(xs, length);
    return (sorted ? t.sort((a, b) => a - b) : t).map(num);
  }
  const lo = Math.min(...xs);
  const hi = Math.max(...xs);
  let made: number[];
  if (lo >= 0 && lo <= 1 && hi <= xs.length && xs.length > 2) {
    // Numbers 1..n, or 0..n with one missing: problems where values are also positions.
    const all = Array.from({ length: length + (hi - lo + 1 - xs.length) }, (_, i) => lo + i);
    if (all.length > length) all.splice(Math.floor(all.length / 2), all.length - length);
    made = shuffled(all, rnd);
  } else {
    // Different numbers from a range that grows with the count, so they do not crowd.
    const gap = Math.max(2, Math.ceil((hi - lo + 1) / xs.length));
    made = shuffled(Array.from({ length }, (_, i) => lo + i * gap + Math.floor(rnd() * gap)), rnd);
  }
  return (sorted ? made.sort((a, b) => a - b) : made).map(num);
}

function letters(i: number): string {
  let out = '';
  for (let k = i; k > 0; k = Math.floor(k / 26)) out += String.fromCharCode(97 + (k % 26));
  return out;
}

/** A grid gets larger both ways; a list of intervals, pairs or neighbour lists gets more rows. */
function rows(v: Value[][], length: number): Value[] {
  const width = v[0].length;
  const numeric = v.every((r) => r.every(isInt));
  const flat = numeric ? v.flat().map((x) => Number((x as Num).raw)) : [];
  if (v.length > 1 && v.every((r, i) => r.length === i + 1)) {
    return Array.from({ length }, (_, i) => tile(v[i % v.length], i + 1));
  }
  if (v.every((r) => r.length === width) && (width === v.length || width > 3 || !numeric)) {
    const cols = Math.max(1, Math.round((width * length) / v.length));
    if (numeric && new Set(flat).size === flat.length) {
      const sorted = ascending(flat);
      const step = sorted ? Math.max(1, Math.round((flat[flat.length - 1] - flat[0]) / flat.length)) : 1;
      return Array.from({ length }, (_, r) => Array.from({ length: cols }, (_, c) => num(flat[0] + (r * cols + c) * step)));
    }
    return Array.from({ length }, (_, r) => tile(v[r % v.length], cols));
  }
  if (!numeric) return tile(v, length);
  // Neighbour lists: copies of the graph, each linked to the next. Otherwise intervals, moved along.
  const lists = flat.every((x) => x >= 0 && x < v.length) && !v.every((r) => r.length === width);
  const shift = lists ? v.length : flat.length === 0 ? 0 : Math.max(...flat) - Math.min(...flat) + 1;
  return Array.from({ length }, (_, i) => {
    const copy = Math.floor(i / v.length);
    const row = v[i % v.length].map((x) => Number((x as Num).raw) + copy * shift).filter((x) => !lists || x < length);
    if (lists && i % v.length === v.length - 1 && i + 1 < length) row.push(i + 1);
    return row.map(num);
  });
}

/** Edges between n nodes, as dense as in the example and pointing the same way. */
function edges(v: Value[][], before: number, n: number, wanted: number, rnd: () => number): Value[] {
  const pairs = v.map((r) => r.map((x) => Number((x as Num).raw)));
  const base = Math.max(...pairs.flatMap((r) => r.slice(0, 2))) === before ? 1 : 0;
  const down = pairs.every((r) => r[0] > r[1]);
  const up = pairs.every((r) => r[0] < r[1]);
  const seen = new Set<string>();
  const out: Value[] = [];
  for (let k = 0; out.length < wanted && k < wanted * 4; k++) {
    // First a path of links to an earlier node, so that most nodes can be reached.
    const b = out.length + 1 < n ? out.length + 1 : 1 + Math.floor(rnd() * (n - 1));
    const a = Math.floor(rnd() * b);
    if (n < 2 || seen.has(`${a},${b}`)) continue;
    seen.add(`${a},${b}`);
    const pair = down || (!up && rnd() < 0.5) ? [b, a] : [a, b];
    out.push([...pair.map((x) => x + base), ...pairs[out.length % pairs.length].slice(2)].map(num));
  }
  return out;
}

/** A full tree, level by level. A search tree stays one. */
function tree(v: Value[], count: number, rnd: () => number): Value[] {
  const given = ints(v.filter((x) => x !== null));
  if (!given) return tile(v.filter((x) => x !== null), count);
  if (!isSearchTree(v)) return sequence(v.filter((x) => x !== null), count, rnd);
  const out: Value[] = Array.from({ length: count }, () => null);
  let next = 1;
  const walk = (i: number) => {
    if (i >= count) return;
    walk(2 * i + 1);
    out[i] = num(next++);
    walk(2 * i + 2);
  };
  walk(0);
  return out;
}

function isSearchTree(v: Value[]): boolean {
  if (v.length < 3 || !isInt(v[0])) return false;
  const queue: [number, number][] = [[-Infinity, Infinity]];
  for (let i = 0; i < v.length; i++) {
    // Slots are filled in the order their parents were read, so slot i belongs to the i-th range.
    const range = queue[i];
    const x = v[i];
    if (!range) return false;
    if (x === null) continue;
    if (!isInt(x)) return false;
    const n = Number(x.raw);
    if (n <= range[0] || n >= range[1]) return false;
    queue.push(...([[range[0], n], [n, range[1]]] as [number, number][]));
  }
  return true;
}
