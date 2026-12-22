// The semantic classifier: decides what each structure in a run means. The declared type only says
// which readings are possible; how the code fills and walks a structure (static analysis), what
// happened to it (the trace) and the problem statement decide between them.

import { shortClass, shortMethod, type HeapObject } from '../trace/replay';
import { isRef, type CodeAnalysis, type Fact, type FactKind, type RunResult, type VariableInfo } from '../trace/types';
import { isHeapClass, isLinkedClass } from './java/adapter';
import { profile, type Profile, type Usage } from './profile';
import { readProblem, type ProblemSignal } from './problem';
import { nodeShape } from './shapes';
import { scopeOf } from './naming';
import type { Classification, Roles, TextVariable, View, ViewKind } from './types';

/** Below this, the first view is not trusted to open by itself. */
export const CONFIDENT = 0.55;

/** How much a kind of view tells about an algorithm, when several fit equally well. */
const SALIENCE: Record<ViewKind, number> = {
  graph: 1, grid: 1, dp: 1, tree: 0.97, linkedList: 0.97, heap: 0.93, unionFind: 1, segmentTree: 1, fenwick: 1, recursion: 0.9, matrix: 0.85, bits: 0.85,
  text: 0.83, array: 0.82, stack: 0.8, map: 0.8, queue: 0.78, set: 0.6, list: 0.6,
};

/** Independent pieces of evidence: each one removes part of the remaining doubt. */
const together = (...weights: number[]) => 1 - weights.reduce((doubt, w) => doubt * (1 - w), 1);

const varName = (key: string) => key.slice(key.indexOf('#') + 1);

interface Evidence {
  usage: Usage;
  object: HeapObject;
  name: string;
  vars: VariableInfo[];
  facts: (kind: FactKind) => (Fact & { scope: string })[];
  pointers: string[][];
}

const quote = (f: Fact) => `Line ${f.line}: ${f.text}`;

