// Turns the program state at one step into the model a renderer draws. History that a single state
// cannot show (cells already filled, calls that returned, edges already walked) comes from a
// timeline, built once per run from the recorded events.

import { apply, emptyState, shortMethod, type Frame, type HeapObject, type ProgramState } from '../trace/replay';
import { isRef, type RunResult, type TraceEvent, type Value } from '../trace/types';
import { classify } from './classify';
import type { Played } from './java/adapter';
import { layoutForest, layoutGraph, type TreeInput } from './layout';
import { label, nameOf, scopeOf } from './naming';
import { liveObjects, profile, type Profile } from './profile';
import { follow } from './shapes';
import type { Cell, ChainModel, Classification, EntriesModel, GraphModel, Mark, Model, SequenceModel, TableModel, TablesModel, TextVariable, TreeModel, TreeNodeModel, View } from './types';

interface Call {
  id: string;
  parent: string | null;
  text: string;
  from: number;
  to: number;
  result: string | null;
}

interface Timeline {
  /** "object:index" → first event that wrote it after it was created. */
  written: Map<string, number>;
  /** Call event of each frame. */
  started: Map<string, number>;
  calls: Call[];
  callLayout: ReturnType<typeof layoutForest> | null;
  /** Per graph view: steps from a node to a neighbour, and nodes that became the current one. */
  walks: Map<string, { at: number; from: string | null; to: string }[]>;
  /** Per node-structure view: when a variable of a frame came to hold a node. */
  visits: Map<string, { at: number; node: string; frame: string }[]>;
  /** Reads of the unnamed copy that a loop over the characters of a text goes through. */
  characters: { at: number; object: string; index: number; frame: string; line: number }[];
  graphs: Map<string, { at: Map<string, { x: number; y: number }>; width: number; height: number; directed: boolean }>;
}

export interface Engine {
  result: RunResult;
  lastLine: number;
  profile: Profile;
  classification: Classification;
  timeline: Timeline;
}

const MAX_CELLS = 40;
const MAX_CALLS = 160;
const MAX_NODES = 200;

/** Everything about a run that does not depend on the step shown. */
export function buildEngine(result: RunResult, problemText = '', lastLine = Infinity): Engine {
  const p = profile(result.events, result.analysis, lastLine);
  const classification = classify(result, problemText, lastLine, p);
  return { result, lastLine, profile: p, classification, timeline: buildTimeline(result, classification, p) };
}

const topFrame = (state: ProgramState): Frame | undefined => state.stack[state.stack.length - 1];

/** The innermost frame of a method, lambdas included. */
function frameIn(state: ProgramState, scope: string): Frame | undefined {
  for (let i = state.stack.length - 1; i >= 0; i--) if (scopeOf(state.stack[i].method) === scope) return state.stack[i];
  return undefined;
}

// ---------------------------------------------------------------------------------------------
// Timeline

function buildTimeline(result: RunResult, c: Classification, p: Profile): Timeline {
  const state = emptyState();
  const t: Timeline = { written: new Map(), started: new Map(), calls: [], callLayout: null, walks: new Map(), visits: new Map(), characters: [], graphs: new Map() };
  const recursion = c.views.find((v) => v.kind === 'recursion');
  const methods = new Set(recursion?.methods ?? []);
  const graphs = c.views.filter((v) => v.kind === 'graph' && v.roles);
  const nodeViews = c.views.filter((v) => v.nodeClass);
  const lastKey = new Map<string, string>();
  const open = new Map<string, Call>();
  const args = new Map<string, { method: string; values: [string, Value, string][] }>();

  const hold = (frame: string, v: Value, at: number) => {
    if (!isRef(v)) return;
    const cls = state.heap.get(v.ref)?.className;
    for (const view of nodeViews) {
      if (view.nodeClass !== cls) continue;
      if (!t.visits.has(view.id)) t.visits.set(view.id, []);
      t.visits.get(view.id)!.push({ at, node: v.ref, frame });
    }
  };

  result.events.forEach((e, at) => {
    switch (e.type) {
      case 'call': {
        t.started.set(e.frame, at);
        for (const v of Object.values(e.args ?? {})) hold(e.frame, v, at);
        if (methods.has(e.method)) {
          const parent = [...state.stack].reverse().find((f) => open.has(f.id));
          const call: Call = { id: e.frame, parent: parent?.id ?? null, text: '', from: at, to: Infinity, result: null };
          open.set(e.frame, call);
          t.calls.push(call);
          args.set(e.frame, { method: e.method, values: Object.entries(e.args ?? {}).map(([k, v]) => [k, v, spoken(state, v)]) });
        }
        for (const g of graphs) {
          const r = g.roles!;
          const first = scopeOf(e.method) === r.scope ? e.args?.[r.first] : undefined;
          if (first !== undefined) walk(g, at, null, label(state, first));
        }
        break;
      }
      case 'return': {
        const call = open.get(e.frame);
        if (call) {
          call.to = at;
          call.result = e.threw ? 'exception' : e.value === null || e.value === undefined ? null : label(state, e.value);
          open.delete(e.frame);
        }
        break;
      }
      case 'local': {
        hold(e.frame, e.value, at);
        const f = state.stack.find((x) => x.id === e.frame);
        if (!f) break;
        for (const g of graphs) {
          const r = g.roles!;
          if (scopeOf(f.method) !== r.scope) continue;
          if (e.name === r.first) walk(g, at, null, label(state, e.value));
          if (e.name === r.second) {
            const first = f.locals.get(r.first);
            const from = first !== undefined ? label(state, first) : (lastKey.get(g.targets[0]) ?? null);
            const item = isRef(e.value) && r.entry !== null ? state.heap.get(e.value.ref)?.values[r.entry] : e.value;
            if (from !== null && item !== undefined) walk(g, at, from, label(state, item));
          }
        }
        break;
      }
      case 'op':
        if (e.args.length > 0) lastKey.set(e.id, label(state, e.args[0]));
        break;
      case 'reads': {
        const f = topFrame(state);
        for (const [object, index] of f ? e.cells : []) {
          if (state.heap.get(object)?.className !== 'char[]' || p.usage.get(object)?.names.size) continue;
          t.characters.push({ at, object, index, frame: f!.id, line: f!.line });
        }
        break;
      }
      case 'arrayWrite': {
        const key = `${e.id}:${e.index}`;
        if (!t.written.has(key)) t.written.set(key, at);
        break;
      }
    }
    apply(state, e);
  });

  function walk(g: View, at: number, from: string | null, to: string) {
    if (!t.walks.has(g.id)) t.walks.set(g.id, []);
    t.walks.get(g.id)!.push({ at, from, to });
  }

  nameCalls(t.calls, args);
  if (t.calls.length > 0 && t.calls.length <= MAX_CALLS) t.callLayout = layoutForest(t.calls.map(callBox));
  for (const g of c.views.filter((v) => v.kind === 'graph')) {
    const { nodes, edges } = readGraph(p.final, g, g.nodeClass ? new Set(p.snapshots.flatMap((s) => [...s.live])) : undefined);
    const has = new Set(edges.map((e) => `${e.from}>${e.to}`));
    const directed = edges.some((e) => !has.has(`${e.to}>${e.from}`));
    t.graphs.set(g.id, { ...layoutGraph(nodes, edges.map((e) => [e.from, e.to]), directed), directed });
  }
  return t;
}

