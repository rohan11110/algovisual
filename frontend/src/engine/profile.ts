// What each object went through during a run: the names it had, how it was read and changed. One
// pass over the trace. Together with the static analysis this is the classifier's evidence.

import { apply, emptyState, type HeapObject, type ProgramState } from '../trace/replay';
import { isRef, type CodeAnalysis, type TraceEvent, type Value, type VariableInfo } from '../trace/types';
import { collectionOp } from './java/adapter';
import { scopeOf } from './naming';

export interface Usage {
  id: string;
  /** Variables that ever held it, as "scope#name". */
  names: Set<string>;
  reads: number;
  writes: number;
  insertFront: number;
  insertBack: number;
  insertOther: number;
  removeFront: number;
  removeBack: number;
  removeOther: number;
  peeks: number;
  lookups: number;
  /** It is stored inside another array or collection. */
  contained: boolean;
}

export interface Snapshot {
  /** Objects reachable from variables. */
  live: Set<string>;
  heap: Map<string, HeapObject>;
}

export interface Profile {
  usage: Map<string, Usage>;
  /** State after the last event. The trace never frees objects, so every object is here. */
  final: ProgramState;
  /** Moments spread over the run, with object fields as they were, for judging shapes. */
  snapshots: Snapshot[];
  /** Calls per method, in user code. */
  calls: Map<string, number>;
  /** Analysis facts per object, merged over every name it had. */
  facts: (id: string) => VariableInfo[];
}

const SNAPSHOTS = 10;

export function liveObjects(state: ProgramState): Set<string> {
  const live = new Set<string>();
  const todo: string[] = [];
  const see = (v: Value) => {
    if (isRef(v) && !live.has(v.ref)) {
      live.add(v.ref);
      todo.push(v.ref);
    }
  };
  for (const f of state.stack) f.locals.forEach(see);
  state.statics.forEach(see);
  while (todo.length > 0) {
    const o = state.heap.get(todo.pop()!);
    if (!o) continue;
    o.fields.forEach(see);
    o.values.forEach(see);
    for (const [k, v] of o.entries) {
      see(k);
      see(v);
    }
  }
  return live;
}

export function profile(events: TraceEvent[], analysis: CodeAnalysis | null | undefined, lastLine = Infinity): Profile {
  const state = emptyState();
  const usage = new Map<string, Usage>();
  const calls = new Map<string, number>();
  const snapshots: Snapshot[] = [];
  const every = Math.max(1, Math.floor(events.length / SNAPSHOTS));
  const use = (id: string): Usage => {
    let u = usage.get(id);
    if (!u) {
      u = { id, names: new Set(), reads: 0, writes: 0, insertFront: 0, insertBack: 0, insertOther: 0, removeFront: 0, removeBack: 0, removeOther: 0, peeks: 0, lookups: 0, contained: false };
      usage.set(id, u);
    }
    return u;
  };
  const named = (v: Value, scope: string, name: string) => {
    if (isRef(v)) use(v.ref).names.add(`${scope}#${name}`);
  };
  const contained = (values: Iterable<Value>) => {
    for (const v of values) if (isRef(v)) use(v.ref).contained = true;
  };

  events.forEach((e, i) => {
    const top = state.stack[state.stack.length - 1];
    const user = !top || top.line <= lastLine;
    switch (e.type) {
      case 'call':
        if (e.this !== undefined) named(e.this, e.method, 'this');
        for (const [k, v] of Object.entries(e.args ?? {})) named(v, scopeOf(e.method), k);
        calls.set(e.method, (calls.get(e.method) ?? 0) + 1);
        break;
      case 'local': {
        const f = state.stack.find((x) => x.id === e.frame);
        if (f) named(e.value, scopeOf(f.method), e.name);
        break;
      }
      case 'new':
        for (const [k, v] of Object.entries(e.fields ?? {})) named(v, e.class, k);
        contained(e.values ?? []);
        contained((e.entries ?? []).flat());
        break;
      case 'fieldWrite':
        named(e.value, e.class, e.field);
        break;
      case 'staticWrite':
        named(e.value, e.class, e.field);
        break;
      case 'arrayWrite':
        contained([e.value]);
        if (user) use(e.id).writes++;
        break;
      case 'collectionChange':
        contained((e.value as (Value | [Value, Value])[]).flat() as Value[]);
        break;
      case 'textChange':
        if (user) use(e.id)[e.value.length < e.old.length ? 'removeOther' : 'writes']++;
        break;
      case 'reads':
        if (user) for (const [id] of e.cells) use(id).reads++;
        break;
      case 'op': {
        const o = state.heap.get(e.id);
        if (!o || !user) break;
        const u = use(e.id);
        const c = collectionOp(e.method, e.args, o);
        if (c.op === 'insert') u[c.at === 'front' ? 'insertFront' : c.at === 'back' ? 'insertBack' : 'insertOther']++;
        else if (c.op === 'remove') u[c.at === 'front' ? 'removeFront' : c.at === 'back' ? 'removeBack' : 'removeOther']++;
        else if (c.op === 'peek') u.peeks++;
        else if (c.op === 'write') u.writes++;
        else if (c.op === 'lookup') u.lookups++;
        break;
      }
    }
    apply(state, e);
    if ((i + 1) % every === 0 && snapshots.length < SNAPSHOTS) snapshots.push(snapshot(state));
  });

  const byKey = new Map<string, VariableInfo>();
  for (const v of analysis?.variables ?? []) byKey.set(`${v.scope}#${v.name}`, v);
  const facts = (id: string) => [...(usage.get(id)?.names ?? [])].map((n) => byKey.get(n)).filter((v): v is VariableInfo => !!v);
  return { usage, final: state, snapshots, calls, facts };
}

function snapshot(state: ProgramState): Snapshot {
  const live = liveObjects(state);
  const heap = new Map<string, HeapObject>();
  // Only fields change the shape of linked structures; copying them keeps this cheap.
  for (const id of live) {
    const o = state.heap.get(id);
    if (o && o.kind === 'object') heap.set(id, { ...o, fields: new Map(o.fields) });
    else if (o) heap.set(id, { ...o, values: [...o.values] });
  }
  return { live, heap };
}