export function classify(
  result: RunResult,
  problemText = '',
  lastLine = Infinity,
  p: Profile = profile(result.events, result.analysis, lastLine),
): Classification {
  const analysis = result.analysis ?? null;
  const signals = readProblem(problemText);
  const views: View[] = [];
  let nextId = 0;
  const add = (v: Omit<View, 'id' | 'pointers'> & { pointers?: string[][] }) => {
    const view: View = { id: `v${++nextId}`, pointers: [], ...v };
    support(view, signals);
    views.push(view);
    return view;
  };

  const evidence = new Map<string, Evidence>();
  for (const u of p.usage.values()) {
    const object = p.final.heap.get(u.id);
    if (object) evidence.set(u.id, gather(u, object, p));
  }
  const active = [...evidence.values()].filter((e) => e.usage.reads + e.usage.writes + touches(e.usage) > 0 || rowsTouched(e, p));

  // ---- two dimensions: a table of answers, a map of cells, connections, or plain numbers ----
  const graphs: View[] = [];
  const tables: Evidence[] = [];
  for (const e of active) {
    if (e.object.kind !== 'array' && e.object.kind !== 'list' && e.object.kind !== 'map') continue;
    if (e.usage.contained) continue;
    const adjacency = e.facts('adjacency');
    if (adjacency.length > 0 && e.facts('neighbours').length === 0) {
      const f = adjacency[0];
      graphs.push(
        add({
          kind: 'graph',
          title: e.name,
          targets: [e.object.id],
          confidence: 0.92,
          reasons: [
            f.vars[2] === 'matrix'
              ? `${e.name}[${f.vars[0]}][${f.vars[1]}] decides whether ${f.vars[1]} is visited next from ${f.vars[0]}: an adjacency matrix`
              : `Looking up ${f.vars[0]} in ${e.name} gives the nodes to visit next: adjacency lists`,
            quote(f),
          ],
          roles: roles(f),
        }),
      );
      continue;
    }
    if (isGrid2d(e.object, p)) tables.push(e);
  }

  const overlays: Evidence[] = [];
  for (const e of tables) {
    const id = e.object.id;
    const neighbours = e.facts('neighbours');
    const recurrence = e.facts('recurrence');
    const memo = e.facts('memo');
    const edges = e.facts('edgeList');
    const booleans = e.object.className.startsWith('boolean');
    if (edges.length > 0) {
      if (graphs.length === 0) {
        add({ kind: 'matrix', title: e.name, targets: [id], confidence: 0.6, reasons: [`Each row of ${e.name} is an edge`, quote(edges[0])], pointers: e.pointers });
      }
      continue;
    }
    if (booleans && neighbours.length > 0 && tables.some((x) => x !== e && x.facts('neighbours').length > 0 && !x.object.className.startsWith('boolean'))) {
      overlays.push(e); // marks cells of another grid
      continue;
    }
    if (recurrence.length > 0 || (memo.length > 0 && neighbours.length === 0)) {
      const f = recurrence[0] ?? memo[0];
      const both = neighbours.length > 0;
      add({
        kind: 'dp',
        title: e.name,
        targets: [id],
        confidence: together(recurrence.length > 0 ? 0.85 : 0.75, recurrence.length > 1 ? 0.4 : 0, memo.length > 0 ? 0.3 : 0) * (both ? 0.6 : 1),
        reasons: [
          recurrence.length > 0 ? `Cells of ${e.name} are computed from other cells of ${e.name}: a table of sub-answers` : `${e.name} stores the results of recursive calls`,
          quote(f),
        ],
        pointers: e.pointers,
      });
      if (!both) continue;
    }
    if (neighbours.length > 0) {
      const f = neighbours.find((x) => x.vars.length === 2);
      add({
        kind: 'grid',
        title: e.name,
        targets: [id],
        confidence: 0.92,
        reasons: [`Cells of ${e.name} are reached from the cells next to them`, quote(neighbours[0])],
        pointers: e.pointers,
        roles: f ? { scope: f.scope, first: f.vars[0], second: f.vars[1], entry: null, waiting: [], matrix: true } : undefined,
      });
      continue;
    }
    // Nothing in the code settles it: the problem statement may.
    const says = signals.find((s) => s.kind === 'graph' || s.kind === 'grid' || s.kind === 'dp');
    const square = e.object.values.length > 1 && rowLength(e.object, p) === e.object.values.length;
    if (says && says.kind === 'grid') {
      add({ kind: 'grid', title: e.name, targets: [id], confidence: 0.6, reasons: [`The problem talks about a grid ("${says.phrase}")`, `${e.name} is a 2D array`], pointers: e.pointers });
    } else if (says && says.kind === 'graph' && square && zeroOne(e.object, p)) {
      add({ kind: 'graph', title: e.name, targets: [id], confidence: 0.6, reasons: [`The problem talks about a graph ("${says.phrase}")`, `${e.name} is square and holds only 0 and 1`] });
    } else {
      // A table only ever walked row by row (a list of directions) says little about the algorithm.
      const indexed = e.pointers.some((d) => d.length > 0);
      add({ kind: 'matrix', title: e.name, targets: [id], confidence: indexed ? 0.75 : 0.5, reasons: [`${e.name} is a 2D array read and written by position, with no links between its cells`], pointers: e.pointers });
    }
  }
  for (const o of overlays) {
    const host = views.find((v) => v.kind === 'grid');
    if (host) (host.visited ??= []).push(o.object.id);
  }
  for (const e of active) {
    if (e.facts('visited').length > 0) for (const g of graphs) (g.visited ??= []).push(e.object.id);
  }

  // ---- linked nodes ----
  for (const t of analysis?.types ?? []) {
    const shape = nodeShape(t, p);
    if (!shape) continue;
    add({
      kind: shape.kind,
      title: shortClass(t.name),
      targets: [],
      confidence: shape.confidence,
      reasons: [shape.reason, `Class ${shortClass(t.name)} refers to itself (line ${t.line})`],
      nodeClass: t.name,
      links: shape.links,
      back: shape.back,
    });
  }

  // ---- trees kept in an array (or map): the code says how to get from a place to its parent or children ----
  const inArray = new Map<string, View>();
  for (const e of active) {
    if (e.name === '' || e.usage.contained || !['array', 'list', 'map'].includes(e.object.kind) || isGrid2d(e.object, p)) continue;
    const id = e.object.id;
    const climb = e.facts('parentLink');
    const pair = e.facts('childPair');
    const steps = e.facts('lowbit');
    const up = steps.find((f) => f.vars[1] === 'up');
    if (climb.length > 0) {
      const self = climb.some((f) => f.vars[1] === 'self');
      inArray.set(id, add({
        kind: 'unionFind',
        title: e.name,
        targets: [id],
        confidence: self ? 0.92 : 0.8,
        reasons: [`${climb[0].vars[0]} moves to ${e.name}[${climb[0].vars[0]}] until it reaches a root, which ${self ? 'points to itself' : 'holds a negative number'}: groups stored as trees`, quote(climb[0])],
        pointers: e.pointers,
        climbers: [...new Set(climb.map((f) => f.vars[0]))],
      }));
    } else if (pair.length > 0) {
      const base = pair[0].vars[1] === '0' ? 0 : 1;
      inArray.set(id, add({
        kind: 'segmentTree',
        title: e.name,
        targets: [id],
        confidence: 0.93,
        reasons: [`Each entry of ${e.name} is made from the entries at ${base === 1 ? '2i and 2i + 1' : '2i + 1 and 2i + 2'}: a segment tree stored in an array`, quote(pair[0])],
        pointers: e.pointers,
        base,
        spans: e.facts('nodeRange').map((f) => ({ method: f.vars[0], node: f.vars[1], lo: f.vars[2], hi: f.vars[3], open: f.vars[4] === 'open' })),
      }));
    } else if (up) {
      inArray.set(id, add({
        kind: 'fenwick',
        title: e.name,
        targets: [id],
        confidence: 0.93,
        reasons: [`Positions in ${e.name} move by their lowest set bit: a Fenwick tree (binary indexed tree)`, quote(up)],
        pointers: e.pointers,
        base: up.vars[2] === '0' ? 0 : 1,
      }));
    }
  }
  /** The size or rank of each group, or the pending updates of each node: kept beside a tree, not a table of answers. */
  const beside = (e: Evidence) =>
    [...inArray.values()].some((v) => {
      const tree = p.final.heap.get(v.targets[0])!;
      const same = tree.kind !== 'map' && tree.length === e.object.length;
      return same && (v.kind === 'unionFind' || (v.kind === 'segmentTree' && e.facts('heapIndex').length > 0));
    });

  // ---- one dimension ----
  const plain: { e: Evidence; confidence: number; reasons: string[] }[] = [];
  const linkFields = new Set((analysis?.types ?? []).flatMap((t) => t.fields.filter((f) => f.link).map((f) => `${t.name}#${f.name}`)));
  const nodeNames = new Set(graphs.flatMap((g) => (g.roles ? [g.roles.first, g.roles.second] : [])));
  for (const e of active) {
    if (e.object.kind !== 'array' || isGrid2d(e.object, p) || graphs.some((g) => g.targets.includes(e.object.id)) || inArray.has(e.object.id)) continue;
    const { reads, writes } = e.usage;
    if (e.usage.contained && e.facts('compare').length + e.facts('swap').length + e.facts('recurrence').length === 0) continue;
    if ([...e.usage.names].some((n) => linkFields.has(n))) continue; // the children of a node: drawn with the nodes
    if (e.name === '' || reads + writes === 0 || e.usage.contained && e.object.values.length < 4) continue;
    const child = e.facts('heapIndex').some((f) => f.vars[0] === 'child');
    const parent = e.facts('heapIndex').some((f) => f.vars[0] === 'parent');
    if (child && (parent || e.facts('swap').length > 0)) {
      const f = e.facts('heapIndex')[0];
      add({ kind: 'heap', title: e.name, targets: [e.object.id], confidence: 0.9, reasons: [`${e.name} is indexed by 2i+1 and (i-1)/2: a binary heap stored in an array`, quote(f)], pointers: e.pointers });
      continue;
    }
    // dist[v] = dist[u] + 1 also builds on earlier entries, but walks a graph, not a table.
    const recurrence = e.facts('recurrence').filter((f) => !nodeNames.has(f.vars[0]));
    const memo = e.facts('memo');
    if ((recurrence.length > 0 || memo.length > 0) && !beside(e)) {
      add({
        kind: 'dp',
        title: e.name,
        targets: [e.object.id],
        confidence: together(recurrence.length > 0 ? 0.8 : 0.78, recurrence.length > 1 ? 0.3 : 0),
        reasons: [
          recurrence.length > 0 ? `Entries of ${e.name} are computed from earlier entries` : `${e.name} stores the results of recursive calls`,
          quote(recurrence[0] ?? memo[0]),
        ],
        pointers: e.pointers,
      });
      continue;
    }
    const swap = e.facts('swap');
    const halving = e.facts('halving');
    const compare = e.facts('compare');
    plain.push({
      e,
      confidence: together(0.6, swap.length > 0 ? 0.8 : 0, halving.length > 0 ? 0.8 : 0, compare.length > 0 ? 0.4 : 0, reads > 4 ? 0.3 : 0),
      reasons: [
        swap.length > 0 ? `Elements of ${e.name} are moved around in place` : halving.length > 0 ? `The search range in ${e.name} is halved each time` : `${e.name} is read and written by position`,
        ...[...swap, ...halving, ...compare].slice(0, 1).map(quote),
      ],
    });
  }
  if (plain.length > 0) {
    plain.sort((a, b) => b.confidence - a.confidence || b.e.usage.reads + b.e.usage.writes - a.e.usage.reads - a.e.usage.writes);
    add({
      kind: 'array',
      title: [...new Set(plain.map((x) => x.e.name))].slice(0, 3).join(', '),
      targets: plain.map((x) => x.e.object.id),
      confidence: plain[0].confidence,
      reasons: plain[0].reasons,
      pointers: [[...new Set(plain.flatMap((x) => x.e.pointers[0] ?? []))]],
      ranges: plain.flatMap((x) => x.e.facts('window').map((f) => ({ of: x.e.object.id, first: f.vars[0], last: f.vars[1] }))),
    });
  }

  // ---- texts: worth drawing when the code works with positions in them, or builds and takes back ----
  const text = textView(analysis?.variables ?? [], active, p, lastLine);
  if (text) add(text);

  const bits = bitsView(analysis?.variables ?? [], p, lastLine);
  if (bits) add(bits);

  // ---- collections: how they are used says what they are ----
  const groups = new Map<string, { kind: ViewKind; top?: 'front' | 'back'; confidence: number; reasons: string[]; members: Evidence[] }>();
  for (const e of active) {
    if (e.usage.contained || graphs.some((g) => g.targets.includes(e.object.id)) || inArray.has(e.object.id)) continue;
    const c = collection(e);
    if (!c || e.name === '') continue;
    const key = `${c.kind}:${e.name}`;
    const g = groups.get(key);
    if (g) g.members.push(e);
    else groups.set(key, { ...c, members: [e] });
  }
  for (const g of groups.values()) {
    const memo = g.members[0].facts('memo');
    add({
      kind: g.kind,
      title: g.members[0].name,
      targets: g.members.map((m) => m.object.id),
      confidence: g.confidence,
      reasons: memo.length > 0 ? [`${g.members[0].name} remembers the results of recursive calls`, quote(memo[0])] : g.reasons,
      top: g.top,
    });
  }

  // ---- recursion ----
  const recursive = (analysis?.methods ?? []).filter((m) => (m.selfCalls > 0 || m.mutual) && m.startLine <= lastLine && (p.calls.get(m.name) ?? 0) > 1);
  if (recursive.length > 0) {
    const m = recursive.reduce((a, b) => ((p.calls.get(b.name) ?? 0) > (p.calls.get(a.name) ?? 0) ? b : a));
    const branches = m.selfCalls > 1 || m.callInLoop;
    const n = p.calls.get(m.name) ?? 0;
    add({
      kind: 'recursion',
      title: shortMethod(m.name),
      targets: [],
      confidence: branches ? 0.95 : 0.65,
      reasons: [
        branches ? `${shortMethod(m.name)} can call itself more than once per call, so its calls form a tree` : `${shortMethod(m.name)} calls itself${m.mutual ? ' through another method' : ''}`,
        `It was called ${n} times in this run`,
      ],
      methods: recursive.map((x) => x.name),
    });
  }

  // Sorting and searching happen in the array, even when recursion drives them.
  const inPlace = plain.length > 0 && plain[0].e.facts('swap').length + plain[0].e.facts('halving').length > 0;
  const score = (v: View) => v.confidence * (v.kind === 'array' && inPlace ? 0.92 : SALIENCE[v.kind]);
  views.sort((a, b) => score(b) - score(a));
  return { views, primary: views[0] && views[0].confidence >= CONFIDENT ? views[0].id : null };
}