/** Text is quoted, so that an empty one or a bracket can be told from the call's own. */
function spoken(state: ProgramState, v: Value): string {
  const text = typeof v === 'string' || (isRef(v) && state.heap.get(v.ref)?.kind === 'text');
  return text ? `"${label(state, v)}"` : label(state, v);
}

/** "fib(3)": the arguments that tell calls apart. Those that never change, and big structures, are left out. */
function nameCalls(calls: Call[], args: Map<string, { method: string; values: [string, Value, string][] }>) {
  const seen = new Map<string, Set<string>>();
  for (const a of args.values()) for (const [k, , text] of a.values) {
    const key = `${a.method}#${k}`;
    seen.set(key, (seen.get(key) ?? new Set()).add(text));
  }
  const single = new Set([...args.values()].map((a) => a.method)).size === 1;
  for (const call of calls) {
    const a = args.get(call.id)!;
    const varying = a.values.filter(([k]) => seen.get(`${a.method}#${k}`)!.size > 1);
    const plain = varying.filter(([, , text]) => !text.startsWith('[') && !text.startsWith('{'));
    const shown = plain.length > 0 ? plain : (varying.length > 0 ? varying : a.values).slice(0, 1);
    const name = shortMethod(a.method).split('.').pop()!;
    call.text = `${single && shown.length > 0 && name.length > 10 ? '' : name}(${shown.map(([, , text]) => text).join(', ')})`;
  }
}

const textWidth = (s: string) => Math.max(34, s.length * 7.3 + 18);
const callBox = (c: Call): TreeInput => ({ id: c.id, parent: c.parent, width: textWidth(c.text) });

// ---------------------------------------------------------------------------------------------
// Models

interface Context {
  engine: Engine;
  played: Played;
  /** Index of the last event applied. */
  at: number;
}

export function project(engine: Engine, view: View, played: Played, at: number): Model {
  const c: Context = { engine, played, at };
  switch (view.kind) {
    case 'array':
      return arrays(c, view);
    case 'text':
      return texts(c, view);
    case 'dp':
    case 'matrix':
    case 'grid':
      return view.kind === 'dp' && played.scoped.heap.get(view.targets[0])?.kind === 'map' ? entries(c, view) : table(c, view);
    case 'graph':
      return graph(c, view);
    case 'tree':
      return tree(c, view);
    case 'recursion':
      return recursion(c);
    case 'heap':
      return heap(c, view);
    case 'linkedList':
      return chain(c, view);
    case 'map':
      return entries(c, view);
    case 'stack':
    case 'queue':
    case 'list':
    case 'set':
      return sequence(c, view);
  }
}

/** The targets that exist and can still be reached by the program at this step. */
function present(c: Context, view: View): HeapObject[] {
  const { scoped: state } = c.played;
  const live = liveObjects(state);
  return view.targets.filter((id) => live.has(id)).map((id) => state.heap.get(id)).filter((o): o is HeapObject => !!o);
}