/** Scopes of the code that ran: methods, and the classes whose fields they use. */
const scopesRun = (p: Profile) => new Set([...p.calls.keys()].flatMap((m) => [scopeOf(m), m.slice(0, m.lastIndexOf('.'))]));

/** Whole numbers the code treats as rows of bits. A shift or a test of the last bit alone says little; both together do. */
function bitsView(all: VariableInfo[], p: Profile, lastLine: number): Omit<View, 'id' | 'pointers'> | null {
  const ran = scopesRun(p);
  const variables: TextVariable[] = [];
  let best = 0;
  let reason: { text: string; fact: Fact } | null = null;
  for (const v of all) {
    if (v.shape !== 'scalar' || v.line > lastLine || !ran.has(v.scope)) continue;
    const facts = v.facts.filter((f) => f.kind === 'bits');
    if (facts.length === 0) continue;
    const has = (role: string) => facts.find((f) => f.vars[0] === role);
    variables.push({ scope: v.scope, name: v.name, pointers: [...new Set(facts.map((f) => f.vars[1]).filter((x) => x !== ''))], loops: [] });
    const update = has('update');
    const test = has('test');
    const last = has('lastBit');
    const weight = update ? 0.8 : test ? 0.75 : last && has('shift') ? 0.6 : 0;
    if (weight <= best) continue;
    best = weight;
    reason = update
      ? { text: `${v.name} is changed bit by bit`, fact: update }
      : test
        ? { text: `Single bits of ${v.name} are looked at`, fact: test }
        : { text: `${v.name} is read one bit at a time, from the last one`, fact: last! };
  }
  if (!reason) return null;
  return { kind: 'bits', title: [...new Set(variables.map((v) => v.name))].slice(0, 3).join(', '), targets: [], confidence: best, reasons: [reason.text, quote(reason.fact)], variables };
}

function textView(all: VariableInfo[], active: Evidence[], p: Profile, lastLine: number): Omit<View, 'id' | 'pointers'> | null {
  const ran = scopesRun(p);
  const variables: TextVariable[] = [];
  const ranges: NonNullable<View['ranges']> = [];
  const weights = { positions: 0, loops: 0, undone: 0, built: 0 };
  let quoted: Fact | null = null;
  for (const v of all) {
    if (v.shape !== 'text' || v.line > lastLine || !ran.has(v.scope)) continue;
    const key = `${v.scope}#${v.name}`;
    const pointers = v.indexes[0] ?? [];
    const loops = v.facts.filter((f) => f.kind === 'characters').map((f) => ({ line: f.line, name: f.vars[0] }));
    const builders = active.filter((e) => e.object.kind === 'text' && e.usage.names.has(key));
    const undone = builders.some((e) => e.usage.removeOther > 0);
    const built = builders.some((e) => e.usage.writes > 1);
    if (pointers.length === 0 && loops.length === 0 && !undone && !built) continue;
    variables.push({ scope: v.scope, name: v.name, pointers, loops });
    weights.positions = Math.max(weights.positions, pointers.length);
    if (loops.length > 0) weights.loops = 1;
    if (undone) weights.undone = 1;
    if (built) weights.built = 1;
    for (const f of v.facts) {
      if (f.kind === 'window') ranges.push({ of: key, first: f.vars[0], last: f.vars[1] });
      if (f.kind === 'window' || f.kind === 'characters') quoted ??= f;
    }
  }
  if (variables.length === 0) return null;
  const main = variables.find((v) => v.pointers.length > 0) ?? variables[0];
  const base = weights.positions > 0 ? 0.8 : weights.undone > 0 ? 0.7 : weights.loops > 0 ? 0.65 : 0.5;
  const reason =
    ranges.length > 0
      ? `${ranges[0].first} and ${ranges[0].last} are the two ends of a window in ${main.name}`
      : weights.positions > 0
        ? `${main.pointers.slice(0, 3).join(' and ')} ${main.pointers.length > 1 ? 'are positions' : 'is a position'} in ${main.name}`
        : weights.undone > 0
          ? `Characters are added to ${main.name} and taken off again`
          : weights.loops > 0
            ? `The characters of ${main.name} are read one by one`
            : `${main.name} is built up piece by piece`;
  return {
    kind: 'text',
    title: [...new Set(variables.map((v) => v.name))].slice(0, 3).join(', '),
    targets: [],
    confidence: together(base, ranges.length > 0 ? 0.5 : 0, weights.positions > 1 ? 0.4 : 0),
    reasons: quoted ? [reason, quote(quoted)] : [reason],
    variables,
    ranges,
  };
}