/** Integer variables of the running frame that point into a dimension. */
function pointersInto(state: ProgramState, names: string[] | undefined, length: number, frame = topFrame(state)): Record<number, string[]> {
  const out: Record<number, string[]> = {};
  if (!frame) return out;
  const self = frame.locals.get('this');
  const fields = self && isRef(self) ? state.heap.get(self.ref)?.fields : undefined;
  for (const n of names ?? []) {
    const v = frame.locals.get(n) ?? fields?.get(n);
    if (typeof v === 'number' && Number.isInteger(v) && v >= 0 && v <= length) (out[v] ??= []).push(n);
  }
  return out;
}

function cellOf(c: Context, id: string, i: number, v: Value, extra: Mark[] = []): Cell {
  const marks = [...extra];
  if (c.played.changes.slots.has(`${id}:${i}`)) marks.push('changed');
  else if (c.played.reads.some(([o, k]) => o === id && k === i)) marks.push('read');
  return { text: v === null ? '·' : label(c.played.scoped, v), marks };
}

function arrays(c: Context, view: View): TablesModel {
  const { scoped: state } = c.played;
  const frame = topFrame(state);
  const held = new Set([...(frame?.locals.values() ?? [])].filter(isRef).map((v) => v.ref));
  const all = present(c, view);
  // The running method's own arrays first; recursion can leave many others waiting.
  const shown = [...all].sort((a, b) => Number(held.has(b.id)) - Number(held.has(a.id))).slice(0, 6);
  return {
    type: 'tables',
    tables: shown.map((o) => {
      const w = held.has(o.id) ? windowIn(frame, view, o.id) : null;
      return {
        type: 'table',
        name: nameOf(state, o.id),
        rows: [o.values.slice(0, MAX_CELLS * 2).map((v, i) => cellOf(c, o.id, i, v, inWindow(w, i)))],
        rowPointers: {},
        colPointers: held.has(o.id) || all.length === 1 || !frame ? pointersInto(state, view.pointers[0], o.values.length) : {},
        flat: true,
        tint: false,
        caption: w ? `The window holds ${count(w, 'element')}` : null,
        clipped: o.length > MAX_CELLS * 2,
      };
    }),
  };
}

type Range = { from: number; to: number };

/** The positions between the two ends of a window, if the code has set both. */
function windowIn(frame: Frame | undefined, view: View, of: string): Range | null {
  for (const r of view.ranges ?? []) {
    const from = r.of === of ? frame?.locals.get(r.first) : undefined;
    const to = frame?.locals.get(r.last);
    if (typeof from === 'number' && typeof to === 'number' && from >= 0 && from <= to) return { from, to };
  }
  return null;
}

const inWindow = (w: Range | null, i: number): Mark[] => (w && i >= w.from && i <= w.to ? ['window'] : []);
const count = (w: Range, what: string) => `${w.to - w.from + 1} ${what}${w.to === w.from ? '' : 's'}`;

/** The texts of the innermost call that has any, with the positions its variables hold. */
function texts(c: Context, view: View): TablesModel {
  const { scoped: state, reads, events } = c.played;
  const valueIn = (frame: Frame, v: TextVariable): Value | undefined => {
    if (scopeOf(frame.method) === v.scope) return frame.locals.get(v.name);
    const self = frame.locals.get('this');
    const o = self && isRef(self) ? state.heap.get(self.ref) : undefined;
    return o?.className === v.scope ? o.fields.get(v.name) : state.statics.get(`${v.scope}.${v.name}`);
  };
  for (let f = state.stack.length - 1; f >= 0; f--) {
    const frame = state.stack[f];
    const tables = view.variables!.flatMap((v): TableModel[] => {
      const value = valueIn(frame, v);
      const object = value !== undefined && isRef(value) ? state.heap.get(value.ref) : undefined;
      const text = typeof value === 'string' ? value : object?.kind === 'text' ? object.text : null;
      if (text === null) return [];
      const colPointers = pointersInto(state, v.pointers, text.length, frame);
      const marks = new Map<number, Mark[]>();
      const mark = (i: number, m: Mark) => marks.set(i, [...(marks.get(i) ?? []), m]);
      const w = windowIn(frame, view, `${v.scope}#${v.name}`);
      for (let i = w?.from ?? 0; w && i <= w.to; i++) mark(i, 'window');
      for (const loop of v.loops) {
        const lines = c.engine.result.analysis?.loops.find((l) => l.startLine === loop.line);
        if (!lines || frame.line < lines.startLine || frame.line > lines.endLine) continue;
        const last = c.engine.timeline.characters.findLast((r) => r.at <= c.at && r.frame === frame.id && r.line === loop.line);
        const copy = last && state.heap.get(last.object);
        if (!copy || copy.values.length !== text.length || label(state, copy.values[last.index]) !== text[last.index]) continue;
        (colPointers[last.index] ??= []).push(loop.name);
        if (reads.some(([id, i]) => id === last.object && i === last.index)) mark(last.index, 'read');
      }
      const change = events.find((e) => e.op === 'change' && object && e.object === object.id && typeof e.before === 'string');
      if (change) for (let i = 0; i < text.length; i++) if ((change.before as string)[i] !== text[i]) mark(i, 'changed');
      return [
        {
          type: 'table',
          name: v.name,
          rows: [text.slice(0, MAX_CELLS * 2).split('').map((ch, i) => ({ text: ch === ' ' ? '␣' : ch, marks: marks.get(i) ?? [] }))],
          rowPointers: {},
          colPointers,
          flat: true,
          tint: false,
          caption: w && w.to < text.length ? `The window holds ${count(w, 'character')}: "${text.slice(w.from, w.to + 1)}"` : null,
          clipped: text.length > MAX_CELLS * 2,
        },
      ];
    });
    if (tables.length > 0) return { type: 'tables', tables };
  }
  return { type: 'tables', tables: [] };
}