/** The problem statement strengthens a view the code already suggests. */
function support(v: View, signals: ProblemSignal[]) {
  const s = signals.find((x) => x.kind === v.kind);
  if (!s) return;
  v.confidence = together(v.confidence, 0.35 * s.weight);
  const said = `The problem mentions "${s.phrase}"`;
  if (!v.reasons.some((r) => r.includes(s.phrase))) v.reasons.push(said);
}

function gather(usage: Usage, object: HeapObject, p: Profile): Evidence {
  const vars = p.facts(usage.id);
  const named = [...usage.names].filter((n) => !n.endsWith('#this') && !varName(n).startsWith('$'));
  // Prefer the name in the code that does the work over the one in main.
  const busiest = vars.filter((v) => named.includes(`${v.scope}#${v.name}`)).sort((a, b) => b.facts.length + b.indexes.length - a.facts.length - a.indexes.length)[0];
  const pointers: string[][] = [];
  for (const v of vars) v.indexes.forEach((d, i) => (pointers[i] = [...new Set([...(pointers[i] ?? []), ...d])]));
  for (let i = 0; i < pointers.length; i++) pointers[i] ??= [];
  return {
    usage,
    object,
    name: busiest?.name ?? (named[0] ? varName(named[0]) : ''),
    vars,
    facts: (kind) => vars.flatMap((v) => v.facts.filter((f) => f.kind === kind).map((f) => ({ ...f, scope: v.scope }))),
    pointers,
  };
}