function table(c: Context, view: View): TablesModel {
  const { scoped: state, events } = c.played;
  const o = present(c, view)[0];
  if (!o) return { type: 'tables', tables: [] };
  const twoD = o.values.some((v) => isRef(v) && state.heap.get(v.ref)?.kind === 'array');
  const rowObjects = twoD ? o.values.map((v) => (isRef(v) ? state.heap.get(v.ref) : undefined)) : [o];
  const ids = new Set(rowObjects.map((r) => r?.id));
  const name = nameOf(state, o.id);
  const isFilled = (id: string, i: number) => (c.engine.timeline.written.get(`${id}:${i}`) ?? Infinity) <= c.at;

  const marks = new Map<string, Mark[]>();
  const mark = (r: number, col: number, m: Mark) => marks.set(`${r}:${col}`, [...(marks.get(`${r}:${col}`) ?? []), m]);
  if (view.kind === 'grid') markGrid(c, view, rowObjects, mark);

  const most = twoD ? MAX_CELLS : MAX_CELLS * 2;
  const rows = rowObjects.slice(0, MAX_CELLS).map((r, ri) =>
    (r?.values ?? []).slice(0, most).map((v, ci) =>
      cellOf(c, r!.id, ci, v, [...(view.kind === 'dp' && isFilled(r!.id, ci) ? (['filled'] as Mark[]) : []), ...(marks.get(`${ri}:${ci}`) ?? [])]),
    ),
  );
  const width = Math.max(0, ...rowObjects.map((r) => r?.values.length ?? 0));
  const distinct = new Set(rows.flat().map((x) => x.text));

  let caption: string | null = null;
  if (view.kind === 'dp') {
    const write = [...events].reverse().find((e) => e.op === 'write' && e.object !== undefined && ids.has(e.object));
    if (write) {
      const from = [...new Map(c.played.reads.filter(([id]) => ids.has(id)).map(([id, i]) => [`${id}:${i}`, { id, i }])).values()]
        .filter((x) => !(x.id === write.object && x.i === write.slot))
        .map((x) => `${cellName(x.id, x.i)} = ${label(state, state.heap.get(x.id)!.values[x.i])}`);
      const what = `${cellName(write.object!, write.slot as number)} = ${label(state, write.after ?? null)}`;
      caption = from.length > 0 ? `${what}, using ${from.join(' and ')}` : what;
    }
  }
  function cellName(id: string, i: number) {
    return twoD ? `${name}[${rowObjects.findIndex((r) => r?.id === id)}][${i}]` : `${name}[${i}]`;
  }

  return {
    type: 'tables',
    tables: [
      {
        type: 'table',
        name,
        rows,
        rowPointers: twoD ? pointersInto(state, view.pointers[0], rowObjects.length - 1) : {},
        colPointers: pointersInto(state, view.pointers[twoD ? 1 : 0], width - 1),
        flat: !twoD,
        tint: view.kind === 'grid' && distinct.size <= 5,
        caption,
        clipped: rowObjects.length > MAX_CELLS || width > most,
      } satisfies TableModel,
    ],
  };
}

function markGrid(c: Context, view: View, rows: (HeapObject | undefined)[], mark: (r: number, c: number, m: Mark) => void) {
  const { scoped: state } = c.played;
  const inside = (r: Value | undefined, k: Value | undefined): r is number =>
    typeof r === 'number' && typeof k === 'number' && r >= 0 && k >= 0 && r < rows.length && k < (rows[r]?.values.length ?? 0);
  for (const id of view.visited ?? []) {
    state.heap.get(id)?.values.forEach((row, r) => {
      if (isRef(row)) state.heap.get(row.ref)?.values.forEach((v, k) => v === true && mark(r, k, 'visited'));
    });
  }
  const roles = view.roles;
  if (roles) {
    // Every open call of the exploring method stands on a cell; the innermost is where we are.
    const frames = state.stack.filter((f) => scopeOf(f.method) === roles.scope);
    frames.forEach((f, i) => {
      const r = f.locals.get(roles.first);
      const k = f.locals.get(roles.second);
      if (inside(r, k)) mark(r, k as number, i === frames.length - 1 ? 'current' : 'path');
    });
  }
  // Cells waiting in a queue or stack, stored as arrays that start with the row and the column.
  for (const u of c.engine.profile.usage.values()) {
    if (u.insertBack + u.insertFront === 0 || u.removeFront + u.removeBack === 0) continue;
    for (const v of state.heap.get(u.id)?.values ?? []) {
      const at = isRef(v) ? state.heap.get(v.ref) : undefined;
      if (at?.kind === 'array' && at.values.length >= 2 && inside(at.values[0], at.values[1])) mark(at.values[0], at.values[1] as number, 'waiting');
    }
  }
}

// ---- graphs ----