function roles(f: Fact & { scope: string }): Roles {
  const entry = /^\d+$/.test(f.vars[2] ?? '') ? Number(f.vars[2]) : null;
  return { scope: f.scope, first: f.vars[0], second: f.vars[1], entry, waiting: f.vars.slice(3), matrix: f.vars[2] === 'matrix' };
}

const touches = (u: Usage) =>
  u.insertFront + u.insertBack + u.insertOther + u.removeFront + u.removeBack + u.removeOther + u.lookups + u.peeks;

const rows = (o: HeapObject, p: Profile) => o.values.map((v) => (isRef(v) ? p.final.heap.get(v.ref) : undefined));

/** A 2D array: every row that exists is an array. */
export function isGrid2d(o: HeapObject, p: Profile): boolean {
  if (o.kind !== 'array' || !o.className.endsWith('[][]') || o.className.endsWith('[][][]')) return false;
  return rows(o, p).some((r) => r?.kind === 'array');
}

const rowLength = (o: HeapObject, p: Profile) => Math.max(0, ...rows(o, p).map((r) => r?.values.length ?? 0));

const zeroOne = (o: HeapObject, p: Profile) =>
  rows(o, p).every((r) => r?.values.every((v) => v === 0 || v === 1 || typeof v === 'boolean'));