interface RawEdge {
  from: string;
  to: string;
  label: string | null;
}

const NO_EDGE = new Set<unknown>([0, false, null, 2147483647, -1]);

/** Nodes and edges held by an adjacency matrix, adjacency lists, or objects that refer to each other. */
export function readGraph(state: ProgramState, view: View, live?: Set<string>): { nodes: string[]; edges: RawEdge[] } {
  const nodes = new Set<string>();
  const edges: RawEdge[] = [];
  if (view.nodeClass) {
    const ids = live ?? liveObjects(state);
    for (const id of ids) {
      const o = state.heap.get(id);
      if (o?.className !== view.nodeClass || nodes.size >= MAX_NODES) continue;
      nodes.add(id);
      for (const f of view.links ?? []) for (const x of follow(state.heap, o, f, view.nodeClass)) edges.push({ from: id, to: x.to, label: null });
    }
    return { nodes: [...nodes], edges: edges.filter((e) => nodes.has(e.to)) };
  }
  const o = state.heap.get(view.targets[0]);
  if (!o) return { nodes: [], edges };
  const matrix = view.roles ? view.roles.matrix : true;
  const entry = view.roles?.entry ?? null;
  const bucket = (from: string, v: Value) => {
    nodes.add(from);
    const b = isRef(v) ? state.heap.get(v.ref) : undefined;
    if (!b) return;
    if (b.kind === 'map') {
      for (const [k, w] of b.entries) edges.push({ from, to: label(state, k), label: isRef(w) ? null : label(state, w) });
      return;
    }
    b.values.forEach((x, i) => {
      if (matrix) {
        if (String(i) !== from && !NO_EDGE.has(x as unknown)) edges.push({ from, to: String(i), label: x === 1 || x === true ? null : label(state, x) });
        return;
      }
      const pair = isRef(x) ? state.heap.get(x.ref) : undefined;
      if (pair && (pair.kind === 'array' || pair.kind === 'list')) {
        const at = entry ?? 0;
        const other = pair.values.length === 2 ? pair.values[1 - at] : undefined;
        if (pair.values[at] !== undefined) edges.push({ from, to: label(state, pair.values[at]), label: other === undefined ? null : label(state, other) });
      } else edges.push({ from, to: label(state, x), label: null });
    });
  };
  if (o.kind === 'map') for (const [k, v] of o.entries) bucket(label(state, k), v);
  else o.values.forEach((v, i) => bucket(String(i), v));
  for (const e of edges) nodes.add(e.to);
  return { nodes: [...nodes].slice(0, MAX_NODES), edges: edges.slice(0, 1000) };
}

function graph(c: Context, view: View): GraphModel {
  const { scoped: state } = c.played;
  const { at, engine } = c;
  const place = engine.timeline.graphs.get(view.id)!;
  const exists = view.nodeClass || present(c, view).length > 0;
  const { nodes, edges } = exists ? readGraph(state, view) : { nodes: [], edges: [] };
  const roles = view.roles;

  const walks = (engine.timeline.walks.get(view.id) ?? []).filter((w) => w.at <= at);
  const walked = new Set(walks.filter((w) => w.from !== null).map((w) => `${w.from}>${w.to}`));
  const frame = roles ? frameIn(state, roles.scope) : topFrame(state);
  const last = walks[walks.length - 1];
  let current: string | null = null;
  if (view.nodeClass) {
    const held = [...(frame?.locals.values() ?? [])].filter(isRef).map((v) => v.ref).filter((id) => nodes.includes(id));
    current = held[0] ?? null;
  } else if (frame && roles) {
    const v = frame.locals.get(roles.first);
    // Code such as graph.get(queue.poll()) never names the current node: the last lookup says which it is.
    const isNamed = engine.result.analysis?.variables.some((x) => x.scope === roles.scope && x.name === roles.first);
    current = v !== undefined ? label(state, v) : isNamed ? null : (last?.from ?? null);
  }
  const now = frame && last && last.from !== null && last.from === current && roles && frame.locals.has(roles.second) ? last : null;

  const visited = new Set<string>();
  for (const id of view.visited ?? []) {
    const o = state.heap.get(id);
    if (o?.kind === 'set') o.values.forEach((v) => visited.add(label(state, v)));
    else o?.values.forEach((v, i) => v === true && visited.add(String(i)));
  }
  // Without a structure that says so, a node counts as visited once it has been the current one.
  if (!view.visited?.length) for (const w of walks) if (w.from === null) visited.add(w.to);

  const waiting: string[] = [];
  if (roles && frame) {
    for (const name of roles.waiting) {
      const v = frame.locals.get(name) ?? [...state.statics].find(([k]) => k.endsWith(`.${name}`))?.[1];
      for (const x of (v && isRef(v) ? state.heap.get(v.ref)?.values : undefined) ?? []) {
        const pair = isRef(x) ? state.heap.get(x.ref) : undefined;
        if (!pair) waiting.push(label(state, x));
        else if (pair.values.length > 0) waiting.push(label(state, pair.values.find((y) => nodes.includes(label(state, y))) ?? null));
      }
    }
  }
  const path = new Set(roles ? state.stack.filter((f) => scopeOf(f.method) === roles.scope).map((f) => f.locals.get(roles.first)).filter((v) => v !== undefined).map((v) => label(state, v!)) : []);

  const seen = new Set<string>();
  const drawn = place.directed ? edges : edges.filter((e) => !seen.has(`${e.to}>${e.from}`) && seen.add(`${e.from}>${e.to}`));
  let row = 0;
  return {
    type: 'graph',
    directed: place.directed,
    width: place.width,
    height: place.height,
    waiting,
    nodes: nodes.map((id) => {
      const p = place.at.get(id) ?? { x: 44 + 60 * row++, y: place.height + 20 };
      const marks: Mark[] = [];
      if (id === current) marks.push('current');
      else if (path.has(id) && path.size > 1) marks.push('path');
      if (waiting.includes(id)) marks.push('waiting');
      if (visited.has(id)) marks.push('visited');
      if (now?.to === id) marks.push('read');
      return { id, label: view.nodeClass ? nodeText(state, state.heap.get(id)!).text : id, ...p, marks };
    }),
    edges: drawn.map((e) => {
      const marks: Mark[] = [];
      const both = !place.directed;
      if (now && ((now.from === e.from && now.to === e.to) || (both && now.from === e.to && now.to === e.from))) marks.push('current');
      else if (walked.has(`${e.from}>${e.to}`) || (both && walked.has(`${e.to}>${e.from}`))) marks.push('visited');
      return { ...e, marks };
    }),
    caption: now && edges.some((e) => e.from === now.from && e.to === now.to) ? `Looking along the edge ${now.from} ${place.directed ? '→' : '–'} ${now.to}` : current !== null && nodes.includes(current) && !view.nodeClass ? `At node ${current}` : null,
  };
}

// ---- trees ----

/** Names of variables in open frames, per object: innermost frame first. */
function holders(state: ProgramState): Map<string, string[]> {
  const out = new Map<string, string[]>();
  for (let i = state.stack.length - 1; i >= 0; i--) {
    for (const [name, v] of state.stack[i].locals) {
      if (!isRef(v) || name.startsWith('$') || name === 'this') continue;
      const l = out.get(v.ref) ?? [];
      if (!l.includes(name)) out.set(v.ref, [...l, name]);
    }
  }
  for (const [key, v] of state.statics) if (isRef(v)) out.set(v.ref, [...(out.get(v.ref) ?? []), key.slice(key.lastIndexOf('.') + 1)]);
  return out;
}

function nodeText(state: ProgramState, o: HeapObject): { text: string; note: string | null } {
  const text = label(state, { ref: o.id });
  const flags = [...o.fields].filter(([, v]) => v === true).map(([k]) => k);
  const unnamed = text === o.className.slice(Math.max(o.className.lastIndexOf('.'), o.className.lastIndexOf('$')) + 1);
  return { text: unnamed ? '' : text, note: flags.length > 0 ? flags.join(', ') : null };
}

function tree(c: Context, view: View): TreeModel {
  const { scoped: state, changes } = c.played;
  const cls = view.nodeClass!;
  const links = view.links!;
  const live = liveObjects(state);
  const nodes = [...live].map((id) => state.heap.get(id)).filter((o): o is HeapObject => o?.className === cls);
  const kids = new Map(nodes.map((n) => [n.id, links.flatMap((f) => follow(state.heap, n, f, cls))]));
  const pointed = new Set([...kids.values()].flatMap((k) => k.map((x) => x.to)));
  const names = holders(state);
  const top = topFrame(state);
  const inTop = new Set([...(top?.locals.values() ?? [])].filter(isRef).map((v) => v.ref));
  const onPath = new Set(state.stack.slice(0, -1).flatMap((f) => [...f.locals.values()].filter(isRef).map((v) => v.ref)));

  // Visited: nodes some variable held since the outermost open call that works on this structure.
  const visits = c.engine.timeline.visits.get(view.id) ?? [];
  const working = new Set(visits.map((v) => v.frame));
  const outer = state.stack.find((f) => f.depth > 1 && working.has(f.id)) ?? state.stack.find((f) => working.has(f.id));
  const since = outer ? (c.engine.timeline.started.get(outer.id) ?? 0) : Infinity;
  const visited = new Set(visits.filter((v) => v.at >= since && v.at <= c.at).map((v) => v.node));

  const boxes: TreeInput[] = [];
  const out: TreeNodeModel[] = [];
  const done = new Set<string>();
  const lettered = (slot: string, n: HeapObject) => {
    const held = links.length === 1 ? n.fields.get(links[0]) : undefined;
    const array = held && isRef(held) ? state.heap.get(held.ref) : undefined;
    return array?.kind === 'array' && array.length === 26 && /^\d+$/.test(slot) ? String.fromCharCode(97 + Number(slot)) : slot;
  };
  const addNode = (o: HeapObject, parent: string | null, edge: string | null) => {
    if (done.has(o.id) || out.length >= MAX_NODES) return;
    done.add(o.id);
    const { text, note } = nodeText(state, o);
    const width = Math.max(38, textWidth(text));
    const marks: Mark[] = [];
    if (changes.objects.has(o.id) || links.some((f) => changes.slots.has(`${o.id}:${f}`))) marks.push('changed');
    if (inTop.has(o.id)) marks.push('current');
    else if (onPath.has(o.id)) marks.push('path');
    if (visited.has(o.id)) marks.push('visited');
    boxes.push({ id: o.id, parent, width });
    out.push({ id: o.id, label: text, note, parent, edge, x: 0, y: 0, width, marks, pointers: names.get(o.id) ?? [] });
    const children = kids.get(o.id) ?? [];
    const pair = links.length === 2 && children.length === 1;
    if (pair && children[0].slot === links[1]) boxes.push({ id: `${o.id}-left`, parent: o.id, width: 38, phantom: true });
    for (const k of children) addNode(state.heap.get(k.to)!, o.id, lettered(k.slot, o));
    if (pair && children[0].slot === links[0]) boxes.push({ id: `${o.id}-right`, parent: o.id, width: 38, phantom: true });
  };
  for (const n of nodes) if (!pointed.has(n.id)) addNode(n, null, null);
  for (const n of nodes) addNode(n, null, null); // anything left sits on a cycle
  const place = layoutForest(boxes);
  for (const n of out) Object.assign(n, place.at.get(n.id));
  // left/right is plain from the position.
  if (links.length === 2) for (const n of out) n.edge = null;
  const here = out.find((n) => n.marks.includes('current'));
  return { type: 'tree', nodes: out, width: place.width, height: place.height, caption: here && here.label ? `At node ${here.label}` : null, clipped: nodes.length > out.length };
}