const rowsTouched = (e: Evidence, p: Profile) =>
  rows(e.object, p).some((r) => r && (p.usage.get(r.id)?.reads ?? 0) + (p.usage.get(r.id)?.writes ?? 0) > 0);

function collection(e: Evidence): { kind: ViewKind; top?: 'front' | 'back'; confidence: number; reasons: string[] } | null {
  const u = e.usage;
  const o = e.object;
  const n = e.name;
  if (touches(u) === 0 && u.writes === 0) return null;
  switch (o.kind) {
    case 'map':
      return { kind: 'map', confidence: 0.9, reasons: [`${n} is looked up by key`] };
    case 'set':
      return { kind: 'set', confidence: 0.9, reasons: [`${n} is asked whether it contains a value`] };
    case 'queue':
    case 'deque':
    case 'list':
    case 'collection':
      break;
    default:
      return null;
  }
  if (isHeapClass(o)) return { kind: 'heap', confidence: 0.92, reasons: [`${n} always gives its smallest element first`] };
  const inserts = u.insertFront + u.insertBack;
  const removes = u.removeFront + u.removeBack;
  // The same class serves as stack and queue: the ends that were used tell them apart.
  const endsOnly = o.kind === 'deque' || isLinkedClass(o) || shortClass(o.className) === 'Stack';
  if (endsOnly && inserts > 0 && (removes > 0 || u.lookups + u.insertOther + u.removeOther === 0)) {
    const lifo = Math.min(u.insertFront, u.removeFront || u.peeks || 1) + Math.min(u.insertBack, u.removeBack || (shortClass(o.className) === 'Stack' ? u.peeks || 1 : 0));
    const fifo = Math.min(u.insertBack, u.removeFront || (u.insertFront === 0 ? 1 : 0)) + Math.min(u.insertFront, u.removeBack);
    if (u.insertFront > 0 && u.insertBack > 0 || u.removeFront > 0 && u.removeBack > 0) {
      return { kind: 'queue', confidence: 0.85, reasons: [`${n} is used at both ends: a double-ended queue`] };
    }
    if (lifo >= fifo) {
      const top = u.insertFront > 0 ? 'front' : 'back';
      return { kind: 'stack', top, confidence: 0.92, reasons: [`The last element added to ${n} is the first one taken out`] };
    }
    return { kind: 'queue', confidence: 0.92, reasons: [`Elements leave ${n} in the order they were added`] };
  }
  if (isLinkedClass(o)) return { kind: 'linkedList', confidence: 0.8, reasons: [`${n} is a linked list used by position`] };
  return { kind: 'list', confidence: 0.8, reasons: [`${n} grows as elements are added`] };
}

/** For tests and messages: the views in order, as "kind title confidence". */
export const summary = (c: Classification) => c.views.map((v) => `${v.kind} ${v.title} ${v.confidence.toFixed(2)}`);

export type { CodeAnalysis };