function recursion(c: Context): TreeModel {
  const { calls, callLayout } = c.engine.timeline;
  const started = calls.filter((x) => x.from <= c.at);
  const openIds = new Set(started.filter((x) => x.to > c.at).map((x) => x.id));
  const current = [...started].reverse().find((x) => openIds.has(x.id));
  let shown = started;
  let place = callLayout;
  if (!place) {
    // Too many calls for one picture: the open ones and everything they called directly.
    shown = started.filter((x) => openIds.has(x.id) || x.parent === null || openIds.has(x.parent)).slice(-MAX_CALLS);
    place = layoutForest(shown.map(callBox));
  }
  return {
    type: 'tree',
    width: place.width,
    height: place.height,
    clipped: !callLayout,
    caption: current ? `${openIds.size} call${openIds.size === 1 ? '' : 's'} open, ${started.length} made so far` : started.length > 0 ? `All ${started.length} calls have returned` : null,
    nodes: shown.map((x) => {
      const marks: Mark[] = x === current ? ['current'] : openIds.has(x.id) ? ['path'] : ['visited'];
      const p = place.at.get(x.id)!;
      return { id: x.id, label: x.text, note: x.to <= c.at && x.result !== null ? `= ${x.result}` : null, parent: x.parent, edge: null, ...p, width: textWidth(x.text), marks, pointers: [] };
    }),
  };
}

function heap(c: Context, view: View): TreeModel {
  const { scoped: state, events } = c.played;
  const o = present(c, view)[0];
  if (!o) return { type: 'tree', nodes: [], width: 0, height: 0, caption: null, clipped: false };
  // A hand-written heap keeps its size in a field next to the array; slots past it are not in the heap.
  let size = o.values.length;
  if (o.kind === 'array') {
    const owner = [...state.heap.values()].find((x) => x.kind === 'object' && [...x.fields.values()].some((v) => isRef(v) && v.ref === o.id));
    for (const [k, v] of owner?.fields ?? []) if (typeof v === 'number' && view.pointers[0]?.includes(k) && v <= size) size = v;
  }
  const shown = Math.min(size, 127);
  const boxes: TreeInput[] = [];
  const cells = o.values.slice(0, shown).map((v, i) => cellOf(c, o.id, i, v));
  // Parents come before children in the array, and left before right.
  for (let i = 0; i < shown; i++) {
    boxes.push({ id: String(i), parent: i === 0 ? null : String((i - 1) >> 1), width: textWidth(cells[i].text) });
    if (2 * i + 2 === shown) boxes.push({ id: `${i}-right`, parent: String(i), width: 38, phantom: true });
  }
  const place = layoutForest(boxes);
  const points = o.kind === 'array' ? pointersInto(state, view.pointers[0]?.filter((n) => n.length < 3), shown) : {};
  const did = events.find((e) => e.object === o.id && (e.op === 'insert' || e.op === 'remove' || e.op === 'peek'));
  return {
    type: 'tree',
    width: place.width,
    height: place.height,
    clipped: size > shown,
    caption: did?.explanation ?? (shown === 0 ? `${nameOf(state, o.id)} is empty` : null),
    nodes: cells.map((cell, i) => ({
      id: String(i), label: cell.text, note: `[${i}]`, parent: i === 0 ? null : String((i - 1) >> 1), edge: null,
      ...place.at.get(String(i))!, width: boxes.find((b) => b.id === String(i))!.width, marks: cell.marks, pointers: points[i] ?? [],
    })),
  };
}

// ---- lists, stacks, maps ----

function chain(c: Context, view: View): ChainModel {
  const { scoped: state, changes } = c.played;
  if (!view.nodeClass) {
    return {
      type: 'chain',
      chains: present(c, view).map((o) => ({
        nodes: o.values.slice(0, MAX_CELLS).map((v, i) => ({ id: `${o.id}-${i}`, label: label(state, v), marks: [], pointers: i === 0 ? [nameOf(state, o.id)] : [] })),
        end: { kind: 'null', label: 'null' },
        double: true,
      })),
    };
  }
  const cls = view.nodeClass;
  const link = view.links![0];
  const live = liveObjects(state);
  const nodes = [...live].map((id) => state.heap.get(id)).filter((o): o is HeapObject => o?.className === cls).sort((a, b) => Number(a.id.slice(1)) - Number(b.id.slice(1)));
  const next = (o: HeapObject) => follow(state.heap, o, link, cls)[0]?.to;
  const pointed = new Set(nodes.map(next));
  const names = holders(state);
  // Fields of other objects that hold a node, such as a queue's head and tail.
  for (const id of live) {
    const o = state.heap.get(id);
    if (!o || o.className === cls || o.kind !== 'object') continue;
    for (const [k, v] of o.fields) if (isRef(v) && state.heap.get(v.ref)?.className === cls) names.set(v.ref, [...(names.get(v.ref) ?? []), k]);
  }
  const top = new Set([...(topFrame(state)?.locals.values() ?? [])].filter(isRef).map((v) => v.ref));
  const done = new Set<string>();
  const chains: ChainModel['chains'] = [];
  const start = (o: HeapObject) => {
    if (done.has(o.id)) return;
    const out: ChainModel['chains'][number]['nodes'] = [];
    const here = new Set<string>();
    let at: string | undefined = o.id;
    while (at && !done.has(at) && out.length < MAX_NODES) {
      const n: HeapObject = state.heap.get(at)!;
      done.add(at);
      here.add(at);
      const marks: Mark[] = [];
      if (changes.slots.has(`${at}:${link}`) || (view.back && changes.slots.has(`${at}:${view.back}`)) || changes.objects.has(at)) marks.push('changed');
      if (top.has(at)) marks.push('current');
      out.push({ id: at, label: nodeText(state, n).text || '•', marks, pointers: names.get(at) ?? [] });
      at = next(n);
    }
    const text = at ? label(state, { ref: at }) : 'null';
    chains.push({ nodes: out, end: { kind: !at ? 'null' : here.has(at) ? 'cycle' : 'join', label: text }, double: !!view.back });
  };
  for (const n of nodes) if (!pointed.has(n.id)) start(n);
  for (const n of nodes) start(n);
  return { type: 'chain', chains };
}

function sequence(c: Context, view: View): SequenceModel {
  const { scoped: state, events } = c.played;
  return {
    type: 'sequence',
    layout: view.kind === 'stack' ? 'stack' : view.kind === 'queue' ? 'queue' : 'row',
    items: present(c, view).slice(-4).map((o) => {
      const did = events.filter((e) => e.object === o.id);
      const inserted = did.find((e) => e.op === 'insert');
      const touched = did.find((e) => e.op === 'insert' || e.op === 'remove' || e.op === 'peek' || e.op === 'lookup' || e.op === 'write' || e.op === 'clear');
      const value = inserted?.after !== undefined ? label(state, inserted.after) : null;
      const cells: Cell[] = o.values.slice(0, 200).map((v) => ({ text: label(state, v), marks: [] }));
      if (value !== null && cells.length > 0) {
        const front = view.kind === 'stack' ? view.top === 'front' : cells[0].text === value && cells[cells.length - 1].text !== value;
        const i = view.kind === 'set' ? cells.findIndex((x) => x.text === value) : front ? 0 : cells.length - 1;
        cells[i]?.marks.push('changed');
      }
      if (touched?.op === 'lookup' && view.kind === 'set' && touched.after === true) {
        const asked = /Looks up (.*?) in /.exec(touched.explanation)?.[1];
        cells.find((x) => x.text === asked || JSON.stringify(x.text) === asked)?.marks.push('read');
      }
      if (view.kind === 'stack' && view.top === 'back') cells.reverse();
      return { name: nameOf(state, o.id), cells, note: touched?.explanation ?? null };
    }),
  };
}

function entries(c: Context, view: View): EntriesModel {
  const { scoped: state } = c.played;
  const from = c.at;
  // The keys this step used are the first arguments of its operations on the map.
  const used = new Map<string, { key: string; stored: boolean }[]>();
  const first = c.played.events[0]?.id ?? Infinity;
  for (let i = from; i >= 0; i--) {
    const e: TraceEvent = c.engine.result.events[i];
    if (e.seq * 4 + 3 < first) break;
    if (e.type === 'op' && e.args.length > 0) used.set(e.id, [...(used.get(e.id) ?? []), { key: label(state, e.args[0]), stored: /^(put|merge|compute)/.test(e.method) }]);
  }
  return {
    type: 'entries',
    maps: present(c, view).slice(-3).map((o) => {
      const keys = used.get(o.id) ?? [];
      const rows = o.entries.slice(0, 100).map(([k, v]) => {
        const key = label(state, k);
        const marks: Mark[] = keys.some((x) => x.key === key && x.stored) ? ['changed'] : keys.some((x) => x.key === key) ? ['read'] : [];
        return { key, value: label(state, v), marks };
      });
      const missing = keys.find((x) => !x.stored && !rows.some((r) => r.key === x.key));
      return { name: nameOf(state, o.id), entries: rows, missing: missing?.key ?? null };
    }),
  };
}
